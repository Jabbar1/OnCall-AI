package com.qcs.oncall.core.feature;

import com.qcs.oncall.api.contract.policy.*;
import java.util.*;

/** Single-process, explicit-tick skeleton. No timer, background queue or durable lease yet. */
public final class PollingCoordinator {
    private final PolicyGate gate;
    private final PolicyDispatcher dispatcher;
    private List<ExecutionRequest> candidates=List.of();
    public PollingCoordinator(PolicyGate gate,PolicyDispatcher dispatcher) { this.gate=gate; this.dispatcher=dispatcher; }
    public synchronized void configure(List<ExecutionRequest> jobs) {
        var snapshot=List.copyOf(jobs);
        if(snapshot.size()>200 || new HashSet<>(snapshot).size()!=snapshot.size()
                || snapshot.stream().anyMatch(job->!job.operation().endsWith(".poll")))
            throw new IllegalArgumentException("Invalid bounded polling jobs");
        candidates=snapshot;
    }
    public synchronized List<ExecutionRequest> reconcile() {
        return candidates.stream().filter(job->gate.authorize(job).allowed()).toList();
    }
    public synchronized Map<ExecutionRequest,PolicyDispatcher.Result> tick() {
        Map<ExecutionRequest,PolicyDispatcher.Result> results=new LinkedHashMap<>();
        for(var job:reconcile()) results.put(job,dispatcher.execute(job)); // fresh execution check, never trust the plan
        return Collections.unmodifiableMap(results);
    }
}
