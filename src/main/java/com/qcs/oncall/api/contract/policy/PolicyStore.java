package com.qcs.oncall.api.contract.policy;

import java.util.*;

public interface PolicyStore {
    enum Scope { GLOBAL, ENVIRONMENT, PROFILE, APPLICATION, CLIENT }
    record Preference(String source, boolean enabled, long revision) {}
    record Snapshot(boolean emergencyDisabled, boolean environmentEnabled, boolean applicationEnabled,
                    boolean instanceEnabled, boolean bindingEnabled, String mode,
                    String typeKey, int schemaVersion, String endpointRef, Map<String,String> mapping,
                    Set<String> declaredOperations, Set<String> bindingOperations,
                    List<Preference> preferences, Map<String,Long> revisions) {
        public Snapshot {
            mapping=Map.copyOf(mapping); declaredOperations=Set.copyOf(declaredOperations);
            bindingOperations=Set.copyOf(bindingOperations); preferences=List.copyOf(preferences);
            revisions=Map.copyOf(revisions);
        }
    }
    Optional<Snapshot> read(ExecutionRequest request);
    long setOverride(Scope scope,String scopeKey,String feature,boolean enabled,long expectedRevision,String actor);
    long setEmergencyDisabled(boolean disabled,long expectedRevision,String actor);
    final class Conflict extends RuntimeException { public Conflict() { super("Policy revision changed"); } }
    final class InvalidConfiguration extends RuntimeException { public InvalidConfiguration() { super("Invalid persisted policy configuration"); } }
}
