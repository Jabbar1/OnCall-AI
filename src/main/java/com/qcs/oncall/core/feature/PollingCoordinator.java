package com.qcs.oncall.core.feature;

import com.qcs.oncall.api.contract.policy.*;
import java.util.*;

/** Bounded reconciliation and guarded execution for a single polling tick. */
public final class PollingCoordinator {
    private final PolicyGate gate;
    private final PolicyDispatcher dispatcher;
    public PollingCoordinator(PolicyGate gate,PolicyDispatcher dispatcher) { this.gate=gate; this.dispatcher=dispatcher; }
    private List<ExecutionRequest> validate(List<ExecutionRequest> jobs) {
        var snapshot=List.copyOf(jobs);
        if(snapshot.size()>200 || new HashSet<>(snapshot).size()!=snapshot.size()
                || snapshot.stream().anyMatch(job->!job.operation().endsWith(".poll")))
            throw new IllegalArgumentException("Invalid bounded polling jobs");
        return snapshot;
    }
    public List<ExecutionRequest> reconcile(List<ExecutionRequest> candidates) {
        return validate(candidates).stream().filter(job->gate.authorize(job).allowed()).toList();
    }
    public Map<ExecutionRequest,PolicyDispatcher.Result> tick(List<ExecutionRequest> candidates) {
        Map<ExecutionRequest,PolicyDispatcher.Result> results=new LinkedHashMap<>();
        for(var job:reconcile(candidates)) results.put(job,dispatcher.execute(job)); // fresh execution check, never trust the plan
        return Collections.unmodifiableMap(results);
    }
}
