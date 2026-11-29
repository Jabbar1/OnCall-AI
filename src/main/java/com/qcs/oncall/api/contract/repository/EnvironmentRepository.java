package com.qcs.oncall.api.contract.repository;

import java.util.Optional;

/** Internal persistence port. Callers must authorize before mutation; no HTTP surface yet. */
public interface EnvironmentRepository {
    record EnvironmentState(long id, String key, boolean enabled, long revision) {}
    EnvironmentState create(String key, boolean enabled, String authenticatedActor);
    Optional<EnvironmentState> find(String key);
    java.util.List<EnvironmentState> list(long afterId, int limit);
    EnvironmentState setEnabled(String key, boolean enabled, long expectedRevision, String authenticatedActor);

    final class RevisionConflict extends RuntimeException {
        public RevisionConflict() { super("Resource missing or revision changed"); }
    }
}
