package com.qcs.oncall.app.operations;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.qcs.oncall.api.contract.policy.DispatchAdmission;
import com.qcs.oncall.api.contract.policy.ExecutionRequest;
import com.qcs.oncall.api.contract.policy.PolicyGate;
import com.qcs.oncall.api.contract.repository.ApplicationRepository.Application;
import com.qcs.oncall.connectors.mock.MockSlackThreadType;
import com.qcs.oncall.core.operations.DailyReports;
import com.qcs.oncall.core.operations.DailyReports.Report;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionOperations;

@Component
public final class JdbcDailyReports {
    public record Schedule(long id, long applicationId, String clientScope, String zone, String worker,
                           String replyBinding, String threadScope, boolean enabled, long revision) {}
    public record Run(long id, Report report, boolean replay) {}

    private static final String SELECT = """
            SELECT id,application_id,client_scope,zone_id,worker_actor,reply_binding,thread_scope,enabled,revision
            FROM operations_report_schedules
            """;
    private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger(JdbcDailyReports.class);
    private final JdbcTemplate jdbc;
    private final TransactionOperations transactions;
    private final ObjectMapper json;
    private final PolicyGate gate;
    private final OperationsAccess access;
    private final DispatchAdmission admission;
    private final DailyReports reports = new DailyReports();
    private final Clock clock = Clock.systemUTC();

    JdbcDailyReports(JdbcTemplate jdbc, TransactionOperations transactions, ObjectMapper json, PolicyGate gate,
                     OperationsAccess access, DispatchAdmission admission) {
        this.jdbc = jdbc;
        this.transactions = transactions;
        this.json = json;
        this.gate = gate;
        this.access = access;
        this.admission = admission;
    }

    public Schedule create(long application, String client, String zone, String worker, String replyBinding,
                           String threadScope, boolean enabled, String actor) {
        reports.window(LocalDate.of(2026,1,1),zone);
        if (worker == null || !worker.matches("[A-Za-z0-9@._:-]{1,128}") || (replyBinding == null) != (threadScope == null)
                || replyBinding != null && (!replyBinding.matches("[a-z][a-z0-9_-]{0,127}")
                    || !threadScope.matches("T[A-Z0-9]{1,31}:[CG][A-Z0-9]{1,31}"))) {
            throw new IllegalArgumentException("Invalid report schedule");
        }
        return transactions.execute(status -> {
            jdbc.update("""
                    INSERT INTO operations_report_schedules(application_id,client_scope,zone_id,worker_actor,
                        reply_binding,thread_scope,enabled,revision,next_due_at) VALUES (?,?,?,?,?,?,?,0,?)
                    """,application,client,zone,worker,replyBinding,threadScope,enabled,utc(clock.instant()));
            var created = find(application,client);
            audit(actor,created,"CREATE");
            return created;
        });
    }

    public Schedule setEnabled(Schedule schedule, boolean enabled, long revision, String actor) {
        return transactions.execute(status -> {
            if (jdbc.update("""
                    UPDATE operations_report_schedules SET enabled=?,revision=revision+1,next_due_at=?
                    WHERE id=? AND revision=?
                    """,enabled,utc(clock.instant()),schedule.id(),revision) != 1) {
                throw new com.qcs.oncall.core.operations.IncidentLifecycle.Conflict();
            }
            var updated = find(schedule.applicationId(),schedule.clientScope());
            audit(actor,updated,"UPDATE");
            return updated;
        });
    }

    public Schedule find(long application, String client) {
        return jdbc.query(SELECT + " WHERE application_id=? AND client_scope=?",this::schedule,application,client)
                .stream().findFirst().orElseThrow(JdbcIncidentOperations.Missing::new);
    }

    public Schedule find(long id) {
        return jdbc.query(SELECT + " WHERE id=?",this::schedule,id).stream().findFirst()
                .orElseThrow(JdbcIncidentOperations.Missing::new);
    }

    public Run run(Schedule schedule, LocalDate day, String actor) {
        return admission.run(() -> {
            var app = access.require(schedule.applicationId(),schedule.clientScope(),actor,"reports","reports.run");
            if (!access.operational()) throw new OperationsAccess.Denied();
            var today = LocalDate.now(clock.withZone(java.time.ZoneId.of(schedule.zone())));
            var date = day == null ? today.minusDays(1) : day;
            if (!date.isBefore(today) || date.isBefore(today.minusDays(365))) {
                throw new IllegalArgumentException("Report needs a completed day within the last year");
            }
            var window = reports.window(date,schedule.zone());
            var reply = replyAllowed(schedule,app,actor);
            return transactions.execute(status -> {
                var locked = jdbc.query(SELECT + " WHERE id=? FOR UPDATE",this::schedule,schedule.id()).stream().findFirst()
                        .orElseThrow(JdbcIncidentOperations.Missing::new);
                if (locked.revision() != schedule.revision() || !locked.enabled()) throw new OperationsAccess.Denied();
                var existing = existing(schedule.id(),window.start(),window.end());
                if (existing != null) return existing;
                var counts = jdbc.queryForObject("""
                        SELECT COUNT(*), COALESCE(SUM(i.status='COMPLETE'),0), COALESCE(SUM(i.status='PARTIAL'),0),
                            COALESCE(SUM(e.status='DEAD_LETTER'),0)
                        FROM operational_events e LEFT JOIN dlq_investigations i ON i.event_id=e.id
                        WHERE e.app_id=? AND e.event_type='DLQ_NOTIFICATION'
                        AND e.sanitized_payload_json->>'$.clientScope'=? AND e.received_at>=? AND e.received_at<?
                        """,(rs,row) -> reports.summarize(window,rs.getLong(1),rs.getLong(2),rs.getLong(3),rs.getLong(4)),
                        schedule.applicationId(),schedule.clientScope(),utc(window.start()),utc(window.end()));
                var now = utc(clock.instant());
                jdbc.update("""
                        INSERT INTO operations_reports(schedule_id,window_start,window_end,created_at,report_json)
                        VALUES (?,?,?,?,?)
                        """,schedule.id(),utc(window.start()),utc(window.end()),now,encode(counts));
                var saved = existing(schedule.id(),window.start(),window.end());
                if (reply) {
                    jdbc.update("""
                            INSERT INTO outbox(idempotency_key,type,sanitized_payload_json,state,next_attempt_at,created_at)
                            VALUES (?,'MOCK_OPERATIONS_REPORT',?,'SENT',?,?)
                            ""","mock-report:" + saved.id(),encode(Map.of("reportId",saved.id(),
                            "threadScope",schedule.threadScope(),"status",counts.status())),now,now);
                }
                return new Run(saved.id(),counts,false);
            });
        });
    }

    public void runDue() {
        if (!access.operational()) return;
        var due = jdbc.query(SELECT + " WHERE enabled=true AND next_due_at<=? ORDER BY next_due_at,id LIMIT 10",
                this::schedule,utc(clock.instant()));
        for (var schedule : due) {
            try {
                run(schedule,null,schedule.worker());
                var today = LocalDate.now(clock.withZone(java.time.ZoneId.of(schedule.zone())));
                advance(schedule,reports.window(today,schedule.zone()).end());
            } catch (RuntimeException unavailable) {
                LOG.warn("Synthetic report could not run ({})",unavailable.getClass().getSimpleName());
                try {
                    advance(schedule,clock.instant().plusSeconds(300));
                } catch (RuntimeException databaseUnavailable) {
                    LOG.warn("Synthetic report retry could not be scheduled ({})",databaseUnavailable.getClass().getSimpleName());
                }
            }
        }
    }

    private void advance(Schedule schedule, Instant next) {
        transactions.execute(status -> jdbc.update("""
                UPDATE operations_report_schedules SET next_due_at=? WHERE id=? AND revision=?
                """,utc(next),schedule.id(),schedule.revision()));
    }

    private boolean replyAllowed(Schedule schedule, Application app, String actor) {
        if (schedule.replyBinding() == null) return false;
        var result = gate.authorize(new ExecutionRequest(app.serviceKey(),app.environmentKey(),
                schedule.replyBinding(),MockSlackThreadType.OPERATION,actor,schedule.clientScope()));
        if (!result.allowed()) return false;
        var target = result.snapshot();
        return "mock-slack-thread".equals(target.typeKey()) && target.schemaVersion() == 1
                && "mock://slack-thread".equals(target.endpointRef())
                && Map.of("threadScope",schedule.threadScope()).equals(target.mapping());
    }

    private Run existing(long schedule, Instant start, Instant end) {
        return jdbc.query("""
                SELECT id,report_json FROM operations_reports WHERE schedule_id=? AND window_start=? AND window_end=?
                """,(rs,row) -> new Run(rs.getLong(1),decode(rs.getString(2)),true),
                schedule,utc(start),utc(end)).stream().findFirst().orElse(null);
    }

    private Schedule schedule(java.sql.ResultSet rs, int row) throws java.sql.SQLException {
        return new Schedule(rs.getLong(1),rs.getLong(2),rs.getString(3),rs.getString(4),rs.getString(5),
                rs.getString(6),rs.getString(7),rs.getBoolean(8),rs.getLong(9));
    }

    private void audit(String actor, Schedule schedule, String action) {
        jdbc.update("""
                INSERT INTO configuration_audit(actor_id,resource_type,resource_key,action,safe_after_json,occurred_at)
                VALUES (?,'REPORT_SCHEDULE',?,?,?,?)
                """,actor,Long.toString(schedule.id()),action,encode(schedule),utc(clock.instant()));
    }

    private String encode(Object output) {
        try {
            return json.writeValueAsString(output);
        } catch (JsonProcessingException invalid) {
            throw new IllegalStateException("Cannot encode synthetic report");
        }
    }

    private Report decode(String payload) {
        try {
            return json.readValue(payload,Report.class);
        } catch (JsonProcessingException invalid) {
            throw new IllegalStateException("Invalid synthetic report record");
        }
    }

    private static LocalDateTime utc(Instant instant) {
        return LocalDateTime.ofInstant(instant,ZoneOffset.UTC);
    }
}
