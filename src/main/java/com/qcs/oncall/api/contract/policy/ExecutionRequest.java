package com.qcs.oncall.api.contract.policy;

/** Internal authenticated identity and explicit scope; never construct from an untrusted actor payload. */
public record ExecutionRequest(String service, String environment, String binding, String operation,
                               String actor, String clientScope) {
    public ExecutionRequest {
        key(service,128); key(environment,64); key(binding,128); key(clientScope,64);
        if (operation==null || operation.length()>128 || !operation.matches("[a-z][a-z0-9_-]*(\\.[a-z][a-z0-9_-]*)+"))
            throw new IllegalArgumentException("Invalid operation key");
        if (actor==null || !actor.matches("[A-Za-z0-9@._:-]{1,128}")) throw new IllegalArgumentException("Invalid actor");
    }
    private static void key(String value,int max) {
        if(value==null || value.length()>max || !value.matches("[a-z][a-z0-9_-]*")) throw new IllegalArgumentException("Explicit canonical scope is required");
    }
}
