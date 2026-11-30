package com.qcs.oncall.core.investigation;

import com.qcs.oncall.api.contract.ai.IntelligenceProvider;
import com.qcs.oncall.api.contract.ai.IntelligenceProvider.*;
import com.qcs.oncall.api.contract.log.LogSearchProvider.Search;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.concurrent.*;
import java.util.function.BooleanSupplier;

public final class InvestigationSupervisor implements AutoCloseable {
    public enum Completion { PROVIDER, FALLBACK }
    public record Outcome(Completion completion, InvestigationResult result) {}
    public static final class Denied extends RuntimeException {
        public Denied() { super("Investigation scope is unavailable"); }
    }

    private final IntelligenceProvider provider;
    private final ScopedLogSearch logs;
    private final ExecutorService executor = new ThreadPoolExecutor(0, 2, 10, TimeUnit.SECONDS,
            new SynchronousQueue<>(), Thread.ofPlatform().daemon().name("investigation-", 0).factory());

    public InvestigationSupervisor(IntelligenceProvider provider, ScopedLogSearch logs) {
        this.provider = provider;
        this.logs = logs;
    }

    public Outcome investigate(InvestigationContext context, Search tool, BooleanSupplier allowed) {
        requireAllowed(allowed);
        if (tool != null && !sameScope(context, tool)) throw new Denied();
        long timeout = Math.min(context.budget().timeoutSeconds(), 10);
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(timeout);
        Future<Outcome> future = null;
        Outcome outcome;
        try {
            future = executor.submit(() -> run(context, tool, allowed, deadline));
            outcome = future.get(timeout, TimeUnit.SECONDS);
        } catch (RejectedExecutionException | TimeoutException unavailable) {
            outcome = fallback(context);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            outcome = fallback(context);
        } catch (ExecutionException failure) {
            if (failure.getCause() instanceof Denied denied) throw denied;
            outcome = fallback(context);
        } finally {
            if (future != null && !future.isDone()) future.cancel(true);
        }
        requireAllowed(allowed);
        return outcome;
    }

    private Outcome run(InvestigationContext original, Search tool, BooleanSupplier allowed, long deadline) {
        var context = original;
        if (tool != null && original.budget().maxToolCalls() > 0
                && original.allowedOperations().contains(tool.template().operation())) {
            requireAllowed(allowed);
            if (expired(deadline)) return fallback(context);
            var result = logs.search(tool);
            if (result.status() == ScopedLogSearch.Status.SUCCESS) {
                var combined = new LinkedHashMap<String, Evidence>();
                original.evidence().forEach(item -> combined.put(item.id(), item));
                InvestigationEvidence.from(result.findings()).forEach(item -> combined.putIfAbsent(item.id(), item));
                context = new InvestigationContext(1, original.investigationId(), original.applicationId(),
                        original.environment(), original.clientScope(), original.event(),
                        combined.values().stream().limit(50).toList(), original.allowedOperations(), original.budget());
            }
        }
        requireAllowed(allowed);
        if (expired(deadline)) return fallback(context);
        try {
            var result = provider.investigate(context);
            if (result == null) return fallback(context);
            result.validateAgainst(context);
            return new Outcome(Completion.PROVIDER, result);
        } catch (RuntimeException invalid) {
            return fallback(context);
        }
    }

    private static boolean expired(long deadline) {
        return Thread.currentThread().isInterrupted() || System.nanoTime() - deadline >= 0;
    }

    private static Outcome fallback(InvestigationContext context) {
        return new Outcome(Completion.FALLBACK, new InvestigationResult(1, context.investigationId(),
                "Partial investigation recorded " + context.evidence().size() + " evidence items.",
                RootCauseStatus.UNKNOWN, List.of(), List.of(), List.of(),
                List.of("A human must review the available evidence."), List.of(), true));
    }

    private static boolean sameScope(InvestigationContext context, Search tool) {
        var request = tool.execution();
        return context.applicationId().equals(request.service())
                && context.environment().equals(request.environment()) && context.clientScope().equals(request.clientScope());
    }

    private static void requireAllowed(BooleanSupplier allowed) {
        if (!allowed.getAsBoolean()) throw new Denied();
    }

    @Override public void close() {
        executor.shutdownNow();
    }
}
