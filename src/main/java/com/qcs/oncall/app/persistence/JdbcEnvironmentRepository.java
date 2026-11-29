package com.qcs.oncall.app.persistence;

import com.qcs.oncall.api.contract.repository.EnvironmentRepository;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionOperations;

public final class JdbcEnvironmentRepository implements EnvironmentRepository {
    private final JdbcTemplate jdbc;
    private final TransactionOperations transactions;
    private final Clock clock;

    public JdbcEnvironmentRepository(JdbcTemplate jdbc, TransactionOperations transactions, Clock clock) {
        this.jdbc = jdbc;
        this.transactions = transactions;
        this.clock = clock;
    }

    private static void validate(String key, String actor) {
        if (key == null || !key.matches("[a-z][a-z0-9_-]{0,63}"))
            throw new IllegalArgumentException("Invalid environment key");
        if (actor == null || !actor.matches("[A-Za-z0-9@._:-]{1,128}"))
            throw new IllegalArgumentException("Invalid authenticated actor identifier");
    }

    @Override public EnvironmentState create(String key, boolean enabled, String actor) {
        validate(key, actor);
        return transactions.execute(status -> {
            jdbc.update("INSERT INTO environments (environment_key, enabled) VALUES (?, ?)", key, enabled);
            var result = find(key).orElseThrow();
            audit(actor, key, "CREATE", null, metadata(result));
            return result;
        });
    }

    @Override public Optional<EnvironmentState> find(String key) {
        return jdbc.query("SELECT id, environment_key, enabled, revision FROM environments WHERE environment_key = ?",
                (rs, row) -> new EnvironmentState(rs.getLong(1), rs.getString(2), rs.getBoolean(3), rs.getLong(4)), key)
                .stream().findFirst();
    }

    @Override public java.util.List<EnvironmentState> list(long afterId, int limit) {
        if (afterId<0 || limit<1 || limit>200) throw new IllegalArgumentException("Invalid page bounds");
        return java.util.List.copyOf(jdbc.query("SELECT id, environment_key, enabled, revision FROM environments WHERE id>? ORDER BY id LIMIT ?",
                (rs,row)->new EnvironmentState(rs.getLong(1),rs.getString(2),rs.getBoolean(3),rs.getLong(4)),afterId,limit));
    }

    @Override public EnvironmentState setEnabled(String key, boolean enabled, long expectedRevision, String actor) {
        validate(key, actor);
        if (expectedRevision < 0) throw new IllegalArgumentException("Revision must be nonnegative");
        return transactions.execute(status -> {
            var before = find(key).orElseThrow(RevisionConflict::new);
            if (before.revision() != expectedRevision) throw new RevisionConflict();
            int changed = jdbc.update("UPDATE environments SET enabled = ?, revision = revision + 1 WHERE environment_key = ? AND revision = ?",
                    enabled, key, expectedRevision);
            if (changed != 1) throw new RevisionConflict();
            var after = new EnvironmentState(before.id(), key, enabled, expectedRevision + 1);
            audit(actor, key, "UPDATE", metadata(before), metadata(after));
            return after;
        });
    }

    private static String metadata(EnvironmentState state) {
        return "{\"enabled\":" + state.enabled() + ",\"revision\":" + state.revision() + "}";
    }

    private void audit(String actor, String key, String action, String before, String after) {
        jdbc.update("INSERT INTO configuration_audit (actor_id, resource_type, resource_key, action, safe_before_json, safe_after_json, occurred_at) VALUES (?, 'ENVIRONMENT', ?, ?, ?, ?, ?)",
                actor, key, action, before, after, LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC));
    }
}
