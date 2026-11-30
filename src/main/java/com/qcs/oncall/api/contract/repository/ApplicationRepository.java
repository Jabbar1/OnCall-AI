package com.qcs.oncall.api.contract.repository;

import java.util.Optional;
import java.util.Map;
import java.util.List;

/** Internal port. The calling boundary must supply an authenticated, authorized actor. */
public interface ApplicationRepository {
    record Profile(long id, String key, Map<String, Boolean> defaults, long revision) {
        public Profile { defaults = Map.copyOf(defaults); }
    }
    record Application(long id, String serviceKey, String environmentKey, String profileKey,
                       String ownerTeam, boolean enabled, String mode, long revision) {}
    Profile createProfile(String key, String actor);
    Profile createProfile(String key, Map<String, Boolean> defaults, String actor);
    Optional<Profile> findProfile(String key);
    Profile updateProfile(String key, Map<String, Boolean> defaults, long expectedRevision, String actor);
    List<Profile> profiles(long afterId, int limit);
    List<Application> applications(String environment, long afterId, int limit);
    Application create(String service, String environment, String profile, String owner, boolean enabled, String actor);
    Optional<Application> findById(long id);
    Optional<Application> find(String service, String environment);
    Application update(String service, String environment, String profile, String owner,
                       boolean enabled, long expectedRevision, String actor);

    final class MissingReference extends RuntimeException {
        public MissingReference() { super("Application, environment or profile not found"); }
    }
    final class AlreadyRegistered extends RuntimeException {
        public AlreadyRegistered() { super("Application or profile already registered"); }
    }
    final class RevisionConflict extends RuntimeException {
        public RevisionConflict() { super("Configuration revision changed"); }
    }
}
