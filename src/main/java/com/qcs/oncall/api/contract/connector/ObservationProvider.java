package com.qcs.oncall.api.contract.connector;

import com.qcs.oncall.api.contract.policy.ExecutionRequest;
import com.qcs.oncall.api.contract.policy.PolicyStore;
import java.time.Instant;
import java.util.List;

/** Narrow synthetic observation boundary. No raw query, URL or publication tool. */
public interface ObservationProvider {
    String typeKey();
    int schemaVersion();
    record Sample(double value,Instant observedAt) {
        public Sample { if(!Double.isFinite(value) || observedAt==null) throw new IllegalArgumentException("Invalid sample"); }
    }
    record Observation(List<Sample> samples) {
        public Observation { samples=List.copyOf(samples); if(samples.size()>200) throw new IllegalArgumentException("Result limit exceeded"); }
    }
    Observation observe(ExecutionRequest request,PolicyStore.Snapshot configuration);
}
