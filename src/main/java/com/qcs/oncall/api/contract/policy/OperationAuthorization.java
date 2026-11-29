package com.qcs.oncall.api.contract.policy;

/** Must consult current grants; feature preferences cannot grant caller authorization. */
@FunctionalInterface
public interface OperationAuthorization { boolean allows(ExecutionRequest request); }
