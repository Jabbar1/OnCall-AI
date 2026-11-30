package com.qcs.oncall.app.operations;

import com.qcs.oncall.core.operations.IncidentLifecycle;
import com.qcs.oncall.core.operations.IncidentLifecycle.*;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionOperations;

@Component
public final class JdbcIncidentOperations {
    public static final class Missing extends RuntimeException {
        public Missing() { super("Incident is outside the requested scope"); }
    }

    public record Details(Incident incident, Sla sla) {}
    public record Summary(long id, Instant window, long occurrences, State state) {}
    public record Evidence(long eventId, Instant occurredAt, String component, String errorCode, Long count) {}

    record Group(String fingerprint, Instant window, Incident incident) {}

    private final JdbcTemplate jdbc;
    private final TransactionOperations transactions;
    private final IncidentLifecycle lifecycle = new IncidentLifecycle();
    private final Clock clock = Clock.systemUTC();
    private final int slaMinutes;

    JdbcIncidentOperations(JdbcTemplate jdbc, TransactionOperations transactions,
                           @Value("${oncall.mock-operations.sla-minutes:30}") int slaMinutes) {
        if (slaMinutes < 1 || slaMinutes > 10_080) throw new IllegalArgumentException("Invalid mock SLA minutes");
        this.jdbc = jdbc;
        this.transactions = transactions;
        this.slaMinutes = slaMinutes;
    }

    public List<Summary> inbox(long application, String client, Long before, int limit) {
        return jdbc.query("""
                SELECT g.id,g.window_start,g.occurrences,COALESCE(o.lifecycle,'OPEN')
                FROM dlq_incident_groups g LEFT JOIN incident_operations o ON o.incident_id=g.id
                WHERE g.application_id=? AND g.client_scope=? AND g.id<? ORDER BY g.id DESC LIMIT ?
                """,(rs,row) -> new Summary(rs.getLong(1),instant(rs,2),rs.getLong(3),State.valueOf(rs.getString(4))),
                application,client,before == null ? Long.MAX_VALUE : before,limit);
    }

    public List<Evidence> evidence(long incident, long application, String client) {
        var group = group(incident,application,client);
        return jdbc.query("""
                SELECT e.id,e.occurred_at,f.component,f.error_code,f.error_count
                FROM operational_events e JOIN dlq_investigations i ON i.event_id=e.id
                JOIN JSON_TABLE(i.evidence_json,'$[*]' COLUMNS(
                  fingerprint CHAR(64) PATH '$.fingerprint', component VARCHAR(128) PATH '$.errors.component',
                  error_code VARCHAR(64) PATH '$.errors.code', error_count BIGINT PATH '$.errors.count')) f
                  ON f.fingerprint=?
                WHERE e.app_id=? AND i.client_scope=? AND e.occurred_at>=? AND e.occurred_at<?
                ORDER BY e.occurred_at DESC,e.id DESC LIMIT 26
                """,(rs,row) -> new Evidence(rs.getLong(1),instant(rs,2),rs.getString(3),rs.getString(4),
                        rs.getObject(5,Long.class)),group.fingerprint(),application,client,utc(group.window()),
                utc(group.window().plusSeconds(900)));
    }

    public Details read(long incidentId, long appId, String clientScope) {
        var incident = group(incidentId, appId, clientScope).incident();
        return new Details(incident,incident.sla(clock.instant()));
    }

    public Details apply(long incidentId, long appId, String clientScope, String actor, Action action,
                         long revision, Long verifiedEventId, Resolution resolution) {
        return transactions.execute(status -> {
            if (jdbc.query("""
                    SELECT id FROM dlq_incident_groups WHERE id=? AND application_id=? AND client_scope=? FOR UPDATE
                    """, (rs,row) -> rs.getLong(1), incidentId,appId,clientScope).isEmpty()) throw new Missing();
            var group = group(incidentId,appId,clientScope);
            if (action == Action.RESOLVE && verifiedEventId != null) {
                verifyEvidence(group,appId,clientScope,verifiedEventId);
            }
            var now = clock.instant();
            var next = lifecycle.apply(group.incident(),action,revision,actor,now,verifiedEventId,resolution);
            jdbc.update("""
                    INSERT INTO incident_operations(incident_id,lifecycle,revision,acknowledged_by,acknowledged_at,
                        escalated_at,verified_by,verified_event_id,resolution_code,resolved_at) VALUES (?,?,?,?,?,?,?,?,?,?) AS incoming
                    ON DUPLICATE KEY UPDATE lifecycle=incoming.lifecycle, revision=incoming.revision,
                        acknowledged_by=incoming.acknowledged_by, acknowledged_at=incoming.acknowledged_at,
                        escalated_at=incoming.escalated_at, verified_by=incoming.verified_by,
                        verified_event_id=incoming.verified_event_id, resolution_code=incoming.resolution_code,
                        resolved_at=incoming.resolved_at
                    """,incidentId,next.state().name(),next.revision(),next.acknowledgedBy(),utc(next.acknowledgedAt()),
                    utc(next.escalatedAt()),next.verifiedBy(),next.verifiedEventId(),
                    next.resolution() == null ? null : next.resolution().name(),utc(next.resolvedAt()));
            jdbc.update("""
                    INSERT INTO configuration_audit(actor_id,resource_type,resource_key,action,safe_after_json,occurred_at)
                    VALUES (?,'INCIDENT',?,?,JSON_OBJECT('applicationId',?,'clientScope',?,'state',?,'revision',?,
                        'verifiedEventId',?,'resolution',?),?)
                    """,actor,Long.toString(incidentId),action.name(),appId,clientScope,next.state().name(),
                    next.revision(),next.verifiedEventId(),next.resolution() == null ? null : next.resolution().name(),utc(now));
            if (action == Action.ESCALATE) {
                jdbc.update("""
                        INSERT INTO outbox(idempotency_key,type,sanitized_payload_json,state,next_attempt_at,created_at)
                        VALUES (?,'MOCK_INCIDENT_ESCALATION',JSON_OBJECT('incidentId',?,'applicationId',?,'clientScope',?),'SENT',?,?)
                        ""","mock-incident-escalation:" + incidentId,incidentId,appId,clientScope,utc(now),utc(now));
            }
            return new Details(next,next.sla(now));
        });
    }

    public java.util.List<Details> verified(long appId, String clientScope, int limit) {
        if (limit < 1 || limit > 50) throw new IllegalArgumentException("Invalid verified learning limit");
        return jdbc.query("""
                SELECT g.fingerprint,g.window_start,o.lifecycle,o.revision,o.acknowledged_by,o.acknowledged_at,
                  o.escalated_at,o.verified_by,o.verified_event_id,o.resolution_code,o.resolved_at
                FROM dlq_incident_groups g JOIN incident_operations o ON o.incident_id=g.id
                WHERE g.application_id=? AND g.client_scope=? AND o.lifecycle='RESOLVED'
                ORDER BY o.resolved_at DESC,g.id DESC LIMIT ?
                """,(rs,row) -> {
                    var incident = groupRow(rs).incident();
                    return new Details(incident,incident.sla(clock.instant()));
                },appId,clientScope,limit);
    }

    private Group group(long id, long app, String client) {
        return jdbc.query("""
                SELECT g.fingerprint,g.window_start,o.lifecycle,o.revision,o.acknowledged_by,o.acknowledged_at,
                  o.escalated_at,o.verified_by,o.verified_event_id,o.resolution_code,o.resolved_at
                FROM dlq_incident_groups g LEFT JOIN incident_operations o ON o.incident_id=g.id
                WHERE g.id=? AND g.application_id=? AND g.client_scope=?
                """,(rs,row) -> groupRow(rs),id,app,client).stream().findFirst().orElseThrow(Missing::new);
    }

    private Group groupRow(java.sql.ResultSet rs) throws java.sql.SQLException {
        Instant start = instant(rs,2);
        String state = rs.getString(3), resolution = rs.getString(10);
        return new Group(rs.getString(1),start,new Incident(state == null ? State.OPEN : State.valueOf(state),
                rs.getLong(4),start.plusSeconds(slaMinutes * 60L),rs.getString(5),instant(rs,6),instant(rs,7),
                rs.getString(8),rs.getObject(9,Long.class),resolution == null ? null : Resolution.valueOf(resolution),instant(rs,11)));
    }

    private void verifyEvidence(Group group, long application, String client, long eventId) {
        boolean verified = Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM dlq_investigations i JOIN operational_events e ON e.id=i.event_id
                    WHERE i.event_id=? AND e.app_id=? AND i.client_scope=? AND e.occurred_at>=? AND e.occurred_at<?
                    AND JSON_SEARCH(i.evidence_json,'one',?,NULL,'$[*].fingerprint') IS NOT NULL)
                """,Boolean.class,eventId,application,client,utc(group.window()),utc(group.window().plusSeconds(900)),group.fingerprint()));
        if (!verified) throw new IllegalArgumentException("Evidence does not belong to the incident");
    }

    private static LocalDateTime utc(Instant value) {
        return value == null ? null : LocalDateTime.ofInstant(value,ZoneOffset.UTC);
    }

    private static Instant instant(java.sql.ResultSet rs, int field) throws java.sql.SQLException {
        var value = rs.getObject(field,LocalDateTime.class);
        return value == null ? null : value.toInstant(ZoneOffset.UTC);
    }
}
