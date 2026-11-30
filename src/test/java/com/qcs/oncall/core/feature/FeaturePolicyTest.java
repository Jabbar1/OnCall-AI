package com.qcs.oncall.core.feature;

import com.qcs.oncall.api.contract.policy.*;
import com.qcs.oncall.app.security.MockDispatchAdmission;
import com.qcs.oncall.app.security.MockOperationAuthorization;
import com.qcs.oncall.api.contract.connector.ObservationProvider;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class FeaturePolicyTest {
    private final ExecutionRequest request=new ExecutionRequest("service","local","metrics","grafana.poll","actor","client");
    private PolicyStore.Snapshot state(boolean global,boolean environment,boolean app,boolean instance,boolean binding) {
        return new PolicyStore.Snapshot(global,environment,app,instance,binding,"MOCK","mock",1,"mock://x",Map.of(),
                Set.of("grafana.poll"),Set.of("grafana.poll"),List.of(new PolicyStore.Preference("CLIENT",true,1)),Map.of());
    }
    @Test void denyPrecedenceCannotBeOverriddenByClientPreference() {
        var store=mock(PolicyStore.class); var gate=new FeaturePolicy(store,r->true);
        var states=List.of(state(true,false,false,false,false),state(false,false,false,false,false),
                state(false,true,false,false,false),state(false,true,true,false,false),state(false,true,true,true,false));
        var reasons=List.of("GLOBAL_DENY","ENVIRONMENT_DENY","APPLICATION_DENY","INSTANCE_DENY","BINDING_DENY");
        for(int i=0;i<states.size();i++) {
            when(store.read(request)).thenReturn(Optional.of(states.get(i)));
            var decision=gate.authorize(request);
            assertEquals(PolicyGate.Status.DISABLED,decision.status()); assertEquals(reasons.get(i),decision.provenance());
        }
    }
    @Test void authorizationFailureAndMissingOrBrokenPolicyFailClosed() {
        var store=mock(PolicyStore.class);
        assertEquals(PolicyGate.Status.FORBIDDEN,new FeaturePolicy(store,r->false).authorize(request).status());
        verifyNoInteractions(store);
        var gate=new FeaturePolicy(store,r->true);
        when(store.read(request)).thenReturn(Optional.empty());
        assertEquals(PolicyGate.Status.MISSING,gate.authorize(request).status());
        when(store.read(request)).thenThrow(new IllegalStateException("database offline"));
        assertEquals(PolicyGate.Status.UNAVAILABLE,gate.authorize(request).status());
        doThrow(new PolicyStore.InvalidConfiguration()).when(store).read(request);
        assertEquals(PolicyGate.Status.INVALID_CONFIG,gate.authorize(request).status());
    }
    @Test void dispatcherNeverFallsBackToAnotherProvider() {
        var gate=mock(PolicyGate.class); var provider=mock(ObservationProvider.class);
        when(provider.typeKey()).thenReturn("other");
        when(gate.authorize(request)).thenReturn(new PolicyGate.Decision(PolicyGate.Status.ALLOWED,"Enabled","CLIENT",state(false,true,true,true,true)));
        assertEquals(PolicyDispatcher.Status.MISSING,new PolicyDispatcher(gate,new MockDispatchAdmission(),List.of(provider),1).execute(request).status());
        verify(provider,never()).observe(any(),any());
    }
    @Test void failedPolicyAndRevokedResultsNeverReturnSamples() {
        var gate=mock(PolicyGate.class); var provider=mock(ObservationProvider.class);
        when(provider.typeKey()).thenReturn("mock"); when(provider.schemaVersion()).thenReturn(1);
        when(provider.observe(any(),any())).thenReturn(new ObservationProvider.Observation(List.of()));
        var allow=new PolicyGate.Decision(PolicyGate.Status.ALLOWED,"Enabled","CLIENT",state(false,true,true,true,true));
        when(gate.authorize(request)).thenReturn(allow,new PolicyGate.Decision(PolicyGate.Status.DISABLED,"Revoked","GLOBAL_DENY",null));
        var result=new PolicyDispatcher(gate,new MockDispatchAdmission(),List.of(provider),1).execute(request);
        assertEquals(PolicyDispatcher.Status.REVOKED,result.status()); assertNull(result.observation());
    }
    @Test void concurrencyIsBoundedWithoutAnUnboundedQueue() throws Exception {
        var gate=mock(PolicyGate.class); var provider=mock(ObservationProvider.class);
        when(provider.typeKey()).thenReturn("mock"); when(provider.schemaVersion()).thenReturn(1);
        when(gate.authorize(request)).thenReturn(new PolicyGate.Decision(PolicyGate.Status.ALLOWED,"Enabled","CLIENT",state(false,true,true,true,true)));
        var entered=new CountDownLatch(1); var release=new CountDownLatch(1);
        when(provider.observe(any(),any())).thenAnswer(call->{ entered.countDown(); assertTrue(release.await(5,TimeUnit.SECONDS)); return new ObservationProvider.Observation(List.of()); });
        var dispatcher=new PolicyDispatcher(gate,new MockDispatchAdmission(),List.of(provider),1);
        try(var executor=Executors.newSingleThreadExecutor()) {
            var first=executor.submit(()->dispatcher.execute(request));
            try {
                assertTrue(entered.await(5,TimeUnit.SECONDS));
                assertEquals(PolicyDispatcher.Status.LIMIT_EXCEEDED,dispatcher.execute(request).status());
            } finally { release.countDown(); }
            assertEquals(PolicyDispatcher.Status.NO_DATA,first.get(5,TimeUnit.SECONDS).status());
        }
    }

    @Test void grantRevocationCannotCommitBetweenPolicyCheckAndProviderInvocation() throws Exception {
        var admission = new MockDispatchAdmission();
        var authorization = new MockOperationAuthorization(admission);
        authorization.replaceGrants(request.actor(), Set.of(new MockOperationAuthorization.Grant(
                request.service(), request.environment(), request.binding(), request.operation(), request.clientScope())));
        var store = mock(PolicyStore.class);
        when(store.read(request)).thenReturn(Optional.of(state(false, true, true, true, true)));
        var provider = mock(ObservationProvider.class);
        when(provider.typeKey()).thenReturn("mock");
        var checkingSchema = new CountDownLatch(1);
        var allowInvocation = new CountDownLatch(1);
        when(provider.schemaVersion()).thenAnswer(call -> {
            checkingSchema.countDown();
            assertTrue(allowInvocation.await(5, TimeUnit.SECONDS));
            return 1;
        });
        when(provider.observe(any(), any())).thenAnswer(call -> {
            assertTrue(authorization.allows(request));
            return new ObservationProvider.Observation(List.of());
        });
        var dispatcher = new PolicyDispatcher(new FeaturePolicy(store, authorization), admission, List.of(provider), 2);

        try (var executor = Executors.newFixedThreadPool(2)) {
            var dispatch = executor.submit(() -> dispatcher.execute(request));
            try {
                assertTrue(checkingSchema.await(5, TimeUnit.SECONDS));
                var revoking = new CountDownLatch(1);
                var revoke = executor.submit(() -> {
                    revoking.countDown();
                    authorization.replaceGrants(request.actor(), Set.of());
                });
                assertTrue(revoking.await(5, TimeUnit.SECONDS));
                assertThrows(TimeoutException.class, () -> revoke.get(200, TimeUnit.MILLISECONDS));
                allowInvocation.countDown();
                assertEquals(PolicyDispatcher.Status.NO_DATA, dispatch.get(5, TimeUnit.SECONDS).status());
                revoke.get(5, TimeUnit.SECONDS);
                assertEquals(PolicyDispatcher.Status.FORBIDDEN, dispatcher.execute(request).status());
                verify(provider, times(1)).observe(any(), any());
            } finally {
                allowInvocation.countDown();
            }
        }
    }
    @Test void scheduledPollUsesOnlyCurrentPollingGrantsAndEffectivePolicy() {
        var admission = new MockDispatchAdmission();
        var authorization = new MockOperationAuthorization(admission);
        var store = mock(PolicyStore.class);
        var gate = new FeaturePolicy(store, authorization);
        var provider = mock(ObservationProvider.class);
        when(provider.typeKey()).thenReturn("mock");
        when(provider.schemaVersion()).thenReturn(1);
        when(provider.observe(any(), any())).thenReturn(new ObservationProvider.Observation(List.of()));
        var dispatcher = new PolicyDispatcher(gate, admission, List.of(provider), 1);
        var scheduler = new com.qcs.oncall.app.scheduling.MockPollingScheduler(
                new PollingCoordinator(gate, dispatcher), authorization, request.actor(),
                mock(com.qcs.oncall.app.monitoring.HttpWindowRecorder.class),
                mock(com.qcs.oncall.app.monitoring.LogWindowRecorder.class));
        scheduler.poll();
        verifyNoInteractions(store);

        authorization.replaceGrants(request.actor(), Set.of(
                new MockOperationAuthorization.Grant("service", "local", "metrics", "grafana.poll", "client"),
                new MockOperationAuthorization.Grant("service", "local", "metrics", "grafana.query", "client")));
        when(store.read(request)).thenReturn(Optional.of(state(false, true, true, true, true)));
        scheduler.poll();
        when(store.read(request)).thenReturn(Optional.of(state(true, true, true, true, true)));
        scheduler.poll();
        authorization.replaceGrants(request.actor(), Set.of());
        scheduler.poll();
        verify(store, times(4)).read(request);
        verifyNoMoreInteractions(store);
        verify(provider, times(1)).observe(eq(request), any());
    }

    @Test void missingClientScopeAndNonPollingJobsAreRejected() {
        assertThrows(IllegalArgumentException.class,()->new ExecutionRequest("service","local","metrics","grafana.poll","actor",null));
        var coordinator=new PollingCoordinator(mock(PolicyGate.class),mock(PolicyDispatcher.class));
        assertThrows(IllegalArgumentException.class,()->coordinator.reconcile(List.of(new ExecutionRequest("service","local","metrics","grafana.query","actor","client"))));
        assertThrows(IllegalArgumentException.class,()->coordinator.reconcile(List.of(request,request)));
    }
}
