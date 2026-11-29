package com.qcs.oncall.app.config;

import com.qcs.oncall.app.security.MockDispatchAdmission;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class PolicyMutationTransactionsTest {
    @Test
    void dispatchWaitsForMutationCommit() throws Exception {
        var admission = new MockDispatchAdmission();
        var manager = mock(PlatformTransactionManager.class);
        var mutations = new PersistenceConfiguration().policyMutationTransactions(manager, admission);
        var status = new SimpleTransactionStatus();
        var committing = new CountDownLatch(1);
        var allowCommit = new CountDownLatch(1);
        var disabled = new AtomicBoolean();
        when(manager.getTransaction(any())).thenReturn(status);
        doAnswer(call -> {
            committing.countDown();
            assertTrue(allowCommit.await(5, TimeUnit.SECONDS));
            disabled.set(true);
            return null;
        }).when(manager).commit(status);

        try (var executor = Executors.newFixedThreadPool(2)) {
            var mutation = executor.submit(() -> mutations.execute(tx -> null));
            try {
                assertTrue(committing.await(5, TimeUnit.SECONDS));
                var dispatchStarted = new CountDownLatch(1);
                var dispatch = executor.submit(() -> {
                    dispatchStarted.countDown();
                    return admission.run(disabled::get);
                });
                assertTrue(dispatchStarted.await(5, TimeUnit.SECONDS));
                assertThrows(TimeoutException.class, () -> dispatch.get(200, TimeUnit.MILLISECONDS));
                allowCommit.countDown();
                mutation.get(5, TimeUnit.SECONDS);
                assertTrue(dispatch.get(5, TimeUnit.SECONDS));
            } finally {
                allowCommit.countDown();
            }
        }
    }

    @Test
    void rejectsAnAmbientTransactionBeforeStartingAnother() {
        var admission = new MockDispatchAdmission();
        var manager = mock(PlatformTransactionManager.class);
        var mutations = new PersistenceConfiguration().policyMutationTransactions(manager, admission);
        TransactionSynchronizationManager.setActualTransactionActive(true);
        try {
            assertThrows(IllegalStateException.class, () -> mutations.execute(tx -> null));
        } finally {
            TransactionSynchronizationManager.setActualTransactionActive(false);
        }
        verifyNoInteractions(manager);
    }
}
