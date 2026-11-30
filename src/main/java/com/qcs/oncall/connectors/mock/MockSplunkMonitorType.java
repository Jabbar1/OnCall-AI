package com.qcs.oncall.connectors.mock;

import com.qcs.oncall.api.contract.connector.ConnectorType;
import com.qcs.oncall.api.contract.log.LogSearchProvider.Template;
import java.util.Map;
import java.util.Set;

public final class MockSplunkMonitorType implements ConnectorType {
    @Override
    public Descriptor descriptor() {
        return new Descriptor("mock-splunk-monitor", 1, Set.of(Template.PERIODIC_ERRORS.operation()));
    }

    @Override
    public void validateEndpoint(String endpoint) {
        if (!"mock://splunk-monitor".equals(endpoint)) throw new IllegalArgumentException("Mock log monitor endpoint required");
    }

    @Override
    public void validateMapping(Map<String, String> mapping) {
        if (!Map.of("catalog", "synthetic-errors").equals(mapping)) {
            throw new IllegalArgumentException("Approved synthetic log monitor catalog required");
        }
    }
}
