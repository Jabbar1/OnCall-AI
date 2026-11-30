package com.qcs.oncall.connectors.mock;

import com.qcs.oncall.api.contract.connector.ConnectorType;
import com.qcs.oncall.api.contract.connector.ObservationProvider;
import com.qcs.oncall.api.contract.policy.ExecutionRequest;
import com.qcs.oncall.api.contract.policy.PolicyStore;
import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;

/** Local fixture implementing only declared metric reads. */
public final class MockMetricObserver implements ConnectorType, ObservationProvider {
    private final Descriptor descriptor;
    private final String endpoint;
    private final String mappingKey;
    private final Map<String, Double> samples;
    private final Clock clock;

    public MockMetricObserver(String type, String endpoint, String mappingKey, Map<String, Double> samples, Clock clock) {
        if (!samples.keySet().equals(com.qcs.oncall.api.contract.metric.MetricCatalogue.operations(type))) {
            throw new IllegalArgumentException("Mock metrics must match the catalogue");
        }
        this.descriptor = new Descriptor(type, 1, samples.keySet());
        this.endpoint = endpoint;
        this.mappingKey = mappingKey;
        this.samples = Map.copyOf(samples);
        this.clock = clock;
    }

    @Override public Descriptor descriptor() { return descriptor; }
    @Override public String typeKey() { return descriptor.key(); }
    @Override public int schemaVersion() { return descriptor.schemaVersion(); }

    @Override public void validateEndpoint(String value) {
        if (!endpoint.equals(value)) throw new IllegalArgumentException("Mock metric endpoint required");
    }

    @Override public void validateMapping(Map<String, String> mapping) {
        var key = mapping.get(mappingKey);
        if (mapping.size() != 1 || key == null || !key.matches("[a-z][a-z0-9_-]{0,79}")) {
            throw new IllegalArgumentException("Invalid mock metric mapping");
        }
    }

    @Override
    public Observation observe(ExecutionRequest request, PolicyStore.Snapshot configuration) {
        validateEndpoint(configuration.endpointRef());
        validateMapping(configuration.mapping());
        var value = samples.get(request.operation());
        if (value == null) throw new IllegalArgumentException("Unknown mock metric operation");
        var window = clock.instant().truncatedTo(ChronoUnit.HOURS).minus(1, ChronoUnit.HOURS);
        return new Observation(List.of(new Sample(value, window)));
    }
}
