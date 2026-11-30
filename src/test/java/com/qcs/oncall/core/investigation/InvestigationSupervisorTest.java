package com.qcs.oncall.core.investigation;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.qcs.oncall.api.contract.ai.IntelligenceProvider;
import com.qcs.oncall.api.contract.ai.IntelligenceProvider.*;
import com.qcs.oncall.api.contract.log.LogSearchProvider.Search;
import com.qcs.oncall.api.contract.log.LogSearchProvider.Template;
import com.qcs.oncall.api.contract.policy.ExecutionRequest;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class InvestigationSupervisorTest {
    @Test
    void enforcesToolBudgetAndScopeAndReturnsPartialOnProviderFailure() throws Exception {
        var fixture = fixture();
        var logs = mock(ScopedLogSearch.class);
        var provider = mock(IntelligenceProvider.class);
        when(provider.investigate(any())).thenThrow(new IllegalStateException("Synthetic outage"));
        var template = Template.DLQ_ERRORS;
        var scoped = new ExecutionRequest(fixture.applicationId(),fixture.environment(),"logs",
                template.operation(),"fixture-actor",fixture.clientScope());
        var from = fixture.event().occurredAt();
        var tool = new Search(scoped,template,from,from.plusSeconds(60),5);
        try (var supervisor = new InvestigationSupervisor(provider,logs)) {
            var outcome = supervisor.investigate(context(fixture,0),tool,() -> true);
            assertEquals(InvestigationSupervisor.Completion.FALLBACK,outcome.completion());
            assertEquals(RootCauseStatus.UNKNOWN,outcome.result().rootCauseStatus());
            verifyNoInteractions(logs);
            when(logs.search(tool)).thenReturn(new ScopedLogSearch.Result(ScopedLogSearch.Status.NO_DATA,List.of()));
            assertEquals(InvestigationSupervisor.Completion.FALLBACK,supervisor.investigate(context(fixture,1),tool,() -> true).completion());
            verify(logs).search(tool);
            assertThrows(InvestigationSupervisor.Denied.class, () -> supervisor.investigate(context(fixture,1),
                    new Search(new ExecutionRequest(scoped.service(),scoped.environment(),scoped.binding(),
                            scoped.operation(),scoped.actor(),"other-client"),template,from,from.plusSeconds(60),5),() -> true));
            assertThrows(InvestigationSupervisor.Denied.class, () -> supervisor.investigate(context(fixture,1),tool,() -> false));
        }
    }

    @Test
    void timeoutReturnsFallbackAndEvidenceIsSuppressedOnRevocation() throws Exception {
        var fixture = context(fixture(),0);
        var logs = mock(ScopedLogSearch.class);
        var entered = new CountDownLatch(1);
        try (var supervisor = new InvestigationSupervisor(input -> {
            entered.countDown();
            try {
                new CountDownLatch(1).await();
                throw new AssertionError("Unexpected release");
            } catch (InterruptedException cancelled) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("Cancelled");
            }
        },logs)) {
            assertEquals(InvestigationSupervisor.Completion.FALLBACK,supervisor.investigate(fixture,null,() -> true).completion());
            assertEquals(0,entered.getCount());
        }
        var allowed = new java.util.concurrent.atomic.AtomicBoolean(true);
        try (var supervisor = new InvestigationSupervisor(input -> {
            allowed.set(false);
            return new com.qcs.oncall.ai.mock.MockIntelligenceProvider().investigate(input);
        },logs)) {
            assertThrows(InvestigationSupervisor.Denied.class, () -> supervisor.investigate(fixture,null,allowed::get));
        }
    }

    @Test
    void authorizationThatFinishesAfterTheDeadlineDoesNotStartATool() throws Exception {
        var fixture = context(fixture(),1);
        var logs = mock(ScopedLogSearch.class);
        var provider = mock(IntelligenceProvider.class);
        var checks = new java.util.concurrent.atomic.AtomicInteger();
        var unblock = new CountDownLatch(1);
        var start = fixture.event().occurredAt();
        var request = new ExecutionRequest(fixture.applicationId(),fixture.environment(),"logs",
                Template.DLQ_ERRORS.operation(),"fixture-actor",fixture.clientScope());
        var tool = new Search(request,Template.DLQ_ERRORS,start,start.plusSeconds(60),5);
        try (var supervisor = new InvestigationSupervisor(provider,logs)) {
            try {
                var outcome = supervisor.investigate(fixture,tool,() -> {
                    if (checks.incrementAndGet() == 2) awaitIgnoringInterrupt(unblock);
                    return true;
                });
                assertEquals(InvestigationSupervisor.Completion.FALLBACK,outcome.completion());
            } finally {
                unblock.countDown();
            }
            verify(logs,after(200).never()).search(any());
            verifyNoInteractions(provider);
        }
    }

    private static void awaitIgnoringInterrupt(CountDownLatch unblock) {
        boolean waiting = true;
        while (waiting) {
            try {
                waiting = !unblock.await(3,java.util.concurrent.TimeUnit.SECONDS);
                if (waiting) throw new AssertionError("Authorization test did not resume");
            } catch (InterruptedException ignored) {
                // Simulates a control-plane authorization read that does not honor cancellation.
            }
        }
    }

    private static InvestigationContext fixture() throws Exception {
        return new ObjectMapper().findAndRegisterModules()
                .readValue(Path.of("examples/ai-request.json").toFile(), InvestigationContext.class);
    }

    private static InvestigationContext context(InvestigationContext fixture, int tools) {
        return new InvestigationContext(1,fixture.investigationId(),fixture.applicationId(),fixture.environment(),
                fixture.clientScope(),fixture.event(),fixture.evidence(),List.of(Template.DLQ_ERRORS.operation()),new Budget(tools,1));
    }
}
