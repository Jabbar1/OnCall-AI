package com.qcs.oncall.app.monitoring;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.qcs.oncall.api.contract.log.LogSearchProvider.Template;
import com.qcs.oncall.api.contract.policy.ExecutionRequest;
import com.qcs.oncall.api.contract.policy.PolicyGate;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
public final class LogHealth {
    public record Health(String status, Instant windowStart, JsonNode decisions) {}

    private final PolicyGate gate;
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final LogCheckpoints checkpoints;

    LogHealth(PolicyGate gate, JdbcTemplate jdbc, ObjectMapper json, LogCheckpoints checkpoints) {
        this.gate = gate;
        this.jdbc = jdbc;
        this.json = json;
        this.checkpoints = checkpoints;
    }

    public Health read(long id, long bindingId, String service, String environment,
                       String binding, String actor, String clientScope) {
        var request = new ExecutionRequest(service, environment, binding,
                Template.PERIODIC_ERRORS.operation(), actor, clientScope);
        var current = gate.authorize(request);
        if (!current.allowed()) return new Health(current.status().name(), null, null);
        if (!"mock-splunk-monitor".equals(current.snapshot().typeKey())) return new Health("MISSING", null, null);
        var settings = checkpoints.read(new LogCheckpoints.Scope(id,bindingId,clientScope)).settings();
        return jdbc.query("""
                SELECT window_start,decision_json FROM proactive_log_windows WHERE application_id=? AND binding_id=?
                AND client_scope=? AND window_seconds=? AND window_start>=TIMESTAMPADD(SECOND,?,UTC_TIMESTAMP(6))
                ORDER BY window_start DESC LIMIT 1
                """, (rs,row) -> storedLog(rs.getObject(1, LocalDateTime.class),rs.getString(2)),id,bindingId,clientScope,
                settings.windowSeconds(),-(2 * settings.windowSeconds() + settings.lateDelaySeconds()))
                .stream().findFirst().orElseGet(() -> new Health("UNKNOWN",null,null));
    }

    private Health storedLog(LocalDateTime window, String payload) {
        try {
            var decision = json.readTree(payload);
            return new Health(decision.path("status").asText("UNKNOWN"),window.toInstant(ZoneOffset.UTC),decision);
        } catch (JsonProcessingException invalid) {
            throw new IllegalStateException("Invalid stored log monitoring decision", invalid);
        }
    }

}
