package com.aryan.expensetracker.common.concurrency;

import java.util.Objects;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Executes write transactions with bounded retries outside the transaction boundary on
 * {@link OptimisticLockingFailureException}.
 *
 * <p>Each attempt runs with {@code PROPAGATION_REQUIRES_NEW} so MySQL {@code REPEATABLE_READ}
 * receives a fresh MVCC snapshot and JPA clears any stale {@code @Version} state on retry.
 */
@Component
public class OptimisticLockRetryExecutor {

    private static final Logger log = LoggerFactory.getLogger(OptimisticLockRetryExecutor.class);

    private final OptimisticLockProperties properties;
    private final TransactionOperations writeTxOperations;
    private final TransactionOperations readTxOperations;

    @Autowired
    public OptimisticLockRetryExecutor(
            OptimisticLockProperties properties,
            PlatformTransactionManager transactionManager) {
        this(
                properties,
                createRequiresNewTemplate(transactionManager, false),
                createRequiresNewTemplate(transactionManager, true));
    }

    public OptimisticLockRetryExecutor(
            OptimisticLockProperties properties,
            TransactionOperations writeTxOperations,
            TransactionOperations readTxOperations) {
        this.properties = Objects.requireNonNull(properties, "properties must not be null");
        this.writeTxOperations = Objects.requireNonNull(writeTxOperations, "writeTxOperations must not be null");
        this.readTxOperations = Objects.requireNonNull(readTxOperations, "readTxOperations must not be null");
    }

    public <T> T executeInTransaction(Supplier<T> action) {
        Objects.requireNonNull(action, "action must not be null");
        int maxAttempts = properties.optimisticLockMaxAttempts();

        for (int attempt = 1; attempt <= maxAttempts; attempt++) {
            try {
                return writeTxOperations.execute(status -> action.get());
            } catch (OptimisticLockingFailureException ex) {
                if (attempt >= maxAttempts) {
                    log.warn("Exhausted {} optimistic lock attempt(s); surfacing conflict.", maxAttempts);
                    throw ex;
                }
                long delayMs = computeJitteredBackoffMs(attempt);
                log.debug(
                        "Optimistic lock conflict on attempt {}/{}; retrying in {} ms",
                        attempt,
                        maxAttempts,
                        delayMs);
                sleepQuietly(delayMs, ex);
            }
        }
        throw new IllegalStateException("Unreachable retry loop termination");
    }

    public <T> T executeReadOnly(Supplier<T> action) {
        Objects.requireNonNull(action, "action must not be null");
        return readTxOperations.execute(status -> action.get());
    }

    public void executeWriteWithoutRetry(Runnable action) {
        Objects.requireNonNull(action, "action must not be null");
        writeTxOperations.executeWithoutResult(status -> action.run());
    }

    private long computeJitteredBackoffMs(int attempt) {
        long initial = properties.optimisticLockInitialBackoffMs();
        long max = properties.optimisticLockMaxBackoffMs();
        if (initial <= 0 || max <= 0) {
            return 0L;
        }
        long exponential = initial * (1L << Math.min(attempt - 1, 10));
        long capped = Math.min(exponential, max);
        long half = Math.max(1L, capped / 2L);
        return ThreadLocalRandom.current().nextLong(half, capped + 1L);
    }

    private static void sleepQuietly(long delayMs, OptimisticLockingFailureException cause) {
        if (delayMs <= 0) {
            return;
        }
        try {
            Thread.sleep(delayMs);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw cause;
        }
    }

    private static TransactionTemplate createRequiresNewTemplate(
            PlatformTransactionManager transactionManager,
            boolean readOnly) {
        TransactionTemplate template = new TransactionTemplate(
                Objects.requireNonNull(transactionManager, "transactionManager must not be null"));
        template.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        template.setReadOnly(readOnly);
        return template;
    }
}
