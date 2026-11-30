package com.qcs.oncall.app.monitoring;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.qcs.oncall.core.monitoring.LogSchedule;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionOperations;

@Component
public final class LogCheckpoints {
    public record Scope(long app, long binding, String client) {
        public Scope {
            if (app < 1 || binding < 1 || client == null || !client.matches("[a-z][a-z0-9_-]{0,63}")) {
                throw new IllegalArgumentException("Invalid log checkpoint scope");
            }
        }
    }

    public record State(LogSchedule settings, long revision, Instant nextWindow, Instant retryAfter, int retries) {}

    public static final class Conflict extends RuntimeException {
        public Conflict() { super("Log checkpoint settings revision changed"); }
    }

    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final TransactionOperations transactions;
    private final Clock clock = Clock.systemUTC();

    LogCheckpoints(JdbcTemplate jdbc, ObjectMapper json, TransactionOperations transactions) {
        this.jdbc = jdbc;
        this.json = json;
        this.transactions = transactions;
    }

    public State read(Scope scope) {
        return read(scope,false);
    }

    private State read(Scope scope, boolean lock) {
        return jdbc.query("""
                SELECT window_minutes,late_delay_seconds,retry_delay_seconds,max_retries,catch_up_windows,
                  revision,next_window,retry_after,retries
                FROM log_checkpoints WHERE application_id=? AND binding_id=? AND client_scope=?
                """ + (lock ? " FOR UPDATE" : ""), (rs,row) -> new State(new LogSchedule(rs.getInt(1),rs.getInt(2),rs.getInt(3),rs.getInt(4),rs.getInt(5)),
                rs.getLong(6),instant(rs.getObject(7,LocalDateTime.class)),instant(rs.getObject(8,LocalDateTime.class)),rs.getInt(9)),
                scope.app(),scope.binding(),scope.client()).stream().findFirst()
                .orElseGet(() -> new State(LogSchedule.DEFAULT,0,null,null,0));
    }

    public State configure(Scope scope, LogSchedule settings, long expectedRevision, String actor) {
        return transactions.execute(status -> {
            var before = lock(scope);
            if (before.settings().windowMinutes() != settings.windowMinutes() && Boolean.TRUE.equals(jdbc.queryForObject("""
                    SELECT EXISTS(SELECT 1 FROM monitor_targets WHERE binding_id=? AND client_scope=?)
                    """,Boolean.class,scope.binding(),scope.client()))) throw new Conflict();
            if (before.revision() != expectedRevision) throw new Conflict();
            return updateSettings(scope,before,settings,actor);
        });
    }

    void resizeInTransaction(Scope scope, int minutes, String actor) {
        var before = lock(scope);
        var settings = before.settings();
        updateSettings(scope,before,new LogSchedule(minutes,settings.lateDelaySeconds(),settings.retryDelaySeconds(),
                settings.maxRetries(),settings.catchUpWindows()),actor);
    }

    private State updateSettings(Scope scope, State before, LogSchedule settings, String actor) {
        boolean resize = before.settings().windowMinutes() != settings.windowMinutes();
        var after = new State(settings,before.revision()+1,resize ? null : before.nextWindow(),
                resize ? null : before.retryAfter(),resize ? 0 : before.retries());
        write(scope,after);
        jdbc.update("""
                INSERT INTO configuration_audit(actor_id,resource_type,resource_key,action,
                  safe_before_json,safe_after_json,occurred_at)
                VALUES (?,'LOG_CHECKPOINT',?,'UPDATE',?,?,?)
                """,actor,scope.binding() + "/" + scope.client(),encode(before.settings()),encode(after.settings()),utc(clock.instant()));
        return after;
    }

    boolean saveProgress(Scope scope, State expected, State next) {
        if (!lock(scope).equals(expected)) return false;
        write(scope,next);
        return true;
    }

    private State lock(Scope scope) {
        jdbc.update("""
                INSERT INTO log_checkpoints(application_id,binding_id,client_scope)
                VALUES (?,?,?) ON DUPLICATE KEY UPDATE revision=revision
                """,scope.app(),scope.binding(),scope.client());
        return read(scope,true);
    }

    private void write(Scope scope, State state) {
        var settings = state.settings();
        jdbc.update("""
                INSERT INTO log_checkpoints(application_id,binding_id,client_scope,window_minutes,late_delay_seconds,
                  retry_delay_seconds,max_retries,catch_up_windows,next_window,retry_after,retries,revision)
                VALUES (?,?,?,?,?,?,?,?,?,?,?,?) AS incoming
                ON DUPLICATE KEY UPDATE window_minutes=incoming.window_minutes,late_delay_seconds=incoming.late_delay_seconds,
                  retry_delay_seconds=incoming.retry_delay_seconds,max_retries=incoming.max_retries,
                  catch_up_windows=incoming.catch_up_windows,next_window=incoming.next_window,
                  retry_after=incoming.retry_after,retries=incoming.retries,revision=incoming.revision
                """,scope.app(),scope.binding(),scope.client(),settings.windowMinutes(),settings.lateDelaySeconds(),
                settings.retryDelaySeconds(),settings.maxRetries(),settings.catchUpWindows(),
                utc(state.nextWindow()),utc(state.retryAfter()),state.retries(),state.revision());
    }

    private String encode(LogSchedule settings) {
        try {
            return json.writeValueAsString(settings);
        } catch (JsonProcessingException failure) {
            throw new IllegalStateException("Cannot encode log checkpoint settings",failure);
        }
    }

    private static Instant instant(LocalDateTime date) {
        return date == null ? null : date.toInstant(ZoneOffset.UTC);
    }

    private static LocalDateTime utc(Instant instant) {
        return instant == null ? null : LocalDateTime.ofInstant(instant,ZoneOffset.UTC);
    }
}
