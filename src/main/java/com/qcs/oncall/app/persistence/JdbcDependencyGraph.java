package com.qcs.oncall.app.persistence;

import com.qcs.oncall.api.contract.dependency.DependencyGraph;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionOperations;

public final class JdbcDependencyGraph implements DependencyGraph {
    private static final String SELECT = """
            SELECT d.source_type,d.source_key,d.target_type,d.target_key,d.provenance,d.recorded_at
            FROM dependency_edges d JOIN environments e ON e.id=d.environment_id
            WHERE e.environment_key=? AND e.enabled=true AND d.client_scope=?
            """;
    private final JdbcTemplate jdbc;
    private final TransactionOperations transactions;
    private final Clock clock;

    public JdbcDependencyGraph(JdbcTemplate jdbc, TransactionOperations transactions, Clock clock) {
        this.jdbc = jdbc;
        this.transactions = transactions;
        this.clock = clock;
    }

    @Override
    public List<Edge> adjacent(Scope scope, Node node, Direction direction, int limit) {
        if (limit < 1 || limit > 41) throw new IllegalArgumentException("Invalid graph read limit");
        String filter = direction == Direction.DOWNSTREAM
                ? " AND d.source_type=? AND d.source_key=?"
                : " AND d.target_type=? AND d.target_key=?";
        return jdbc.query(SELECT + filter + " ORDER BY d.id LIMIT ?",
                (rs, row) -> new Edge(new Node(Type.valueOf(rs.getString(1)), rs.getString(2)),
                        new Node(Type.valueOf(rs.getString(3)), rs.getString(4)), Provenance.valueOf(rs.getString(5)),
                        rs.getObject(6, LocalDateTime.class).toInstant(ZoneOffset.UTC)),
                scope.environment(), scope.client(), node.type().name(), node.key(), limit);
    }

    public Edge recordManual(Scope scope, Node source, Node target, String actor) {
        if (source.equals(target)) throw new IllegalArgumentException("A dependency requires distinct nodes");
        return transactions.execute(status -> {
            long environmentId = jdbc.query("""
                    SELECT id FROM environments WHERE environment_key=? AND enabled=true
                    """, (rs, row) -> rs.getLong(1), scope.environment()).stream().findFirst()
                    .orElseThrow(() -> new IllegalArgumentException("Dependency environment unavailable"));
            requireApplication(source, environmentId);
            requireApplication(target, environmentId);
            var now = LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
            jdbc.update("""
                    INSERT INTO dependency_edges(environment_id,client_scope,source_type,source_key,target_type,target_key,
                        provenance,recorded_at) VALUES (?,?,?,?,?,?,'MANUAL',?)
                    """, environmentId, scope.client(), source.type().name(), source.key(), target.type().name(), target.key(), now);
            long id = jdbc.queryForObject("""
                    SELECT id FROM dependency_edges WHERE environment_id=? AND client_scope=? AND source_type=?
                    AND source_key=? AND target_type=? AND target_key=?
                    """, Long.class, environmentId, scope.client(), source.type().name(), source.key(), target.type().name(), target.key());
            jdbc.update("""
                    INSERT INTO configuration_audit(actor_id,resource_type,resource_key,action,safe_after_json,occurred_at)
                    VALUES (?,'DEPENDENCY_EDGE',?,'CREATE',JSON_OBJECT('environment',?,'clientScope',?,
                    'sourceType',?,'source',?,'targetType',?,'target',?,'provenance','MANUAL'),?)
                    """, actor, Long.toString(id), scope.environment(), scope.client(), source.type().name(),
                    source.key(), target.type().name(), target.key(), now);
            return new Edge(source, target, Provenance.MANUAL, now.toInstant(ZoneOffset.UTC));
        });
    }

    private void requireApplication(Node node, long environmentId) {
        if (node.type() == Type.APPLICATION && jdbc.query("""
                SELECT id FROM applications WHERE environment_id=? AND service_key=? AND enabled=true AND mode='MOCK'
                """, (rs, row) -> rs.getLong(1), environmentId, node.key()).isEmpty()) {
            throw new IllegalArgumentException("Dependency application unavailable");
        }
    }
}
