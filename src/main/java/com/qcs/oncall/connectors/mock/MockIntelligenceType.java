package com.qcs.oncall.connectors.mock;

import com.qcs.oncall.api.contract.connector.ConnectorType;
import java.util.Map;
import java.util.Set;

public final class MockIntelligenceType implements ConnectorType {
    public static final String OPERATION = "ai.investigate";

    @Override
    public Descriptor descriptor() {
        return new Descriptor("mock-intelligence", 1, Set.of(OPERATION));
    }

    @Override
    public void validateEndpoint(String endpoint) {
        if (!"mock://intelligence".equals(endpoint)) throw new IllegalArgumentException("Mock intelligence endpoint required");
    }

    @Override
    public void validateMapping(Map<String, String> mapping) {
        if (!Map.of("purpose", "dlq-review").equals(mapping)) throw new IllegalArgumentException("Approved investigation purpose required");
    }
}
