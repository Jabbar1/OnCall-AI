package com.qcs.oncall.api.contract.policy;

public interface PolicyGate {
    enum Status { ALLOWED, DISABLED, FORBIDDEN, MISSING, UNAVAILABLE, INVALID_CONFIG }
    record Decision(Status status,String reason,String provenance,PolicyStore.Snapshot snapshot) {
        public boolean allowed() { return status==Status.ALLOWED; }
    }
    Decision authorize(ExecutionRequest request);
}
