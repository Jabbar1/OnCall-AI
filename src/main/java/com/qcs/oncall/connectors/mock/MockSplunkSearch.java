package com.qcs.oncall.connectors.mock;

import com.qcs.oncall.api.contract.log.LogSearchProvider;
import com.qcs.oncall.api.contract.connector.ConnectorType;
import com.qcs.oncall.api.contract.policy.PolicyStore;
import java.util.List;

public final class MockSplunkSearch implements LogSearchProvider {
    private final ConnectorType type;

    public MockSplunkSearch(ConnectorType type) {
        this.type = type;
    }

    @Override public String typeKey() { return type.descriptor().key(); }
    @Override public int schemaVersion() { return type.descriptor().schemaVersion(); }

    @Override
    public List<ErrorGroup> search(Search search, PolicyStore.Snapshot configuration) {
        type.validateEndpoint(configuration.endpointRef());
        type.validateMapping(configuration.mapping());
        if (!type.descriptor().operations().contains(search.template().operation())) {
            throw new IllegalArgumentException("Unsupported log fixture template");
        }
        return List.of(new ErrorGroup("synthetic-worker", ErrorCode.DEPENDENCY_TIMEOUT, 3, search.from()));
    }
}
