package com.qcs.oncall.app.persistence;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.qcs.oncall.api.contract.event.EventInbox;
import com.qcs.oncall.api.contract.event.OperationalEvent;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionOperations;

public final class JdbcEventInbox implements EventInbox {
    private final JdbcTemplate jdbc;
    private final TransactionOperations transactions;
    private final ObjectMapper json;
    private final Clock clock;

    public JdbcEventInbox(JdbcTemplate jdbc, TransactionOperations transactions, ObjectMapper json, Clock clock) {
        this.jdbc = jdbc;
        this.transactions = transactions;
        this.json = json;
        this.clock = clock;
    }

    @Override
    public Acceptance accept(OperationalEvent event) {
        var payload = encode(event);
        return transactions.execute(status -> {
            var application = jdbc.query("""
                    SELECT a.id FROM applications a JOIN environments e ON e.id = a.environment_id
                    WHERE a.service_key = ? AND e.environment_key = ?
                    """, (rs, row) -> rs.getLong(1), event.applicationId(), event.environment()).stream().findFirst()
                    .orElseThrow(() -> new IllegalArgumentException("Event application scope is unknown"));
            try {
                jdbc.update("""
                        INSERT INTO operational_events(source_instance, external_id, app_id, event_type,
                          occurred_at, received_at, sanitized_payload_json) VALUES (?, ?, ?, ?, ?, ?, ?)
                        """, event.sourceInstance(), event.externalId(), application, event.eventType(),
                        LocalDateTime.ofInstant(event.occurredAt(), ZoneOffset.UTC),
                        LocalDateTime.ofInstant(event.receivedAt(), ZoneOffset.UTC), payload);
            } catch (DuplicateKeyException duplicate) {
                return Acceptance.DUPLICATE;
            }
            long eventId = jdbc.queryForObject("""
                    SELECT id FROM operational_events WHERE source_instance = ? AND external_id = ?
                    """, Long.class, event.sourceInstance(), event.externalId());
            var now = LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
            jdbc.update("""
                    INSERT INTO outbox(idempotency_key, type, sanitized_payload_json, next_attempt_at, created_at)
                    VALUES (?, 'PROCESS_EVENT', JSON_OBJECT('eventId', ?), ?, ?)
                    """, "process-event:" + eventId, eventId, now, now);
            return Acceptance.ACCEPTED;
        });
    }

    private String encode(OperationalEvent event) {
        try {
            return json.writeValueAsString(event);
        } catch (JsonProcessingException failure) {
            throw new IllegalArgumentException("Cannot encode normalized event", failure);
        }
    }
}
