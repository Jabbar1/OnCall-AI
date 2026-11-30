package com.qcs.oncall.app.monitoring;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.qcs.oncall.api.contract.log.LogSearchProvider.Search;
import com.qcs.oncall.api.contract.log.LogSearchProvider.Template;
import com.qcs.oncall.api.contract.policy.DispatchAdmission;
import com.qcs.oncall.api.contract.policy.ExecutionRequest;
import com.qcs.oncall.core.investigation.ScopedLogSearch;
import com.qcs.oncall.core.monitoring.SeasonalBaseline;
import com.qcs.oncall.app.monitoring.LogCheckpoints.Scope;
import com.qcs.oncall.app.monitoring.LogCheckpoints.State;
import com.qcs.oncall.core.monitoring.SeasonalBaseline.LogWindow;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionOperations;

public final class LogWindowRecorder {
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final TransactionOperations transactions;
    private final DispatchAdmission admission;
    private final ScopedLogSearch search;
    private final Clock clock;
    private final LogCheckpoints checkpoints;
    private final MonitorSections monitors;
    private final SeasonalBaseline baseline = new SeasonalBaseline();

    public LogWindowRecorder(JdbcTemplate jdbc, ObjectMapper json, TransactionOperations transactions,
                             DispatchAdmission admission, ScopedLogSearch search, Clock clock, LogCheckpoints checkpoints, MonitorSections monitors) {
        this.jdbc = jdbc;
        this.json = json;
        this.transactions = transactions;
        this.admission = admission;
        this.search = search;
        this.clock = clock;
        this.checkpoints = checkpoints;
        this.monitors = monitors;
    }

    public void poll(ExecutionRequest request) {
        if (!Template.PERIODIC_ERRORS.operation().equals(request.operation())) {
            throw new IllegalArgumentException("Periodic log search operation required");
        }
        admission.run(() -> {
            var scope = findScope(request);
            if (scope == null) return null;
            poll(request, scope);
            return null;
        });
    }

    private void poll(ExecutionRequest request, Scope scope) {
        var state = checkpoints.read(scope);
        var now = clock.instant();
        var start = state.settings().due(now,state.nextWindow());
        if (start == null || start.equals(state.nextWindow()) && state.retryAfter() != null
                && state.retryAfter().isAfter(now)) return;
        int seconds = state.settings().windowSeconds();
        var end = start.plusSeconds(seconds);
        if (scored(scope,start,seconds)) {
            advance(scope,state,end);
            return;
        }
        var result = search.search(new Search(request,Template.PERIODIC_ERRORS,start,end,20));
        switch (result.status()) {
            case DISABLED, FORBIDDEN, MISSING, REVOKED -> { return; }
            default -> { }
        }

        Long count = switch (result.status()) {
            case SUCCESS -> result.findings().stream().mapToLong(finding -> finding.errors().count()).sum();
            case NO_DATA -> 0L;
            default -> null;
        };
        int retries = start.equals(state.nextWindow()) ? state.retries() : 0;
        if (count == null && retries < state.settings().maxRetries()) {
            var retry = new State(state.settings(),state.revision(),start,
                    clock.instant().plusSeconds(state.settings().retryDelaySeconds()),retries+1);
            transactions.execute(status -> {
                checkpoints.saveProgress(scope,state,retry);
                return null;
            });
            return;
        }
        transactions.execute(status -> {
            if (checkpoints.saveProgress(scope,state,new State(state.settings(),state.revision(),end,null,0))) {
                save(scope,request,start,seconds,count);
            }
            return null;
        });
    }

    private void advance(Scope scope, State state, Instant end) {
        transactions.execute(status -> {
            checkpoints.saveProgress(scope,state,new State(state.settings(),state.revision(),end,null,0));
            return null;
        });
    }

    private boolean scored(Scope scope, Instant start, int seconds) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM proactive_log_windows
                   WHERE application_id=? AND binding_id=? AND client_scope=? AND window_seconds=? AND window_start=?)
                """,Boolean.class,scope.app(),scope.binding(),scope.client(),seconds,LocalDateTime.ofInstant(start,ZoneOffset.UTC)));
    }

    private Scope findScope(ExecutionRequest request) {
        return jdbc.query("""
                SELECT a.id,b.id FROM applications a JOIN environments e ON e.id=a.environment_id
                JOIN application_connectors b ON b.application_id=a.id
                WHERE a.service_key=? AND e.environment_key=? AND b.binding_key=?
                """, (rs,row) -> new Scope(rs.getLong(1),rs.getLong(2),request.clientScope()),
                request.service(),request.environment(),request.binding()).stream().findFirst().orElse(null);
    }

    private void save(Scope scope, ExecutionRequest source, Instant start, int seconds, Long count) {
        var at = LocalDateTime.ofInstant(start, ZoneOffset.UTC);
        var history = count == null ? List.<LogWindow>of() : jdbc.query("""
                SELECT window_start,error_count FROM proactive_log_windows WHERE application_id=? AND binding_id=?
                AND client_scope=? AND window_seconds=? AND window_start>=? AND window_start<? AND error_count IS NOT NULL
                AND WEEKDAY(window_start)=? AND HOUR(window_start)=? AND MINUTE(window_start)=?
                ORDER BY window_start DESC LIMIT 200
                """, (rs,row) -> new LogWindow(rs.getObject(1, LocalDateTime.class).toInstant(ZoneOffset.UTC),rs.getLong(2)),
                scope.app(),scope.binding(),scope.client(),seconds,at.minusDays(56),at,at.getDayOfWeek().getValue()-1,
                at.getHour(),at.getMinute());
        var decision = baseline.evaluateLogs(count == null ? null : new LogWindow(start,count), history);
        jdbc.update("""
                INSERT INTO proactive_log_windows(application_id,binding_id,client_scope,window_start,window_seconds,
                  error_count,decision_json)
                VALUES (?,?,?,?,?,?,?)
                """,scope.app(),scope.binding(),scope.client(),at,seconds,count,encode(decision));
        monitors.recordAlerts(scope,source,at,seconds,decision);
    }

    private String encode(Object value) {
        try {
            return json.writeValueAsString(value);
        } catch (JsonProcessingException failure) {
            throw new IllegalStateException("Cannot encode synthetic log decision", failure);
        }
    }
}
