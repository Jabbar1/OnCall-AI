package com.qcs.oncall.app.web;

import com.fasterxml.jackson.databind.JsonNode;
import com.qcs.oncall.api.contract.policy.PolicyStore;
import com.qcs.oncall.api.contract.repository.ApplicationRepository;
import com.qcs.oncall.api.contract.repository.ConnectorRepository;
import com.qcs.oncall.api.contract.repository.EnvironmentRepository;
import com.qcs.oncall.core.registry.ApplicationRegistry;
import com.qcs.oncall.core.registry.ConnectorRegistry;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import static com.qcs.oncall.app.web.MockAdminAccess.ACTOR;

@RestController
@RequestMapping("/api/v1")
@ConditionalOnProperty(name = "oncall.mock-admin.enabled", havingValue = "true")
class MockAdminController {
    record EnvironmentInput(String key, Boolean enabled) {}
    record ProfileInput(String key, Map<String, Boolean> defaults) {}
    record ProfileUpdate(Map<String, Boolean> defaults, Long expectedRevision) {}
    record AppInput(String serviceKey, String environmentKey, String profileKey, String ownerTeam, Boolean enabled, String mode) {}
    record AppUpdate(String profileKey, String ownerTeam, Boolean enabled, Long expectedRevision) {}
    record InstanceInput(String instanceKey, String typeKey, String endpointRef, Boolean enabled, String secretRef, JsonNode config) {}
    record EnableUpdate(Boolean enabled, Long expectedRevision) {}
    record BindingInput(String bindingKey, Long instanceId, Boolean enabled, Map<String, String> mapping, Set<String> operations) {}
    record BindingUpdate(Boolean enabled, Map<String, String> mapping, Set<String> operations, Long expectedRevision) {}
    record FeatureUpdate(Boolean enabled, Long expectedRevision, JsonNode config) {}
    record EmergencyUpdate(Boolean disabled, Long expectedRevision) {}
    record ConnectionTest(String clientScope) {}
    record Revision(long revision) {}

    private final EnvironmentRepository environments;
    private final ApplicationRegistry applications;
    private final ApplicationRepository applicationRepository;
    private final ConnectorRegistry connectors;
    private final ConnectorRepository connectorRepository;
    private final PolicyStore policy;
    private final AdminQueries queries;

    MockAdminController(EnvironmentRepository environments, ApplicationRegistry applications,
            ApplicationRepository applicationRepository, ConnectorRegistry connectors, ConnectorRepository connectorRepository,
            PolicyStore policy, AdminQueries queries) {
        this.environments = environments;
        this.applications = applications;
        this.applicationRepository = applicationRepository;
        this.connectors = connectors;
        this.connectorRepository = connectorRepository;
        this.policy = policy;
        this.queries = queries;
    }

    @GetMapping("/environments")
    List<EnvironmentRepository.EnvironmentState> environments(@RequestAttribute(ACTOR) MockAdminAccess.Actor actor,
            @RequestParam(defaultValue = "0") long afterId, @RequestParam(defaultValue = "50") int limit) {
        page(afterId, limit);
        if (actor.environment().equals("*")) return environments.list(afterId, limit);
        return environments.find(actor.environment()).filter(env -> env.id() > afterId).stream().toList();
    }

    @PostMapping("/environments")
    @ResponseStatus(HttpStatus.CREATED)
    EnvironmentRepository.EnvironmentState createEnvironment(@RequestAttribute(ACTOR) MockAdminAccess.Actor actor,
            @RequestBody EnvironmentInput input) {
        actor.requireGlobal();
        return environments.create(input.key(), required(input.enabled()), actor.id());
    }

    @GetMapping("/profiles")
    List<ApplicationRepository.Profile> profiles(@RequestAttribute(ACTOR) MockAdminAccess.Actor actor,
            @RequestParam(defaultValue = "0") long afterId, @RequestParam(defaultValue = "50") int limit) {
        actor.requireGlobal();
        return applications.profiles(afterId, limit);
    }

    @PostMapping("/profiles")
    @ResponseStatus(HttpStatus.CREATED)
    ApplicationRepository.Profile createProfile(@RequestAttribute(ACTOR) MockAdminAccess.Actor actor,
            @RequestBody ProfileInput input) {
        actor.requireGlobal();
        return applications.createProfile(input.key(), input.defaults() == null ? Map.of() : input.defaults(), actor.id());
    }

    @PatchMapping("/environments/{key}")
    EnvironmentRepository.EnvironmentState updateEnvironment(@RequestAttribute(ACTOR) MockAdminAccess.Actor actor,
            @PathVariable String key, @RequestBody EnableUpdate input) {
        actor.requireGlobal();
        return environments.setEnabled(key, required(input.enabled()), required(input.expectedRevision()), actor.id());
    }

    @PatchMapping("/profiles/{key}")
    ApplicationRepository.Profile updateProfile(@RequestAttribute(ACTOR) MockAdminAccess.Actor actor,
            @PathVariable String key, @RequestBody ProfileUpdate input) {
        actor.requireGlobal();
        return applications.updateProfile(key, required(input.defaults()), required(input.expectedRevision()), actor.id());
    }

    @GetMapping("/applications")
    List<ApplicationRepository.Application> applications(@RequestAttribute(ACTOR) MockAdminAccess.Actor actor,
            @RequestParam String environmentKey, @RequestParam(defaultValue = "0") long afterId,
            @RequestParam(defaultValue = "50") int limit) {
        actor.requireEnvironment(environmentKey);
        return applications.applications(environmentKey, afterId, limit);
    }

    @PostMapping("/applications")
    @ResponseStatus(HttpStatus.CREATED)
    ApplicationRepository.Application createApplication(@RequestAttribute(ACTOR) MockAdminAccess.Actor actor,
            @RequestBody AppInput input) {
        actor.requireEnvironment(input.environmentKey());
        if (input.mode() != null && !input.mode().equals("MOCK")) throw new IllegalArgumentException("Invalid mode");
        return applications.register(input.serviceKey(), input.environmentKey(), input.profileKey(),
                input.ownerTeam(), required(input.enabled()), actor.id());
    }

    @GetMapping("/applications/{id}")
    ApplicationRepository.Application application(@RequestAttribute(ACTOR) MockAdminAccess.Actor actor, @PathVariable long id) {
        var app = applicationRepository.findById(id).orElseThrow(AdminRequestException::missing);
        actor.requireEnvironment(app.environmentKey());
        return app;
    }

    @PatchMapping("/applications/{id}")
    ApplicationRepository.Application updateApplication(@RequestAttribute(ACTOR) MockAdminAccess.Actor actor,
            @PathVariable long id, @RequestBody AppUpdate input) {
        var app = application(actor, id);
        return applications.update(app.serviceKey(), app.environmentKey(), input.profileKey(), input.ownerTeam(),
                required(input.enabled()), required(input.expectedRevision()), actor.id());
    }

    @GetMapping("/connector-types")
    List<com.qcs.oncall.api.contract.connector.ConnectorType.Descriptor> connectorTypes() {
        return connectors.descriptors();
    }

    @GetMapping("/connector-instances")
    List<ConnectorRepository.Instance> instances(@RequestAttribute(ACTOR) MockAdminAccess.Actor actor,
            @RequestParam(defaultValue = "0") long afterId, @RequestParam(defaultValue = "50") int limit) {
        actor.requireGlobal();
        return connectorRepository.instances(afterId, limit);
    }

    @PostMapping("/connector-instances")
    @ResponseStatus(HttpStatus.CREATED)
    ConnectorRepository.Instance createInstance(@RequestAttribute(ACTOR) MockAdminAccess.Actor actor,
            @RequestBody InstanceInput input) {
        actor.requireGlobal();
        if (input.secretRef() != null) throw new IllegalArgumentException("Secrets are unsupported");
        emptyConfig(input.config());
        return connectors.createInstance(required(input.typeKey()), input.instanceKey(), input.endpointRef(), required(input.enabled()), actor.id());
    }

    @PatchMapping("/connector-instances/{id}")
    ConnectorRepository.Instance updateInstance(@RequestAttribute(ACTOR) MockAdminAccess.Actor actor,
            @PathVariable long id, @RequestBody EnableUpdate input) {
        actor.requireGlobal();
        var instance = connectorRepository.instanceById(id).orElseThrow(AdminRequestException::missing);
        return connectors.setInstanceEnabled(instance.key(), required(input.enabled()), required(input.expectedRevision()), actor.id());
    }

    @GetMapping("/applications/{id}/bindings")
    List<ConnectorRepository.Binding> bindings(@RequestAttribute(ACTOR) MockAdminAccess.Actor actor,
            @PathVariable long id, @RequestParam(defaultValue = "0") long afterId, @RequestParam(defaultValue = "50") int limit) {
        return connectorRepository.bindings(application(actor, id).id(), afterId, limit);
    }

    @PostMapping("/applications/{id}/bindings")
    @ResponseStatus(HttpStatus.CREATED)
    ConnectorRepository.Binding createBinding(@RequestAttribute(ACTOR) MockAdminAccess.Actor actor,
            @PathVariable long id, @RequestBody BindingInput input) {
        var app = application(actor, id);
        var instance = connectorRepository.instanceById(required(input.instanceId())).orElseThrow(AdminRequestException::missing);
        return connectors.bind(app.serviceKey(), app.environmentKey(), instance.key(), input.bindingKey(),
                required(input.enabled()), mapping(input.mapping()), operations(input.operations()), actor.id());
    }

    @PatchMapping("/applications/{id}/bindings/{bindingId}")
    ConnectorRepository.Binding updateBinding(@RequestAttribute(ACTOR) MockAdminAccess.Actor actor,
            @PathVariable long id, @PathVariable long bindingId, @RequestBody BindingUpdate input) {
        var app = application(actor, id);
        var binding = binding(id, bindingId);
        return connectors.updateBinding(app.serviceKey(), app.environmentKey(), binding.key(), required(input.enabled()),
                mapping(input.mapping()), operations(input.operations()), required(input.expectedRevision()), actor.id());
    }

    @PostMapping("/applications/{id}/bindings/{bindingId}/test")
    Map<String, String> testBinding(@RequestAttribute(ACTOR) MockAdminAccess.Actor actor,
            @PathVariable long id, @PathVariable long bindingId, @RequestBody ConnectionTest input) {
        var app = application(actor, id);
        var binding = binding(id, bindingId);
        return queries.test(app, binding, actor, input.clientScope());
    }

    @GetMapping("/applications/{id}/features")
    List<AdminQueries.Feature> features(@RequestAttribute(ACTOR) MockAdminAccess.Actor actor, @PathVariable long id,
            @RequestParam long bindingId, @RequestParam String clientScope) {
        var app = application(actor, id);
        var binding = binding(id, bindingId);
        return queries.features(app, binding, actor, clientScope);
    }

    @PutMapping("/applications/{id}/features/{key}")
    AdminQueries.Feature updateFeature(@RequestAttribute(ACTOR) MockAdminAccess.Actor actor, @PathVariable long id,
            @PathVariable String key, @RequestParam long bindingId, @RequestParam String clientScope,
            @RequestBody FeatureUpdate input) {
        var app = application(actor, id);
        var binding = binding(id, bindingId);
        var request = AdminQueries.request(app, binding, key, actor, clientScope);
        if (!binding.operations().contains(key)) throw new IllegalArgumentException("Operation is not bound");
        var revision = updatePreference(PolicyStore.Scope.APPLICATION, Long.toString(id), key, input, actor);
        return queries.effective(request, revision.revision());
    }

    @PutMapping("/settings/emergency-disable")
    Revision emergency(@RequestAttribute(ACTOR) MockAdminAccess.Actor actor, @RequestBody EmergencyUpdate input) {
        actor.requireGlobal();
        return new Revision(policy.setEmergencyDisabled(required(input.disabled()), required(input.expectedRevision()), actor.id()));
    }

    @PutMapping("/environments/{environment}/features/{key}")
    Revision updateEnvironmentFeature(@RequestAttribute(ACTOR) MockAdminAccess.Actor actor,
            @PathVariable String environment, @PathVariable String key, @RequestBody FeatureUpdate input) {
        actor.requireEnvironment(environment);
        if (environments.find(environment).isEmpty()) throw AdminRequestException.missing();
        return updatePreference(PolicyStore.Scope.ENVIRONMENT, environment, key, input, actor);
    }

    @PutMapping("/profiles/{profile}/features/{key}")
    Revision updateProfileFeature(@RequestAttribute(ACTOR) MockAdminAccess.Actor actor,
            @PathVariable String profile, @PathVariable String key, @RequestBody FeatureUpdate input) {
        actor.requireGlobal();
        if (applications.profile(profile).isEmpty()) throw AdminRequestException.missing();
        return updatePreference(PolicyStore.Scope.PROFILE, profile, key, input, actor);
    }

    private Revision updatePreference(PolicyStore.Scope scope, String scopeKey, String key,
            FeatureUpdate input, MockAdminAccess.Actor actor) {
        emptyConfig(input.config());
        return new Revision(policy.setOverride(scope, scopeKey, key,
                required(input.enabled()), required(input.expectedRevision()), actor.id()));
    }

    @GetMapping("/audit")
    List<AdminQueries.AuditEntry> audit(@RequestAttribute(ACTOR) MockAdminAccess.Actor actor,
            @RequestParam(defaultValue = "0") long afterId, @RequestParam(defaultValue = "50") int limit) {
        return queries.audit(actor, afterId, limit);
    }

    private ConnectorRepository.Binding binding(long appId, long bindingId) {
        return connectorRepository.bindingById(appId, bindingId).orElseThrow(AdminRequestException::missing);
    }

    private static void emptyConfig(JsonNode config) {
        if (config != null && (!config.isObject() || !config.isEmpty())) throw new IllegalArgumentException("Unsupported config");
    }

    private static void page(long afterId, int limit) {
        if (afterId < 0 || limit < 1 || limit > 200) throw new IllegalArgumentException("Invalid page bounds");
    }

    private static Map<String, String> mapping(Map<String, String> mapping) {
        if (mapping == null || mapping.size() > 20 || mapping.values().stream().anyMatch(java.util.Objects::isNull)) {
            throw new IllegalArgumentException("Invalid binding mapping");
        }
        return mapping;
    }

    private static Set<String> operations(Set<String> operations) {
        if (operations == null || operations.size() > 200 || operations.stream().anyMatch(java.util.Objects::isNull)) {
            throw new IllegalArgumentException("Invalid binding operations");
        }
        return operations;
    }

    private static <T> T required(T value) {
        if (value == null) throw new IllegalArgumentException("Required input missing");
        return value;
    }
}
