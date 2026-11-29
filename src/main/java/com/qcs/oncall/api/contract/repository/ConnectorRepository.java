package com.qcs.oncall.api.contract.repository;

import com.qcs.oncall.api.contract.connector.ConnectorType.Descriptor;
import java.util.Map;
import java.util.Set;
import java.util.Optional;

/** Internal persistence port; authenticated caller scope is enforced by the future ingress adapter. */
public interface ConnectorRepository {
    record Instance(long id, String key, String typeKey, String endpointRef, boolean enabled, long revision) {}
    record Binding(long id, long applicationId, String key, long instanceId, boolean enabled,
                   Map<String, String> mapping, Set<String> operations, long revision) {
        public Binding { mapping=Map.copyOf(mapping); operations=Set.copyOf(operations); }
    }
    java.util.List<Descriptor> descriptors();
    Instance createInstance(Descriptor descriptor, String key, String endpoint, boolean enabled, String actor);
    Optional<Instance> instance(String key);
    Optional<Instance> instanceById(long id);
    Instance setInstanceEnabled(String key, boolean enabled, long revision, String actor);
    Binding createBinding(long applicationId, long instanceId, String key, boolean enabled,
                          Map<String, String> mapping, Set<String> operations, String actor);
    Optional<Binding> binding(long applicationId, String key);
    Binding updateBinding(long applicationId, String key, boolean enabled, Map<String, String> mapping,
                          Set<String> operations, long revision, String actor);
    final class Missing extends RuntimeException { public Missing() { super("Connector resource not found"); } }
    final class Conflict extends RuntimeException { public Conflict() { super("Connector revision changed"); } }
    final class Duplicate extends RuntimeException { public Duplicate() { super("Connector already registered"); } }
}
