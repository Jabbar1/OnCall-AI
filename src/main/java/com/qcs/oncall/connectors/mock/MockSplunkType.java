package com.qcs.oncall.connectors.mock;

import com.qcs.oncall.api.contract.connector.ConnectorType;
import com.qcs.oncall.api.contract.log.LogSearchProvider.Template;
import java.util.Map;
import java.util.Set;

public final class MockSplunkType implements ConnectorType {
    @Override
    public Descriptor descriptor() {
        return new Descriptor("mock-splunk", 1, Set.of(Template.DLQ_ERRORS.operation()));
    }

    @Override
    public void validateEndpoint(String endpoint) {
        if (!"mock://splunk".equals(endpoint)) throw new IllegalArgumentException("Mock endpoint required");
    }

    @Override
    public void validateMapping(Map<String, String> mapping) {
        if (!Map.of("catalog", "synthetic-dlq").equals(mapping)) {
            throw new IllegalArgumentException("Approved synthetic log catalog required");
        }
    }
}
