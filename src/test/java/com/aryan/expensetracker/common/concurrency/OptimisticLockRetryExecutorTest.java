package com.aryan.expensetracker.common.concurrency;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.aryan.expensetracker.common.exception.BusinessValidationException;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionOperations;

class OptimisticLockRetryExecutorTest {

    @Test
    void retriesOptimisticLockFailureInFreshTransactionsUntilSuccess() {
        AtomicInteger txInvocations = new AtomicInteger();
        TransactionOperations fakeTx = new TransactionOperations() {
            @Override
            public <T> T execute(TransactionCallback<T> action) {
                txInvocations.incrementAndGet();
                TransactionStatus status = new SimpleTransactionStatus();
                return action.doInTransaction(status);
            }
        };
        OptimisticLockRetryExecutor executor = new OptimisticLockRetryExecutor(
                new OptimisticLockProperties(4, 1, 5), fakeTx, fakeTx);

        AtomicInteger attempts = new AtomicInteger();
        String result = executor.executeInTransaction(() -> {
            if (attempts.incrementAndGet() < 3) {
                throw new OptimisticLockingFailureException("stale version");
            }
            return "committed";
        });

        assertThat(result).isEqualTo("committed");
        assertThat(attempts.get()).isEqualTo(3);
        assertThat(txInvocations.get()).isEqualTo(3);
    }

    @Test
    void propagatesOptimisticLockFailureWhenMaxAttemptsExhausted() {
        TransactionOperations fakeTx = new TransactionOperations() {
            @Override
            public <T> T execute(TransactionCallback<T> action) {
                return action.doInTransaction(new SimpleTransactionStatus());
            }
        };
        OptimisticLockRetryExecutor executor = new OptimisticLockRetryExecutor(
                new OptimisticLockProperties(2, 0, 0), fakeTx, fakeTx);

        AtomicInteger attempts = new AtomicInteger();
        assertThatThrownBy(() -> executor.executeInTransaction(() -> {
            attempts.incrementAndGet();
            throw new OptimisticLockingFailureException("concurrent write");
        })).isInstanceOf(OptimisticLockingFailureException.class);

        assertThat(attempts.get()).isEqualTo(2);
    }

    @Test
    void doesNotRetryDomainValidationExceptions() {
        TransactionOperations fakeTx = new TransactionOperations() {
            @Override
            public <T> T execute(TransactionCallback<T> action) {
                return action.doInTransaction(new SimpleTransactionStatus());
            }
        };
        OptimisticLockRetryExecutor executor = new OptimisticLockRetryExecutor(
                new OptimisticLockProperties(5, 0, 0), fakeTx, fakeTx);

        AtomicInteger attempts = new AtomicInteger();
        assertThatThrownBy(() -> executor.executeInTransaction(() -> {
            attempts.incrementAndGet();
            throw new BusinessValidationException("bad input");
        })).isInstanceOf(BusinessValidationException.class);

        assertThat(attempts.get()).isEqualTo(1);
    }
}
