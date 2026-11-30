package com.qcs.oncall.core.registry;

import com.qcs.oncall.api.contract.repository.ApplicationRepository;
import com.qcs.oncall.api.contract.repository.ApplicationRepository.Ownership;
import java.util.Optional;
import java.util.Map;
import java.util.List;

/** Business validation only; authentication and caller scope belong at the ingress boundary. */
public final class ApplicationRegistry {
    private final ApplicationRepository repository;
    public ApplicationRegistry(ApplicationRepository repository) { this.repository = repository; }

    public ApplicationRepository.Profile createProfile(String key, String actor) {
        key(key,64); actor(actor);
        return repository.createProfile(key,actor);
    }
    public ApplicationRepository.Profile createProfile(String key, Map<String, Boolean> defaults, String actor) {
        key(key,64); actor(actor);
        return repository.createProfile(key, defaults(defaults), actor);
    }
    public ApplicationRepository.Profile updateProfile(String key, Map<String, Boolean> defaults, long revision, String actor) {
        key(key,64); actor(actor);
        if (revision < 0) throw new IllegalArgumentException("Revision must be nonnegative");
        return repository.updateProfile(key, defaults(defaults), revision, actor);
    }
    public List<ApplicationRepository.Profile> profiles(long afterId, int limit) {
        page(afterId,limit); return repository.profiles(afterId,limit);
    }
    public List<ApplicationRepository.Application> applications(String environment, long afterId, int limit) {
        key(environment,64); page(afterId,limit);
        return repository.applications(environment,afterId,limit);
    }
    private static Map<String, Boolean> defaults(Map<String, Boolean> values) {
        if (values == null || values.size() > 200) throw new IllegalArgumentException("Invalid profile defaults");
        for (var entry : values.entrySet()) {
            if (entry.getKey() == null || entry.getKey().length() > 128
                    || !entry.getKey().matches("[a-z][a-z0-9_-]*(\\.[a-z][a-z0-9_-]*)+") || entry.getValue() == null)
                throw new IllegalArgumentException("Invalid feature default");
        }
        return Map.copyOf(values);
    }
    private static void page(long afterId, int limit) {
        if (afterId < 0 || limit < 1 || limit > 200) throw new IllegalArgumentException("Invalid page bounds");
    }
    public Optional<ApplicationRepository.Profile> profile(String key) {
        key(key,64); return repository.findProfile(key);
    }
    public ApplicationRepository.Application register(String service, String environment, String profile,
                                                       String owner, boolean enabled, String actor) {
        return register(service,environment,profile,owner,enabled,actor,null);
    }
    public ApplicationRepository.Application register(String service, String environment, String profile,
            String owner, boolean enabled, String actor, Ownership contacts) {
        validate(service,environment,profile,owner,actor);
        validateOwnership(contacts);
        return repository.create(service,environment,profile,owner,enabled,actor,contacts);
    }
    public Optional<ApplicationRepository.Application> find(String service, String environment) {
        key(service,128); key(environment,64); return repository.find(service,environment);
    }
    public ApplicationRepository.Application update(String service, String environment, String profile,
            String owner, boolean enabled, long revision, String actor) {
        return update(service,environment,profile,owner,enabled,revision,actor,null);
    }
    public ApplicationRepository.Application update(String service, String environment, String profile,
            String owner, boolean enabled, long revision, String actor, Ownership contacts) {
        validate(service,environment,profile,owner,actor);
        validateOwnership(contacts);
        if (revision < 0) throw new IllegalArgumentException("Revision must be nonnegative");
        return repository.update(service,environment,profile,owner,enabled,revision,actor,contacts);
    }
    private static void validateOwnership(Ownership contacts) {
        if (contacts == null) return;
        String contact = contacts.primaryContact();
        String email = contacts.teamEmail();
        if (contact != null && (!contact.matches("[A-Za-z0-9][A-Za-z0-9 ._@-]{0,127}") || !contact.equals(contact.strip()))
                || email != null && (email.length() > 254 || !email.matches(
                        "[A-Za-z0-9_+%-]+(?:[.][A-Za-z0-9_+%-]+)*@[A-Za-z0-9](?:[A-Za-z0-9-]*[A-Za-z0-9])?(?:[.][A-Za-z0-9](?:[A-Za-z0-9-]*[A-Za-z0-9])?)+"))) {
            throw new IllegalArgumentException("Invalid ownership contact");
        }
    }
    private static void validate(String service, String environment, String profile, String owner, String actor) {
        key(service,128); key(environment,64);
        if (profile != null) key(profile,64);
        if (owner == null || !owner.matches("[A-Za-z0-9][A-Za-z0-9 ._-]{0,127}") || !owner.equals(owner.strip()))
            throw new IllegalArgumentException("Invalid owner team");
        actor(actor);
    }
    private static void key(String value, int max) {
        if (value == null || value.length() > max || !value.matches("[a-z][a-z0-9_-]*"))
            throw new IllegalArgumentException("Invalid registry key");
    }
    private static void actor(String actor) {
        if (actor == null || !actor.matches("[A-Za-z0-9@._:-]{1,128}"))
            throw new IllegalArgumentException("Invalid authenticated actor identifier");
    }
}
