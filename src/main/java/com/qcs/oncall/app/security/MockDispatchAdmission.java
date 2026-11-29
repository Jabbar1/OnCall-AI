package com.qcs.oncall.app.security;

import com.qcs.oncall.api.contract.policy.DispatchAdmission;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** The application serializes mock observations and policy mutations within one process. */
public final class MockDispatchAdmission implements DispatchAdmission {
    private final ReentrantLock lock = new ReentrantLock(true);

    @Override
    public <T> T run(Supplier<T> action) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("Mock dispatch and policy mutations require a standalone transaction boundary");
        }
        try {
            if (!lock.tryLock(5, TimeUnit.SECONDS)) {
                throw new IllegalStateException("Mock admission timed out");
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Mock admission interrupted", interrupted);
        }
        try {
            return action.get();
        } finally {
            lock.unlock();
        }
    }
}
