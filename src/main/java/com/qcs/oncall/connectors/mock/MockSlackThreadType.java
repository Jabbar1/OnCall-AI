package com.qcs.oncall.connectors.mock;

import com.qcs.oncall.api.contract.connector.ConnectorType;
import java.util.Map;
import java.util.Set;

public final class MockSlackThreadType implements ConnectorType {
    public static final String OPERATION = "slack.mock-reply";

    @Override
    public Descriptor descriptor() {
        return new Descriptor("mock-slack-thread", 1, Set.of(OPERATION));
    }

    @Override
    public void validateEndpoint(String endpoint) {
        if (!"mock://slack-thread".equals(endpoint)) throw new IllegalArgumentException("Mock thread endpoint required");
    }

    @Override
    public void validateMapping(Map<String, String> mapping) {
        var channel = mapping.get("threadScope");
        if (mapping.size() != 1 || channel == null || !channel.matches("T[A-Z0-9]{1,31}:[CG][A-Z0-9]{1,31}")) {
            throw new IllegalArgumentException("An explicit synthetic workspace and channel are required");
        }
    }
}
