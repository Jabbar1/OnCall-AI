package com.qcs.oncall.connectors.mock;

import com.qcs.oncall.api.contract.connector.ConnectorType;
import java.util.Map;
import java.util.Set;

public final class MockGithubReleaseType implements ConnectorType {
    public static final String OPERATION = "releases.diff";

    @Override public Descriptor descriptor() {
        return new Descriptor("mock-github-release", 1, Set.of(OPERATION));
    }

    @Override public void validateEndpoint(String endpoint) {
        if (!"mock://github-release".equals(endpoint)) throw new IllegalArgumentException("Mock release diff endpoint required");
    }

    @Override public void validateMapping(Map<String,String> mapping) {
        if (!Map.of("catalog","synthetic-release").equals(mapping)) {
            throw new IllegalArgumentException("Approved synthetic release catalog required");
        }
    }
}
