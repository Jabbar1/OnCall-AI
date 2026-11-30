package com.qcs.oncall.app.monitoring;

import com.qcs.oncall.api.contract.policy.ExecutionRequest;
import com.qcs.oncall.api.contract.policy.OperationAuthorization;
import com.qcs.oncall.core.monitoring.SeasonalBaseline.LogDecision;
import com.qcs.oncall.core.monitoring.SeasonalBaseline.Status;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionOperations;

@Component
public final class MonitorSections {
    public record Target(long application, long binding, String service, String key) {}
    public record Section(long id, String name, String client, int window, boolean slack, boolean email, long revision) {}
    record Destination(long id, String slack, String email) {}

    private final JdbcTemplate jdbc;
    private final TransactionOperations transactions;
    private final LogCheckpoints checkpoints;
    private final OperationAuthorization authorization;

    MonitorSections(JdbcTemplate jdbc, TransactionOperations transactions, LogCheckpoints checkpoints,
                    OperationAuthorization authorization) {
        this.jdbc = jdbc;
        this.transactions = transactions;
        this.checkpoints = checkpoints;
        this.authorization = authorization;
    }

    public List<Target> available(String environment, String services) {
        if (services.length()>5200) throw new IllegalArgumentException("Invalid service filter");
        var keys = Arrays.stream(services.split(",",-1)).map(String::strip).distinct().toList();
        if (!services.isBlank() && (keys.size()>20 || keys.stream().anyMatch(key -> !key.matches("[a-z][a-z0-9_-]{0,127}(/[a-z][a-z0-9_-]{0,127})?")))) {
            throw new IllegalArgumentException("Invalid service filter");
        }
        var serviceKeys = keys.stream().filter(key -> !key.contains("/")).toList();
        var bindingKeys = keys.stream().filter(key -> key.contains("/")).toList();
        var filter = services.isBlank() ? "" :
                " AND (a.service_key IN (:services) OR CONCAT(a.service_key,'/',b.binding_key) IN (:bindings))";
        var params = Map.of("environment",environment,
                "services",serviceKeys.isEmpty() ? List.of("") : serviceKeys,
                "bindings",bindingKeys.isEmpty() ? List.of("") : bindingKeys);
        return new NamedParameterJdbcTemplate(jdbc).query("""
                SELECT a.id,b.id,a.service_key,b.binding_key FROM application_connectors b
                JOIN applications a ON a.id=b.application_id JOIN environments e ON e.id=a.environment_id
                JOIN connector_instances i ON i.id=b.instance_id JOIN connector_types t ON t.id=i.type_id
                WHERE e.environment_key=:environment AND t.type_key='mock-splunk-monitor'
                """ + filter + " ORDER BY b.id LIMIT 201", params,MonitorSections::target);
    }

    public List<Section> list(String environment, long after) {
        return jdbc.query("""
                SELECT id,name,client_scope,window_minutes,slack_destination IS NOT NULL,email_destination IS NOT NULL,revision
                FROM monitor_sections WHERE environment_key=? AND id>? ORDER BY id LIMIT 26
                """,(rs,row) -> new Section(rs.getLong(1),rs.getString(2),rs.getString(3),rs.getInt(4),
                rs.getBoolean(5),rs.getBoolean(6),rs.getLong(7)),environment,after);
    }

    public List<Target> targets(long monitor) {
        return jdbc.query("""
                SELECT a.id,b.id,a.service_key,b.binding_key FROM monitor_targets mt
                JOIN application_connectors b ON b.id=mt.binding_id JOIN applications a ON a.id=b.application_id
                WHERE mt.monitor_id=? ORDER BY b.id LIMIT 20
                """,MonitorSections::target,monitor);
    }

    public void create(String environment, String name, String client, int minutes, List<Long> bindings,
                       String slack, String email, String actor) {
        if (name == null || !name.matches("[A-Za-z0-9][A-Za-z0-9 ._-]{0,99}") || !name.equals(name.strip())
                || client == null || !client.matches("[a-z][a-z0-9_-]{0,63}")
                || bindings == null || bindings.isEmpty() || bindings.size()>20
                || bindings.stream().distinct().count()!=bindings.size()) throw new IllegalArgumentException("Invalid monitor section");
        if (slack != null && !slack.matches("T[A-Z0-9]{1,31}:[CG][A-Z0-9]{1,31}")
                || email != null && (email.length()>254 || !email.matches("[a-zA-Z0-9._%+-]+@[a-zA-Z0-9.-]+[.]test"))
                || slack == null && email == null) throw new IllegalArgumentException("Invalid mock alert destination");
        transactions.execute(status -> {
            jdbc.update("""
                    INSERT INTO monitor_sections(environment_key,name,client_scope,window_minutes,slack_destination,email_destination)
                    VALUES (?,?,?,?,?,?)
                    """,environment,name,client,minutes,slack,email);
            long id = jdbc.queryForObject("SELECT id FROM monitor_sections WHERE environment_key=? AND client_scope=? AND name=?",
                    Long.class,environment,client,name);
            for (long binding : bindings.stream().sorted().toList()) {
                var target = requireTarget(environment,binding);
                configure(target,client,minutes,actor);
                jdbc.update("INSERT INTO monitor_targets(monitor_id,binding_id,client_scope) VALUES (?,?,?)",id,binding,client);
            }
            audit(id,actor,"CREATE",minutes);
            return null;
        });
    }

    public void resize(String environment, long id, int minutes, long revision, String actor) {
        transactions.execute(status -> {
            var client = jdbc.query("""
                    SELECT client_scope FROM monitor_sections WHERE environment_key=? AND id=? AND revision=? FOR UPDATE
                    """,(rs,row)->rs.getString(1),environment,id,revision).stream().findFirst().orElseThrow(LogCheckpoints.Conflict::new);
            for (var target : targets(id)) configure(target,client,minutes,actor);
            jdbc.update("UPDATE monitor_sections SET window_minutes=?,revision=revision+1 WHERE id=?",minutes,id);
            audit(id,actor,"UPDATE",minutes);
            return null;
        });
    }

    private void configure(Target target, String client, int minutes, String actor) {
        var scope = new LogCheckpoints.Scope(target.application(),target.binding(),client);
        checkpoints.resizeInTransaction(scope,minutes,actor);
    }

    void recordAlerts(LogCheckpoints.Scope scope, ExecutionRequest source, LocalDateTime window, int seconds, LogDecision decision) {
        if (decision.status()!=Status.ELEVATED) return;
        var destination = jdbc.query("""
                SELECT m.id,m.slack_destination,m.email_destination FROM monitor_sections m
                JOIN monitor_targets t ON t.monitor_id=m.id WHERE t.binding_id=? AND t.client_scope=?
                """,(rs,row) -> new Destination(rs.getLong(1),rs.getString(2),rs.getString(3)),scope.binding(),scope.client())
                .stream().findFirst().orElse(null);
        if (destination == null) return;
        alert(destination.id(),destination.slack(),"slack",scope,source,window,seconds,decision);
        alert(destination.id(),destination.email(),"email",scope,source,window,seconds,decision);
    }

    private void alert(long monitor, String destination, String channel, LogCheckpoints.Scope scope,
                       ExecutionRequest source, LocalDateTime window, int seconds, LogDecision decision) {
        if (destination == null || !authorization.allows(new ExecutionRequest(source.service(),source.environment(),
                source.binding(),"monitors.alert-" + channel,source.actor(),source.clientScope()))) return;
        jdbc.update("""
                INSERT INTO outbox(idempotency_key,type,sanitized_payload_json,state,next_attempt_at,created_at)
                VALUES (?,?,JSON_OBJECT('monitorId',?,'bindingId',?,'service',?,'environment',?,'status','ELEVATED','destination',?,'windowStart',?,
                  'windowSeconds',?,'observedCount',?,'baselineCount',?),'SENT',UTC_TIMESTAMP(6),UTC_TIMESTAMP(6))
                ON DUPLICATE KEY UPDATE id=id
                ""","mock-monitor:" + monitor + ":" + scope.binding() + ":" + window + ":" + seconds + ":" + channel,
                "MOCK_MONITOR_" + channel.toUpperCase(java.util.Locale.ROOT),monitor,scope.binding(),source.service(),source.environment(),destination,
                window.toString(),seconds,decision.observedCount(),decision.baselineCount());
    }

    private Target requireTarget(String environment, long id) {
        return jdbc.query("""
                SELECT a.id,b.id,a.service_key,b.binding_key FROM application_connectors b
                JOIN applications a ON a.id=b.application_id JOIN environments e ON e.id=a.environment_id
                JOIN connector_instances i ON i.id=b.instance_id JOIN connector_types t ON t.id=i.type_id
                WHERE e.environment_key=? AND b.id=? AND t.type_key='mock-splunk-monitor'
                """,MonitorSections::target,environment,id).stream().findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Selected service has no scoped log monitoring binding"));
    }

    private void audit(long id, String actor, String action, int minutes) {
        jdbc.update("""
                INSERT INTO configuration_audit(actor_id,resource_type,resource_key,action,safe_after_json,occurred_at)
                VALUES (?,'MONITOR_SECTION',?,?,JSON_OBJECT('windowMinutes',?),UTC_TIMESTAMP(6))
                """,actor,Long.toString(id),action,minutes);
    }

    private static Target target(java.sql.ResultSet rs, int row) throws java.sql.SQLException {
        return new Target(rs.getLong(1),rs.getLong(2),rs.getString(3),rs.getString(4));
    }
}
