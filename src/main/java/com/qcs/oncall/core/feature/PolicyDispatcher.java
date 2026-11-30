package com.qcs.oncall.core.feature;

import com.qcs.oncall.api.contract.policy.*;
import com.qcs.oncall.api.contract.connector.ObservationProvider;
import java.util.*;
import java.util.concurrent.Semaphore;

public final class PolicyDispatcher {
    public enum Status { SUCCESS, NO_DATA, DISABLED, FORBIDDEN, MISSING, UNAVAILABLE, INVALID_CONFIG, LIMIT_EXCEEDED, REVOKED }
    /** Internal observation result. The admitted policy is retained for deferred consumers. */
    public record Result(Status status,String reason,ObservationProvider.Observation observation,
                         PolicyStore.Snapshot admittedPolicy) {}
    private final PolicyGate gate;
    private final DispatchAdmission admission;
    private final Map<String,ObservationProvider> providers;
    private final Semaphore slots;
    public PolicyDispatcher(PolicyGate gate,DispatchAdmission admission,List<ObservationProvider> providers,int concurrency) {
        if(concurrency<1 || concurrency>32) throw new IllegalArgumentException("Invalid concurrency");
        Map<String,ObservationProvider> map=new HashMap<>();
        for(var provider:providers) if(map.putIfAbsent(provider.typeKey(),provider)!=null) throw new IllegalArgumentException("Duplicate provider");
        this.gate=gate; this.admission=Objects.requireNonNull(admission); this.providers=Map.copyOf(map); this.slots=new Semaphore(concurrency);
    }
    public Result execute(ExecutionRequest request) {
        if(!slots.tryAcquire()) return result(Status.LIMIT_EXCEEDED,"Dispatch concurrency limit");
        try {
            return admission.run(() -> executeAdmitted(request));
        } catch(RuntimeException failure) {
            return result(Status.UNAVAILABLE,"Execution unavailable");
        } finally { slots.release(); }
    }
    private Result executeAdmitted(ExecutionRequest request) {
        var before=gate.authorize(request);
        if(!before.allowed()) return result(Status.valueOf(before.status().name()),before.reason());
        var provider=providers.get(before.snapshot().typeKey());
        if(provider==null) return result(Status.MISSING,"Provider missing; no fallback");
        if(provider.schemaVersion()!=before.snapshot().schemaVersion()) return result(Status.INVALID_CONFIG,"Provider schema mismatch");
        var observation=provider.observe(request,before.snapshot());
        var after=gate.authorize(request);
        if(!after.allowed() || !before.snapshot().equals(after.snapshot()))
            return result(Status.REVOKED,"Result discarded after policy/configuration change");
        if(observation==null) return result(Status.UNAVAILABLE,"No provider response");
        return new Result(observation.samples().isEmpty()?Status.NO_DATA:Status.SUCCESS,
                "Synthetic observation",observation,after.snapshot());
    }
    private Result result(Status status,String reason) { return new Result(status,reason,null,null); }
}
