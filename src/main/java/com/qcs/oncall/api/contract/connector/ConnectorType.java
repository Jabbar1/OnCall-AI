package com.qcs.oncall.api.contract.connector;

import java.util.Map;
import java.util.Set;

/** Code-registered capability; implementations validate config but do not execute calls here. */
public interface ConnectorType {
    record Descriptor(String key, int schemaVersion, Set<String> operations) {
        public Descriptor {
            if (key == null || !key.matches("[a-z][a-z0-9-]{0,63}") || schemaVersion < 1)
                throw new IllegalArgumentException("Invalid connector descriptor");
            operations = Set.copyOf(operations);
            if (operations.isEmpty() || operations.size() > 200 || operations.stream().anyMatch(
                    op -> op.length() > 128 || !op.matches("[a-z][a-z0-9_-]*(\\.[a-z][a-z0-9_-]*)+")))
                throw new IllegalArgumentException("Invalid connector operations");
        }
    }
    Descriptor descriptor();
    void validateEndpoint(String endpointRef);
    void validateMapping(Map<String, String> mapping);
}
