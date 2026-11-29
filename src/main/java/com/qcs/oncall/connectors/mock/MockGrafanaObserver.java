package com.qcs.oncall.connectors.mock;

import com.qcs.oncall.api.contract.connector.ObservationProvider;
import com.qcs.oncall.api.contract.policy.*;
import java.time.Clock;
import java.util.List;

public final class MockGrafanaObserver implements ObservationProvider {
    private final Clock clock;
    public MockGrafanaObserver(Clock clock) { this.clock=clock; }
    @Override public String typeKey() { return "mock-grafana"; }
    @Override public int schemaVersion() { return 1; }
    @Override public Observation observe(ExecutionRequest request,PolicyStore.Snapshot configuration) {
        var type=new MockGrafanaType();
        type.validateEndpoint(configuration.endpointRef());
        type.validateMapping(configuration.mapping());
        if(!type.descriptor().operations().contains(request.operation())) throw new IllegalArgumentException("Unsupported operation");
        return new Observation(List.of(new Sample(1.0,clock.instant())));
    }
}
