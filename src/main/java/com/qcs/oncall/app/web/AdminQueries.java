package com.qcs.oncall.app.web;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.qcs.oncall.api.contract.policy.ExecutionRequest;
import com.qcs.oncall.api.contract.policy.PolicyGate;
import com.qcs.oncall.api.contract.policy.PolicyStore;
import com.qcs.oncall.api.contract.repository.ApplicationRepository.Application;
import com.qcs.oncall.api.contract.repository.ConnectorRepository;
import com.qcs.oncall.api.contract.repository.ConnectorRepository.Binding;
import com.qcs.oncall.core.feature.FeaturePolicy;
import com.qcs.oncall.core.feature.PolicyDispatcher;
import com.qcs.oncall.core.registry.ConnectorRegistry;
import java.io.IOException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
final class AdminQueries {
    record Feature(String key, boolean effectiveEnabled, long revision, String provenance, String reason) {}
    record AuditEntry(long id, String actor, String resourceType, String resourceKey, String action,
                      JsonNode before, JsonNode after, Instant occurredAt) {}

    private final ConnectorRepository repository;
    private final ConnectorRegistry connectors;
    private final PolicyGate inspection;
    private final PolicyDispatcher dispatcher;
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;

    AdminQueries(ConnectorRepository repository, ConnectorRegistry connectors, PolicyStore policy,
                 PolicyDispatcher dispatcher, JdbcTemplate jdbc, ObjectMapper json) {
        this.repository = repository;
        this.connectors = connectors;
        this.inspection = new FeaturePolicy(policy, request -> true);
        this.dispatcher = dispatcher;
        this.jdbc = jdbc;
        this.json = json;
    }

    Map<String, String> test(Application app, Binding binding, MockAdminAccess.Actor actor, String clientScope) {
        verifyScope(app, binding, actor);
        var type = repository.instanceById(binding.instanceId()).orElseThrow(AdminRequestException::missing).typeKey();
        var operation = connectors.descriptors().stream().filter(descriptor -> descriptor.key().equals(type))
                .flatMap(descriptor -> descriptor.operations().stream()).filter(key -> key.endsWith(".metadata"))
                .sorted().findFirst().orElseThrow(AdminRequestException::missing);
        var result = dispatcher.execute(request(app, binding, operation, actor, clientScope));
        return switch (result.status()) {
            case FORBIDDEN -> throw new AdminRequestException(403, "FORBIDDEN");
            case LIMIT_EXCEEDED -> throw new AdminRequestException(429, "LIMIT_EXCEEDED");
            case UNAVAILABLE, INVALID_CONFIG -> throw new AdminRequestException(503, "UNAVAILABLE");
            default -> Map.of("status", result.status().name(), "reason", result.reason());
        };
    }

    List<Feature> features(Application app, Binding binding, MockAdminAccess.Actor actor, String clientScope) {
        verifyScope(app, binding, actor);
        return binding.operations().stream().sorted()
                .map(key -> feature(request(app, binding, key, actor, clientScope))).toList();
    }

    Feature effective(ExecutionRequest request, long savedRevision) {
        var result = inspection.authorize(request);
        return new Feature(request.operation(), result.allowed(), savedRevision, result.provenance(), result.reason());
    }

    private Feature feature(ExecutionRequest request) {
        var decision = inspection.authorize(request);
        long revision = decision.snapshot() == null ? 0 : decision.snapshot().preferences().stream()
                .filter(p -> p.source().equals("APPLICATION")).mapToLong(PolicyStore.Preference::revision).findFirst().orElse(0);
        if (decision.status() == PolicyGate.Status.MISSING) throw AdminRequestException.missing();
        if (decision.status() == PolicyGate.Status.UNAVAILABLE || decision.status() == PolicyGate.Status.INVALID_CONFIG) {
            throw new AdminRequestException(503, "UNAVAILABLE");
        }
        return new Feature(request.operation(), decision.allowed(), revision, decision.provenance(), decision.reason());
    }

    static ExecutionRequest request(Application app, Binding binding, String operation,
                                    MockAdminAccess.Actor actor, String clientScope) {
        verifyScope(app, binding, actor);
        return new ExecutionRequest(app.serviceKey(), app.environmentKey(), binding.key(), operation, actor.id(), clientScope);
    }

    private static void verifyScope(Application app, Binding binding, MockAdminAccess.Actor actor) {
        actor.requireEnvironment(app.environmentKey());
        if (binding.applicationId() != app.id()) throw AdminRequestException.missing();
    }

    List<AuditEntry> audit(MockAdminAccess.Actor actor, long afterId, int limit) {
        actor.requireGlobal();
        if (afterId < 0 || limit < 1 || limit > 200) throw new IllegalArgumentException("Invalid page bounds");
        return jdbc.query("""
                SELECT id,actor_id,resource_type,resource_key,action,safe_before_json,safe_after_json,occurred_at
                FROM configuration_audit WHERE id>? ORDER BY id LIMIT ?
                """, (rs, i) -> new AuditEntry(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4),
                rs.getString(5), tree(rs.getString(6)), tree(rs.getString(7)),
                rs.getObject(8, LocalDateTime.class).toInstant(ZoneOffset.UTC)), afterId, limit);
    }

    private JsonNode tree(String value) {
        try {
            return value == null ? null : json.readTree(value);
        } catch (IOException invalid) {
            throw new IllegalStateException("Invalid audit record", invalid);
        }
    }
}
