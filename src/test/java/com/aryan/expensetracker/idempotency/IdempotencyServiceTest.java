package com.aryan.expensetracker.idempotency;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.aryan.expensetracker.common.concurrency.OptimisticLockProperties;
import com.aryan.expensetracker.common.concurrency.OptimisticLockRetryExecutor;
import com.aryan.expensetracker.common.exception.BusinessValidationException;
import com.aryan.expensetracker.common.exception.ConflictException;
import com.aryan.expensetracker.common.exception.ErrorCode;
import com.aryan.expensetracker.domain.entity.IdempotencyRecord;
import com.aryan.expensetracker.domain.entity.Role;
import com.aryan.expensetracker.domain.entity.User;
import com.aryan.expensetracker.domain.repository.IdempotencyRecordRepository;
import com.aryan.expensetracker.domain.repository.UserRepository;
import com.aryan.expensetracker.idempotency.IdempotencyCache.CachedEntry;
import com.aryan.expensetracker.idempotency.IdempotencyService.IdempotentResult;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionOperations;

class IdempotencyServiceTest {

    private record SamplePayload(String item, int amount) {
    }

    private record SampleResponse(Long id, String item, int amount) {
    }

    private static final Instant FIXED_NOW = Instant.parse("2026-12-22T12:00:00Z");

    private IdempotencyRecordRepository recordRepository;
    private UserRepository userRepository;
    private IdempotencyCache cache;
    private ObjectMapper objectMapper;
    private IdempotencyService service;
    private User user;

    @BeforeEach
    void setUp() {
        recordRepository = mock(IdempotencyRecordRepository.class);
        userRepository = mock(UserRepository.class);
        cache = mock(IdempotencyCache.class);
        objectMapper = new ObjectMapper()
                .registerModule(new JavaTimeModule())
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

        TransactionOperations directTx = new TransactionOperations() {
            @Override
            public <T> T execute(TransactionCallback<T> action) {
                return action.doInTransaction(new SimpleTransactionStatus());
            }
        };
        OptimisticLockRetryExecutor retryExecutor = new OptimisticLockRetryExecutor(
                new OptimisticLockProperties(3, 0, 0), directTx, directTx);

        service = new IdempotencyService(
                recordRepository,
                userRepository,
                cache,
                retryExecutor,
                objectMapper,
                new IdempotencyProperties(Duration.ofHours(24), Duration.ofMillis(50), Duration.ofSeconds(10)),
                Clock.fixed(FIXED_NOW, ZoneOffset.UTC));

        user = new User("aryan@example.com", "hash", "Aryan", Role.ROLE_USER);
        ReflectionTestUtils.setField(user, "id", 5L);
        when(userRepository.getReferenceById(5L)).thenReturn(user);
        when(cache.tryAcquireLock(eq(5L), any(), any(), any())).thenReturn(true);
    }

    @Test
    void bypassesIdempotencyWhenHeaderIsNullAndValidatesBlankOrOversizedKeys() {
        AtomicInteger calls = new AtomicInteger();
        IdempotentResult<SampleResponse> result = service.executeIdempotent(
                5L,
                null,
                "POST",
                "/api/v1/expenses",
                new SamplePayload("Coffee", 100),
                201,
                SampleResponse.class,
                () -> {
                    calls.incrementAndGet();
                    return new SampleResponse(1L, "Coffee", 100);
                });

        assertThat(result.replayed()).isFalse();
        assertThat(result.statusCode()).isEqualTo(201);
        assertThat(calls.get()).isEqualTo(1);
        verify(recordRepository, never()).saveAndFlush(any());

        assertThatThrownBy(() -> service.executeIdempotent(
                5L, "   ", "POST", "/api/v1/expenses", new SamplePayload("Coffee", 100),
                201, SampleResponse.class, () -> new SampleResponse(1L, "Coffee", 100)))
                .isInstanceOf(BusinessValidationException.class);

        assertThatThrownBy(() -> service.executeIdempotent(
                5L, "k".repeat(129), "POST", "/api/v1/expenses", new SamplePayload("Coffee", 100),
                201, SampleResponse.class, () -> new SampleResponse(1L, "Coffee", 100)))
                .isInstanceOf(BusinessValidationException.class);
    }

    @Test
    void savesRecordAndCachesOnFirstCallThenReplaysAndDetectsPayloadConflicts() {
        when(cache.get(5L, "key-1")).thenReturn(Optional.empty());
        when(recordRepository.findByUserIdAndIdempotencyKey(5L, "key-1")).thenReturn(Optional.empty());

        IdempotentResult<SampleResponse> first = service.executeIdempotent(
                5L,
                "key-1",
                "POST",
                "/api/v1/expenses",
                new SamplePayload("Lunch", 250),
                201,
                SampleResponse.class,
                () -> new SampleResponse(10L, "Lunch", 250));

        assertThat(first.replayed()).isFalse();
        assertThat(first.body().id()).isEqualTo(10L);
        verify(recordRepository).saveAndFlush(any(IdempotencyRecord.class));
        verify(cache).put(eq(5L), eq("key-1"), any(CachedEntry.class), eq(Duration.ofHours(24)));
        verify(cache).releaseLock(eq(5L), eq("key-1"), any());

        // Capture what was cached and simulate a Redis fast-path hit on retry
        org.mockito.ArgumentCaptor<CachedEntry> captor = org.mockito.ArgumentCaptor.forClass(CachedEntry.class);
        verify(cache).put(eq(5L), eq("key-1"), captor.capture(), any());
        CachedEntry storedEntry = captor.getValue();

        when(cache.get(5L, "key-1")).thenReturn(Optional.of(storedEntry));
        AtomicInteger actionCalls = new AtomicInteger();
        IdempotentResult<SampleResponse> replay = service.executeIdempotent(
                5L,
                "key-1",
                "POST",
                "/api/v1/expenses",
                new SamplePayload("Lunch", 250),
                201,
                SampleResponse.class,
                () -> {
                    actionCalls.incrementAndGet();
                    return new SampleResponse(99L, "Lunch", 250);
                });

        assertThat(replay.replayed()).isTrue();
        assertThat(replay.statusCode()).isEqualTo(201);
        assertThat(replay.body().id()).isEqualTo(10L);
        assertThat(actionCalls.get()).isZero();

        // Conflicting payload with same key fails with 409 IDEMPOTENCY_CONFLICT
        assertThatThrownBy(() -> service.executeIdempotent(
                5L,
                "key-1",
                "POST",
                "/api/v1/expenses",
                new SamplePayload("Lunch", 999),
                201,
                SampleResponse.class,
                () -> new SampleResponse(100L, "Lunch", 999)))
                .isInstanceOf(ConflictException.class)
                .extracting(ex -> ((ConflictException) ex).getErrorCode())
                .isEqualTo(ErrorCode.IDEMPOTENCY_CONFLICT);
    }

    @Test
    void recoversWinnerResponseOnConcurrentUniqueConstraintViolation() throws Exception {
        SamplePayload payload = new SamplePayload("Taxi", 400);
        String canonicalJson = objectMapper.writeValueAsString(new SampleResponse(55L, "Taxi", 400));

        // First call computes the same hash by capturing from a mock record
        when(cache.get(5L, "race-key")).thenReturn(Optional.empty());
        when(recordRepository.saveAndFlush(any(IdempotencyRecord.class)))
                .thenThrow(new DataIntegrityViolationException("uk_idempotency_user_key"));

        // Capture the IdempotencyRecord passed into saveAndFlush to reuse its exact requestHash
        org.mockito.ArgumentCaptor<IdempotencyRecord> recordCaptor =
                org.mockito.ArgumentCaptor.forClass(IdempotencyRecord.class);
        when(recordRepository.findByUserIdAndIdempotencyKey(5L, "race-key"))
                .thenReturn(Optional.empty())
                .thenAnswer(inv -> {
                    verify(recordRepository).saveAndFlush(recordCaptor.capture());
                    IdempotencyRecord attempted = recordCaptor.getValue();
                    return Optional.of(new IdempotencyRecord(
                            user,
                            "race-key",
                            "POST",
                            "/api/v1/expenses",
                            attempted.getRequestHash(),
                            201,
                            canonicalJson,
                            FIXED_NOW.plus(Duration.ofHours(24))));
                });

        IdempotentResult<SampleResponse> recovered = service.executeIdempotent(
                5L,
                "race-key",
                "POST",
                "/api/v1/expenses",
                payload,
                201,
                SampleResponse.class,
                () -> new SampleResponse(56L, "Taxi", 400));

        assertThat(recovered.replayed()).isTrue();
        assertThat(recovered.statusCode()).isEqualTo(201);
        assertThat(recovered.body().id()).isEqualTo(55L);
    }
}
