package com.qcs.oncall.app.web;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.qcs.oncall.app.investigation.InvestigationAssistance;
import com.qcs.oncall.core.investigation.InvestigationSupervisor;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.qcs.oncall.api.contract.policy.ExecutionRequest;
import com.qcs.oncall.api.contract.policy.OperationAuthorization;
import com.qcs.oncall.api.contract.repository.ApplicationRepository;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1")
@ConditionalOnProperty(name = "oncall.mock-admin.enabled", havingValue = "true")
final class MockInvestigationController {
    record Incident(long id, String fingerprint, Instant windowStart, long occurrences) {}
    record Investigation(long eventId, String status, String searchStatus, JsonNode evidence, Instant completedAt) {}

    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final ApplicationRepository applications;
    private final OperationAuthorization authorization;
    private final InvestigationAssistance assistance;

    MockInvestigationController(JdbcTemplate jdbc, ObjectMapper json, ApplicationRepository applications,
                                OperationAuthorization authorization, InvestigationAssistance assistance) {
        this.jdbc = jdbc;
        this.json = json;
        this.applications = applications;
        this.authorization = authorization;
        this.assistance = assistance;
    }

    @GetMapping("/incidents")
    List<Incident> incidents(@RequestAttribute(MockAdminAccess.ACTOR) MockAdminAccess.Actor actor,
            @RequestParam long applicationId, @RequestParam String clientScope,
            @RequestParam(defaultValue = "0") long afterId, @RequestParam(defaultValue = "50") int limit) {
        requireRead(actor, applicationId, clientScope);
        if (afterId < 0 || limit < 1 || limit > 200) throw new IllegalArgumentException("Invalid page bounds");
        return jdbc.query("""
                SELECT id,fingerprint,window_start,occurrences FROM dlq_incident_groups
                WHERE application_id=? AND client_scope=? AND id>? ORDER BY id LIMIT ?
                """, (rs, row) -> new Incident(rs.getLong(1), rs.getString(2),
                rs.getObject(3, LocalDateTime.class).toInstant(ZoneOffset.UTC), rs.getLong(4)),
                applicationId, clientScope, afterId, limit);
    }

    @GetMapping("/investigations/{id}")
    Investigation investigation(@RequestAttribute(MockAdminAccess.ACTOR) MockAdminAccess.Actor actor,
            @PathVariable long id, @RequestParam long applicationId, @RequestParam String clientScope) {
        requireRead(actor, applicationId, clientScope);
        return jdbc.query("""
                SELECT i.event_id,i.status,i.search_status,i.evidence_json,i.completed_at
                FROM dlq_investigations i JOIN operational_events e ON e.id=i.event_id
                WHERE i.event_id=? AND e.app_id=? AND i.client_scope=?
                """, (rs, row) -> new Investigation(rs.getLong(1), rs.getString(2), rs.getString(3),
                evidence(rs.getString(4)), rs.getObject(5, LocalDateTime.class).toInstant(ZoneOffset.UTC)),
                id, applicationId, clientScope).stream().findFirst().orElseThrow(AdminRequestException::missing);
    }

    @PostMapping("/investigations/{id}/assist")
    InvestigationSupervisor.Outcome assist(@RequestAttribute(MockAdminAccess.ACTOR) MockAdminAccess.Actor actor,
            @PathVariable long id, @RequestParam long applicationId, @RequestParam String clientScope,
            @RequestParam String aiBinding, @RequestParam(required = false) String logBinding) {
        var app = requireRead(actor, applicationId, clientScope);
        try {
            return assistance.assist(app, clientScope, id, actor.id(), aiBinding, logBinding)
                    .orElseThrow(AdminRequestException::missing);
        } catch (InvestigationSupervisor.Denied denied) {
            throw new AdminRequestException(403, "FORBIDDEN");
        }
    }

    private ApplicationRepository.Application requireRead(MockAdminAccess.Actor actor, long applicationId, String clientScope) {
        var app = applications.findById(applicationId).orElseThrow(AdminRequestException::missing);
        actor.requireEnvironment(app.environmentKey());
        var grant = new ExecutionRequest(app.serviceKey(), app.environmentKey(), "investigations",
                "investigations.read", actor.id(), clientScope);
        if (!authorization.allows(grant)) throw new AdminRequestException(403, "FORBIDDEN");
        return app;
    }

    private JsonNode evidence(String value) {
        try {
            return json.readTree(value);
        } catch (JsonProcessingException invalid) {
            throw new IllegalStateException("Invalid stored investigation evidence", invalid);
        }
    }
}
