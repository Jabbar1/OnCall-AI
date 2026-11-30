package com.qcs.oncall.app.web;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.qcs.oncall.app.monitoring.LogHealth;
import com.qcs.oncall.api.contract.policy.ExecutionRequest;
import com.qcs.oncall.api.contract.policy.PolicyGate;
import com.qcs.oncall.api.contract.repository.ApplicationRepository;
import com.qcs.oncall.api.contract.repository.ConnectorRepository;
import com.qcs.oncall.app.monitoring.LogCheckpoints;
import com.qcs.oncall.core.feature.PolicyDispatcher;
import com.qcs.oncall.core.monitoring.LogSchedule;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;
import static com.qcs.oncall.api.contract.metric.MetricCatalogue.Metric.*;

@RestController
@RequestMapping("/api/v1/applications")
@ConditionalOnProperty(name = "oncall.mock-admin.enabled", havingValue = "true")
final class MockHealthController {
    record Health(String status, Instant windowStart, JsonNode decisions) {}
    record QueueMetric(String operation, String unit, String status, Double value, Instant observedAt) {}
    record LogSettingsInput(Integer windowMinutes, Integer lateDelaySeconds, Integer retryDelaySeconds,
                            Integer maxRetries, Integer catchUpWindows, Long expectedRevision) {
        LogSchedule settings() {
            if (windowMinutes == null || lateDelaySeconds == null || retryDelaySeconds == null || maxRetries == null
                    || catchUpWindows == null || expectedRevision == null || expectedRevision < 0) {
                throw new IllegalArgumentException("Log settings and expected revision are required");
            }
            return new LogSchedule(windowMinutes,lateDelaySeconds,retryDelaySeconds,maxRetries,catchUpWindows);
        }
    }

    private final ApplicationRepository applications;
    private final ConnectorRepository connectors;
    private final PolicyGate gate;
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final PolicyDispatcher dispatcher;
    private final LogCheckpoints checkpoints;
    private final LogHealth logHealth;

    MockHealthController(ApplicationRepository applications, ConnectorRepository connectors,
                         PolicyGate gate, JdbcTemplate jdbc, ObjectMapper json, PolicyDispatcher dispatcher,
                         LogCheckpoints checkpoints, LogHealth logHealth) {
        this.applications = applications;
        this.connectors = connectors;
        this.gate = gate;
        this.jdbc = jdbc;
        this.json = json;
        this.dispatcher = dispatcher;
        this.checkpoints = checkpoints;
        this.logHealth = logHealth;
    }

    @GetMapping("/{id}/bindings/{bindingId}/queue-metrics")
    java.util.List<QueueMetric> queueMetrics(@RequestAttribute(MockAdminAccess.ACTOR) MockAdminAccess.Actor actor,
            @PathVariable long id, @PathVariable long bindingId, @RequestParam String clientScope) {
        var app = applications.findById(id).orElseThrow(AdminRequestException::missing);
        actor.requireEnvironment(app.environmentKey());
        var binding = connectors.bindingById(id, bindingId).orElseThrow(AdminRequestException::missing);
        var instance = connectors.instanceById(binding.instanceId()).orElseThrow(AdminRequestException::missing);
        if (!"mock-sqs".equals(instance.typeKey())) throw AdminRequestException.missing();
        return java.util.List.of(SQS_VISIBLE_MESSAGES, SQS_OLDEST_MESSAGE_AGE).stream()
                .filter(metric -> binding.operations().contains(metric.operation()))
                .map(metric -> {
                    var result = dispatcher.execute(new ExecutionRequest(app.serviceKey(),app.environmentKey(),binding.key(),
                            metric.operation(),actor.id(),clientScope));
                    if (result.status() == PolicyDispatcher.Status.FORBIDDEN) throw new AdminRequestException(403,"FORBIDDEN");
                    var sample = result.observation() == null || result.observation().samples().isEmpty()
                            ? null : result.observation().samples().getFirst();
                    return new QueueMetric(metric.operation(),metric.unit().name(),result.status().name(),
                            sample == null ? null : sample.value(),sample == null ? null : sample.observedAt());
                }).toList();
    }

    @GetMapping("/{id}/health")
    Health health(@RequestAttribute(MockAdminAccess.ACTOR) MockAdminAccess.Actor actor,
                  @PathVariable long id, @RequestParam long bindingId, @RequestParam String clientScope) {
        var app = applications.findById(id).orElseThrow(AdminRequestException::missing);
        actor.requireEnvironment(app.environmentKey());
        var binding = connectors.bindingById(id, bindingId).orElseThrow(AdminRequestException::missing);
        var request = new ExecutionRequest(app.serviceKey(), app.environmentKey(), binding.key(),
                HTTP_REQUESTS.operation(), actor.id(), clientScope);
        var current = gate.authorize(request);
        if (current.status() == PolicyGate.Status.FORBIDDEN) throw new AdminRequestException(403, "FORBIDDEN");
        if (!current.allowed()) return new Health(current.status().name(), null, null);
        if (!"mock-prometheus".equals(current.snapshot().typeKey())) return new Health("MISSING", null, null);
        for (var metric : java.util.List.of(HTTP_CLIENT_ERRORS, HTTP_SERVER_ERRORS)) {
            var permission = gate.authorize(new ExecutionRequest(app.serviceKey(), app.environmentKey(),
                    binding.key(), metric.operation(), actor.id(), clientScope));
            if (permission.status() == PolicyGate.Status.FORBIDDEN) throw new AdminRequestException(403, "FORBIDDEN");
            if (!permission.allowed()) return new Health("UNKNOWN", null, null);
        }
        return jdbc.query("""
                SELECT window_start, decisions_json FROM proactive_http_windows WHERE application_id=? AND binding_id=?
                AND client_scope=? AND window_start>=UTC_TIMESTAMP(6) - INTERVAL 2 HOUR ORDER BY window_start DESC LIMIT 1
                """, (rs,row) -> stored(rs.getObject(1, LocalDateTime.class),rs.getString(2)),id,bindingId,clientScope)
                .stream().findFirst().orElseGet(() -> new Health("UNKNOWN",null,null));
    }

    @GetMapping("/{id}/log-health")
    LogHealth.Health logHealth(@RequestAttribute(MockAdminAccess.ACTOR) MockAdminAccess.Actor actor,
                     @PathVariable long id, @RequestParam long bindingId, @RequestParam String clientScope) {
        var app = applications.findById(id).orElseThrow(AdminRequestException::missing);
        actor.requireEnvironment(app.environmentKey());
        var binding = connectors.bindingById(id, bindingId).orElseThrow(AdminRequestException::missing);
        var result = logHealth.read(id,bindingId,app.serviceKey(),app.environmentKey(),binding.key(),actor.id(),clientScope);
        if ("FORBIDDEN".equals(result.status())) throw new AdminRequestException(403, "FORBIDDEN");
        return result;
    }

    @GetMapping("/{id}/bindings/{bindingId}/log-settings")
    LogCheckpoints.State logSettings(@RequestAttribute(MockAdminAccess.ACTOR) MockAdminAccess.Actor actor,
            @PathVariable long id, @PathVariable long bindingId, @RequestParam String clientScope) {
        return checkpoints.read(checkpointScope(actor,id,bindingId,clientScope));
    }

    @PutMapping("/{id}/bindings/{bindingId}/log-settings")
    LogCheckpoints.State configureLogs(@RequestAttribute(MockAdminAccess.ACTOR) MockAdminAccess.Actor actor,
            @PathVariable long id, @PathVariable long bindingId, @RequestParam String clientScope,
            @RequestBody LogSettingsInput input) {
        var scope = checkpointScope(actor,id,bindingId,clientScope);
        return checkpoints.configure(scope,input.settings(),input.expectedRevision(),actor.id());
    }

    private LogCheckpoints.Scope checkpointScope(MockAdminAccess.Actor actor, long id, long bindingId, String clientScope) {
        var app = applications.findById(id).orElseThrow(AdminRequestException::missing);
        actor.requireEnvironment(app.environmentKey());
        var binding = connectors.bindingById(id,bindingId).orElseThrow(AdminRequestException::missing);
        var instance = connectors.instanceById(binding.instanceId()).orElseThrow(AdminRequestException::missing);
        if (!"mock-splunk-monitor".equals(instance.typeKey())) throw AdminRequestException.missing();
        return new LogCheckpoints.Scope(id,bindingId,clientScope);
    }


    private Health stored(LocalDateTime window, String payload) {
        try {
            var decisions = json.readTree(payload);
            String client = decisions.path("http4xx").path("status").asText();
            String server = decisions.path("http5xx").path("status").asText();
            String status = "ELEVATED".equals(server) || "ELEVATED".equals(client) ? "ELEVATED"
                    : "NORMAL".equals(server) && "NORMAL".equals(client) ? "NORMAL" : "UNKNOWN";
            return new Health(status,window.toInstant(ZoneOffset.UTC),decisions);
        } catch (JsonProcessingException invalid) {
            throw new IllegalStateException("Invalid stored monitoring decision", invalid);
        }
    }
}
