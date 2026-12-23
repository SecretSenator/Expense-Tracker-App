package com.aryan.expensetracker.idempotency;

import com.aryan.expensetracker.common.concurrency.OptimisticLockRetryExecutor;
import com.aryan.expensetracker.common.exception.BusinessValidationException;
import com.aryan.expensetracker.common.exception.ConflictException;
import com.aryan.expensetracker.common.exception.ErrorCode;
import com.aryan.expensetracker.domain.entity.IdempotencyRecord;
import com.aryan.expensetracker.domain.entity.User;
import com.aryan.expensetracker.domain.repository.IdempotencyRecordRepository;
import com.aryan.expensetracker.domain.repository.UserRepository;
import com.aryan.expensetracker.idempotency.IdempotencyCache.CachedEntry;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;

/**
 * Coordinates two-tier (Redis + MySQL) idempotent command execution.
 *
 * <p>Guarantees that identical retries return the original HTTP status and body without
 * duplicating mutations, while conflicting payloads for the same key fail with {@code 409 Conflict}.
 */
@Service
public class IdempotencyService {

    private static final Logger log = LoggerFactory.getLogger(IdempotencyService.class);
    private static final int MAX_KEY_LENGTH = 128;
    private static final long LOCK_POLL_INTERVAL_MS = 25L;
    private static final int DB_RACE_LOOKUP_ATTEMPTS = 5;
    private static final long DB_RACE_LOOKUP_DELAY_MS = 20L;

    public record IdempotentResult<T>(int statusCode, T body, boolean replayed) {
    }

    private record ExecutionOutcome<T>(T result, String responseJson, Instant expiresAt) {
    }

    private final IdempotencyRecordRepository idempotencyRecordRepository;
    private final UserRepository userRepository;
    private final IdempotencyCache idempotencyCache;
    private final OptimisticLockRetryExecutor retryExecutor;
    private final ObjectMapper objectMapper;
    private final IdempotencyProperties properties;
    private final Clock clock;

    @Autowired
    public IdempotencyService(
            IdempotencyRecordRepository idempotencyRecordRepository,
            UserRepository userRepository,
            IdempotencyCache idempotencyCache,
            OptimisticLockRetryExecutor retryExecutor,
            ObjectMapper objectMapper,
            IdempotencyProperties properties) {
        this(
                idempotencyRecordRepository,
                userRepository,
                idempotencyCache,
                retryExecutor,
                objectMapper,
                properties,
                Clock.systemUTC());
    }

    public IdempotencyService(
            IdempotencyRecordRepository idempotencyRecordRepository,
            UserRepository userRepository,
            IdempotencyCache idempotencyCache,
            OptimisticLockRetryExecutor retryExecutor,
            ObjectMapper objectMapper,
            IdempotencyProperties properties,
            Clock clock) {
        this.idempotencyRecordRepository = Objects.requireNonNull(idempotencyRecordRepository);
        this.userRepository = Objects.requireNonNull(userRepository);
        this.idempotencyCache = Objects.requireNonNull(idempotencyCache);
        this.retryExecutor = Objects.requireNonNull(retryExecutor);
        this.objectMapper = Objects.requireNonNull(objectMapper);
        this.properties = Objects.requireNonNull(properties);
        this.clock = Objects.requireNonNull(clock);
    }

    public <T> IdempotentResult<T> executeIdempotent(
            Long userId,
            String rawIdempotencyKey,
            String requestMethod,
            String requestPath,
            Object canonicalPayload,
            int successStatus,
            Class<T> responseType,
            Supplier<T> transactionalAction) {
        if (rawIdempotencyKey == null) {
            T result = retryExecutor.executeInTransaction(transactionalAction);
            return new IdempotentResult<>(successStatus, result, false);
        }

        String key = normalizeAndValidateKey(rawIdempotencyKey);
        String requestHash = computeRequestHash(requestMethod, requestPath, canonicalPayload);

        Optional<IdempotentResult<T>> cacheHit = checkRedisCache(userId, key, requestMethod, requestPath, requestHash, responseType);
        if (cacheHit.isPresent()) {
            return cacheHit.get();
        }

        String lockToken = UUID.randomUUID().toString();
        LockWaitResult<T> lockResult = acquireLockOrObserveCompletion(
                userId, key, lockToken, requestMethod, requestPath, requestHash, responseType);
        if (lockResult.completedResult() != null) {
            return lockResult.completedResult();
        }

        try {
            Optional<IdempotentResult<T>> postLockCacheHit = checkRedisCache(
                    userId, key, requestMethod, requestPath, requestHash, responseType);
            if (postLockCacheHit.isPresent()) {
                return postLockCacheHit.get();
            }

            Optional<CachedEntry> existingRecord = findActiveDbRecordAndWarmCache(userId, key);
            if (existingRecord.isPresent()) {
                return replayOrThrowConflict(existingRecord.get(), requestMethod, requestPath, requestHash, responseType);
            }

            deleteExpiredDbRecord(userId, key);

            try {
                ExecutionOutcome<T> outcome = retryExecutor.executeInTransaction(() -> {
                    T result = transactionalAction.get();
                    String responseJson = serialize(result);
                    Instant expiresAt = clock.instant().plus(properties.ttl());
                    User userRef = userRepository.getReferenceById(userId);
                    IdempotencyRecord record = new IdempotencyRecord(
                            userRef,
                            key,
                            requestMethod,
                            requestPath,
                            requestHash,
                            successStatus,
                            responseJson,
                            expiresAt);
                    idempotencyRecordRepository.saveAndFlush(record);
                    return new ExecutionOutcome<>(result, responseJson, expiresAt);
                });

                CachedEntry cachedEntry = new CachedEntry(
                        requestMethod,
                        requestPath,
                        requestHash,
                        successStatus,
                        outcome.responseJson(),
                        outcome.expiresAt());
                Duration remainingTtl = Duration.between(clock.instant(), outcome.expiresAt());
                idempotencyCache.put(userId, key, cachedEntry, remainingTtl);
                return new IdempotentResult<>(successStatus, outcome.result(), false);
            } catch (DataIntegrityViolationException ex) {
                Optional<CachedEntry> concurrentRecord = awaitConcurrentDbRecord(userId, key);
                if (concurrentRecord.isPresent()) {
                    return replayOrThrowConflict(
                            concurrentRecord.get(), requestMethod, requestPath, requestHash, responseType);
                }
                throw ex;
            }
        } finally {
            if (lockResult.lockAcquired()) {
                idempotencyCache.releaseLock(userId, key, lockToken);
            }
        }
    }

    private record LockWaitResult<T>(boolean lockAcquired, IdempotentResult<T> completedResult) {
    }

    private <T> LockWaitResult<T> acquireLockOrObserveCompletion(
            Long userId,
            String key,
            String lockToken,
            String requestMethod,
            String requestPath,
            String requestHash,
            Class<T> responseType) {
        if (idempotencyCache.tryAcquireLock(userId, key, lockToken, properties.lockLease())) {
            return new LockWaitResult<>(true, null);
        }

        long deadlineNanos = System.nanoTime() + properties.lockWaitTimeout().toNanos();
        while (System.nanoTime() < deadlineNanos && !Thread.currentThread().isInterrupted()) {
            Optional<IdempotentResult<T>> cacheHit = checkRedisCache(
                    userId, key, requestMethod, requestPath, requestHash, responseType);
            if (cacheHit.isPresent()) {
                return new LockWaitResult<>(false, cacheHit.get());
            }
            if (idempotencyCache.tryAcquireLock(userId, key, lockToken, properties.lockLease())) {
                return new LockWaitResult<>(true, null);
            }
            sleepUninterruptibly(LOCK_POLL_INTERVAL_MS);
        }

        Optional<IdempotentResult<T>> finalCacheCheck = checkRedisCache(
                userId, key, requestMethod, requestPath, requestHash, responseType);
        if (finalCacheCheck.isPresent()) {
            return new LockWaitResult<>(false, finalCacheCheck.get());
        }
        return new LockWaitResult<>(false, null);
    }

    private <T> Optional<IdempotentResult<T>> checkRedisCache(
            Long userId,
            String key,
            String requestMethod,
            String requestPath,
            String requestHash,
            Class<T> responseType) {
        Instant now = clock.instant();
        Optional<CachedEntry> cached = idempotencyCache.get(userId, key);
        if (cached.isEmpty()) {
            return Optional.empty();
        }
        if (cached.get().isExpired(now)) {
            idempotencyCache.evict(userId, key);
            return Optional.empty();
        }
        return Optional.of(replayOrThrowConflict(cached.get(), requestMethod, requestPath, requestHash, responseType));
    }

    private Optional<CachedEntry> findActiveDbRecordAndWarmCache(Long userId, String key) {
        Instant now = clock.instant();
        Optional<CachedEntry> entryOpt = retryExecutor.executeReadOnly(() ->
                idempotencyRecordRepository.findByUserIdAndIdempotencyKey(userId, key)
                        .filter(record -> !record.isExpired(now))
                        .map(IdempotencyService::toCachedEntry));
        entryOpt.ifPresent(entry -> {
            Duration remainingTtl = Duration.between(now, entry.expiresAt());
            idempotencyCache.put(userId, key, entry, remainingTtl);
        });
        return entryOpt;
    }

    private Optional<CachedEntry> awaitConcurrentDbRecord(Long userId, String key) {
        for (int attempt = 1; attempt <= DB_RACE_LOOKUP_ATTEMPTS; attempt++) {
            Optional<CachedEntry> found = findActiveDbRecordAndWarmCache(userId, key);
            if (found.isPresent()) {
                return found;
            }
            if (attempt < DB_RACE_LOOKUP_ATTEMPTS) {
                sleepUninterruptibly(DB_RACE_LOOKUP_DELAY_MS);
            }
        }
        return Optional.empty();
    }

    private void deleteExpiredDbRecord(Long userId, String key) {
        Instant now = clock.instant();
        retryExecutor.executeWriteWithoutRetry(() -> idempotencyRecordRepository.deleteExpired(userId, key, now));
    }

    private <T> IdempotentResult<T> replayOrThrowConflict(
            CachedEntry entry,
            String requestMethod,
            String requestPath,
            String requestHash,
            Class<T> responseType) {
        if (!entry.requestMethod().equals(requestMethod)
                || !entry.requestPath().equals(requestPath)
                || !entry.requestHash().equals(requestHash)) {
            throw new ConflictException(
                    ErrorCode.IDEMPOTENCY_CONFLICT,
                    "Idempotency-Key was already used with a different request payload or endpoint.");
        }
        log.debug("Replaying idempotent response for {} {} with status={}",
                requestMethod, requestPath, entry.responseStatus());
        T deserialized = deserialize(entry.responseBody(), responseType);
        return new IdempotentResult<>(entry.responseStatus(), deserialized, true);
    }

    private static CachedEntry toCachedEntry(IdempotencyRecord record) {
        return new CachedEntry(
                record.getRequestMethod(),
                record.getRequestPath(),
                record.getRequestHash(),
                record.getResponseStatus(),
                record.getResponseBody(),
                record.getExpiresAt());
    }

    private static String normalizeAndValidateKey(String rawKey) {
        String trimmed = rawKey.trim();
        if (trimmed.isEmpty()) {
            throw new BusinessValidationException("Idempotency-Key header must not be blank.");
        }
        if (trimmed.length() > MAX_KEY_LENGTH) {
            throw new BusinessValidationException("Idempotency-Key header must not exceed 128 characters.");
        }
        return trimmed;
    }

    private String computeRequestHash(String method, String path, Object canonicalPayload) {
        try {
            String payloadJson = objectMapper.writeValueAsString(canonicalPayload);
            String canonicalInput = method + "\n" + path + "\n" + payloadJson;
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hashed = digest.digest(canonicalInput.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hashed);
        } catch (JsonProcessingException | NoSuchAlgorithmException ex) {
            throw new IllegalStateException("Failed to compute idempotency request hash", ex);
        }
    }

    private String serialize(Object payload) {
        try {
            return objectMapper.writeValueAsString(payload);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to serialize idempotent response payload", ex);
        }
    }

    private <T> T deserialize(String json, Class<T> responseType) {
        try {
            return objectMapper.readValue(json, responseType);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to deserialize cached idempotent response", ex);
        }
    }

    private static void sleepUninterruptibly(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
    }
}
