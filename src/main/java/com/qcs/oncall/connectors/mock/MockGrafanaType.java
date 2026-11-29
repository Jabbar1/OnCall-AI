package com.qcs.oncall.connectors.mock;

import com.qcs.oncall.api.contract.connector.ConnectorType;
import java.util.Map;
import java.util.Set;

/** Synthetic configuration only. No HTTP client, credentials or provider execution. */
public final class MockGrafanaType implements ConnectorType {
    @Override public Descriptor descriptor() {
        return new Descriptor("mock-grafana",1,Set.of("grafana.poll","grafana.query","grafana.metadata"));
    }
    @Override public void validateEndpoint(String endpoint) {
        if (!"mock://grafana".equals(endpoint)) throw new IllegalArgumentException("Mock endpoint required");
    }
    @Override public void validateMapping(Map<String,String> mapping) {
        if (!mapping.keySet().equals(Set.of("dashboardUid"))
                || !mapping.get("dashboardUid").matches("[A-Za-z0-9_-]{1,40}"))
            throw new IllegalArgumentException("An approved synthetic dashboard UID is required");
    }
}
