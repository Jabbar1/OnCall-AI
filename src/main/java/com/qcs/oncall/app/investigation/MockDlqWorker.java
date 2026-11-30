package com.qcs.oncall.app.investigation;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.qcs.oncall.api.contract.event.OperationalEvent;
import com.qcs.oncall.api.contract.log.LogSearchProvider.Search;
import com.qcs.oncall.api.contract.log.LogSearchProvider.Template;
import com.qcs.oncall.api.contract.policy.DispatchAdmission;
import com.qcs.oncall.api.contract.policy.ExecutionRequest;
import com.qcs.oncall.api.contract.policy.PolicyGate;
import com.qcs.oncall.connectors.mock.MockSlackThreadType;
import com.qcs.oncall.core.investigation.ScopedLogSearch;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionOperations;

public final class MockDlqWorker {
    private static final int MAX_ATTEMPTS = 3;
    private final JdbcTemplate jdbc;
    private final TransactionOperations transactions;
    private final ObjectMapper json;
    private final ScopedLogSearch logs;
    private final PolicyGate gate;
    private final DispatchAdmission admission;
    private final Clock clock;
    private final String actor;
    private final String logBinding;
    private final String replyBinding;

    record Claim(long outboxId, long eventId, long appId, int attempt, String service, String environment, String payload) {}

    public MockDlqWorker(JdbcTemplate jdbc, TransactionOperations transactions, ObjectMapper json,
            ScopedLogSearch logs, PolicyGate gate, DispatchAdmission admission, Clock clock,
            String actor, String logBinding, String replyBinding) {
        if (!actor.matches("[A-Za-z0-9@._:-]{1,128}") || !logBinding.matches("[a-z][a-z0-9_-]{0,127}")
                || !replyBinding.matches("[a-z][a-z0-9_-]{0,127}")) {
            throw new IllegalArgumentException("Invalid mock DLQ worker configuration");
        }
        this.jdbc = jdbc;
        this.transactions = transactions;
        this.json = json;
        this.logs = logs;
        this.gate = gate;
        this.admission = admission;
        this.clock = clock;
        this.actor = actor;
        this.logBinding = logBinding;
        this.replyBinding = replyBinding;
    }

    public void tick() {
        var claim = transactions.execute(status -> claim());
        if (claim == null) return;
        try {
            var event = json.readValue(claim.payload(), OperationalEvent.class);
            if (!claim.service().equals(event.applicationId()) || !claim.environment().equals(event.environment())
                    || !"mock-slack".equals(event.sourceInstance()) || !"DLQ_NOTIFICATION".equals(event.eventType())) {
                throw new IllegalArgumentException("Stored event does not match its claimed scope");
            }
            admission.run(() -> {
                if (ownsLease(claim, utc(clock.instant()), false)) investigate(claim, event);
                return null;
            });
        } catch (JsonProcessingException | RuntimeException unavailable) {
            retry(claim);
        }
    }

    private Claim claim() {
        var now = utc(clock.instant());
        var candidate = jdbc.query("""
                SELECT o.id,e.id,e.app_id,o.attempts,a.service_key,env.environment_key,e.sanitized_payload_json
                FROM outbox o JOIN operational_events e ON o.idempotency_key=CONCAT('process-event:',e.id)
                JOIN applications a ON a.id=e.app_id JOIN environments env ON env.id=a.environment_id
                WHERE o.type='PROCESS_EVENT' AND e.source_instance='mock-slack' AND e.event_type='DLQ_NOTIFICATION'
                AND ((o.state IN ('PENDING','RETRY') AND o.next_attempt_at<=?)
                     OR (o.state='PROCESSING' AND o.lease_until<=?))
                ORDER BY o.next_attempt_at,o.id LIMIT 1 FOR UPDATE SKIP LOCKED
                """, (rs, row) -> new Claim(rs.getLong(1),rs.getLong(2),rs.getLong(3),rs.getInt(4),
                rs.getString(5),rs.getString(6),rs.getString(7)),
                now,now).stream().findFirst().orElse(null);
        if (candidate == null) return null;
        if (candidate.attempt() >= MAX_ATTEMPTS) {
            finishState(candidate, "DEAD_LETTER", "DEAD_LETTER", now);
            return null;
        }
        var active = new Claim(candidate.outboxId(), candidate.eventId(), candidate.appId(),
                candidate.attempt() + 1, candidate.service(), candidate.environment(), candidate.payload());
        var expiry = now.plusSeconds(30);
        jdbc.update("UPDATE outbox SET state='PROCESSING', attempts=?, lease_until=? WHERE id=?",
                active.attempt(), expiry, active.outboxId());
        jdbc.update("UPDATE operational_events SET status='PROCESSING', attempts=?, lease_until=? WHERE id=?",
                active.attempt(), expiry, active.eventId());
        return active;
    }

    private void investigate(Claim claim, OperationalEvent event) {
        var logRequest = request(event, logBinding, Template.DLQ_ERRORS.operation());
        var end = event.occurredAt().plusSeconds(1);
        var result = logs.search(new Search(logRequest, Template.DLQ_ERRORS, end.minusSeconds(300), end, 20));
        if (result.status() == ScopedLogSearch.Status.UNAVAILABLE) {
            retry(claim);
            return;
        }
        var replyRequest = request(event, replyBinding, MockSlackThreadType.OPERATION);
        boolean reply = allowsReply(replyRequest, event);
        String outcome = result.status() == ScopedLogSearch.Status.SUCCESS ? "COMPLETE" : "PARTIAL";
        transactions.execute(status -> {
            var now = utc(clock.instant());
            if (!ownsLease(claim, now, true)) return null;
            jdbc.update("""
                    INSERT INTO dlq_investigations(event_id,client_scope,status,search_status,evidence_json,completed_at)
                    VALUES (?,?,?,?,?,?)
                    """, claim.eventId(), event.clientScope(), outcome, result.status().name(), encode(result.findings()), now);
            var window = utc(Instant.ofEpochSecond(Math.floorDiv(event.occurredAt().getEpochSecond(), 900) * 900));
            for (String fingerprint : result.findings().stream().map(ScopedLogSearch.Finding::fingerprint).distinct().toList()) {
                jdbc.update("""
                        INSERT INTO dlq_incident_groups(fingerprint,window_start,application_id,client_scope) VALUES (?,?,?,?)
                        ON DUPLICATE KEY UPDATE occurrences=occurrences+1
                        """, fingerprint, window, claim.appId(), event.clientScope());
            }
            if (reply) {
                jdbc.update("""
                        INSERT INTO outbox(idempotency_key,type,sanitized_payload_json,state,next_attempt_at,created_at)
                        VALUES (?,'MOCK_SLACK_REPLY',?,'SENT',?,?)
                        """, "mock-slack-reply:" + claim.eventId(), encode(Map.of("eventId", claim.eventId(),
                        "channelId", event.attributes().get("channelId"), "threadTs", event.attributes().get("threadTs"),
                        "status", outcome, "searchStatus", result.status().name(),
                        "evidenceGroups", result.findings().size(),
                        "message", "Synthetic DLQ investigation " + outcome.toLowerCase(java.util.Locale.ROOT))),
                        now, now);
            }
            finishState(claim, "SENT", "PROCESSED", now);
            return null;
        });
    }

    private boolean allowsReply(ExecutionRequest request, OperationalEvent event) {
        var decision = gate.authorize(request);
        if (!decision.allowed()) return false;
        var snapshot = decision.snapshot();
        var type = new MockSlackThreadType();
        if (!snapshot.typeKey().equals(type.descriptor().key()) || snapshot.schemaVersion() != type.descriptor().schemaVersion()
                || !"mock://slack-thread".equals(snapshot.endpointRef())) return false;
        var thread = event.attributes().get("threadTs");
        String scope = event.attributes().get("workspaceId") + ":" + event.attributes().get("channelId");
        return scope.equals(snapshot.mapping().get("threadScope"))
                && thread instanceof String timestamp && timestamp.matches("[0-9]{1,12}\\.[0-9]{6}");
    }

    private void retry(Claim claim) {
        transactions.execute(status -> {
            var now = utc(clock.instant());
            if (!ownsLease(claim, now, true)) return null;
            boolean exhausted = claim.attempt() >= MAX_ATTEMPTS;
            finishState(claim, exhausted ? "DEAD_LETTER" : "RETRY", exhausted ? "DEAD_LETTER" : "RETRY",
                    now.plusSeconds(5L * claim.attempt()));
            return null;
        });
    }

    private boolean ownsLease(Claim claim, LocalDateTime now, boolean lock) {
        String sql = "SELECT id FROM outbox WHERE id=? AND state='PROCESSING' AND attempts=? AND lease_until>?";
        return !jdbc.query(lock ? sql + " FOR UPDATE" : sql,(rs,row) -> rs.getLong(1),
                claim.outboxId(),claim.attempt(),now).isEmpty();
    }

    private void finishState(Claim claim, String outboxState, String eventState, LocalDateTime due) {
        jdbc.update("UPDATE outbox SET state=?,next_attempt_at=?,lease_until=NULL WHERE id=?",
                outboxState, due, claim.outboxId());
        jdbc.update("UPDATE operational_events SET status=?,lease_until=NULL WHERE id=?", eventState, claim.eventId());
    }

    private ExecutionRequest request(OperationalEvent event, String binding, String operation) {
        return new ExecutionRequest(event.applicationId(), event.environment(), binding, operation, actor, event.clientScope());
    }

    private String encode(Object value) {
        try {
            return json.writeValueAsString(value);
        } catch (JsonProcessingException failure) {
            throw new IllegalStateException("Cannot encode synthetic findings", failure);
        }
    }

    private static LocalDateTime utc(Instant instant) {
        return LocalDateTime.ofInstant(instant, ZoneOffset.UTC);
    }
}
