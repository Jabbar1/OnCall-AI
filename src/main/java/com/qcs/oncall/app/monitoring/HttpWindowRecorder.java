package com.qcs.oncall.app.monitoring;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.qcs.oncall.api.contract.connector.ObservationProvider.Sample;
import com.qcs.oncall.api.contract.policy.DispatchAdmission;
import com.qcs.oncall.api.contract.policy.ExecutionRequest;
import com.qcs.oncall.api.contract.policy.PolicyGate;
import com.qcs.oncall.core.feature.PolicyDispatcher;
import com.qcs.oncall.core.monitoring.SeasonalBaseline;
import com.qcs.oncall.core.monitoring.SeasonalBaseline.ErrorClass;
import com.qcs.oncall.core.monitoring.SeasonalBaseline.Window;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionOperations;
import static com.qcs.oncall.api.contract.metric.MetricCatalogue.Metric.*;

public final class HttpWindowRecorder {
    private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger(HttpWindowRecorder.class);
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final TransactionOperations transactions;
    private final DispatchAdmission admission;
    private final PolicyGate gate;
    private final Clock clock;
    private final SeasonalBaseline baseline = new SeasonalBaseline();

    record Scope(long app, long binding) {}

    public HttpWindowRecorder(JdbcTemplate jdbc, ObjectMapper json, TransactionOperations transactions,
                              DispatchAdmission admission, PolicyGate gate, Clock clock) {
        this.jdbc = jdbc;
        this.json = json;
        this.transactions = transactions;
        this.admission = admission;
        this.gate = gate;
        this.clock = clock;
    }

    public void record(Map<ExecutionRequest,PolicyDispatcher.Result> results) {
        var window = clock.instant().truncatedTo(ChronoUnit.HOURS).minus(1, ChronoUnit.HOURS);
        for (var request : results.keySet()) {
            if (!request.operation().equals(HTTP_REQUESTS.operation())) continue;
            var client = withOperation(request, HTTP_CLIENT_ERRORS.operation());
            var server = withOperation(request, HTTP_SERVER_ERRORS.operation());
            try {
                admission.run(() -> {
                    var decision = gate.authorize(request);
                    if (!decision.allowed() || !"mock-prometheus".equals(decision.snapshot().typeKey())) return null;
                    var current = observations(window, results, request, decision, client, server);
                    transactions.execute(status -> {
                        save(request, window, current);
                        return null;
                    });
                    return null;
                });
            } catch (RuntimeException failure) {
                LOG.warn("Synthetic HTTP window could not be saved ({})", failure.getClass().getSimpleName());
            }
        }
    }

    private Window observations(Instant window, Map<ExecutionRequest,PolicyDispatcher.Result> results,
                                ExecutionRequest request, PolicyGate.Decision decision,
                                ExecutionRequest client, ExecutionRequest server) {
        var requests = count(window, results.get(request), decision);
        var clientErrors = count(window, results.get(client), gate.authorize(client));
        var serverErrors = count(window, results.get(server), gate.authorize(server));
        if (requests == null || clientErrors == null || serverErrors == null
                || clientErrors > requests || serverErrors > requests - clientErrors) return null;
        return new Window(window, requests, clientErrors, serverErrors);
    }

    private void save(ExecutionRequest request, Instant start, Window current) {
        var scope = jdbc.query("""
                SELECT a.id,b.id FROM applications a JOIN environments e ON e.id=a.environment_id
                JOIN application_connectors b ON b.application_id=a.id
                WHERE a.service_key=? AND e.environment_key=? AND b.binding_key=?
                """, (rs,row) -> new Scope(rs.getLong(1),rs.getLong(2)),
                request.service(),request.environment(),request.binding()).stream().findFirst().orElse(null);
        if (scope == null) return;
        var at = utc(start);
        var history = current == null ? java.util.List.<Window>of() : jdbc.query("""
                SELECT window_start,requests,client_errors,server_errors FROM proactive_http_windows
                WHERE application_id=? AND binding_id=? AND client_scope=?
                  AND window_start>=? AND window_start<? AND requests IS NOT NULL
                  AND WEEKDAY(window_start)=? AND HOUR(window_start)=?
                ORDER BY window_start DESC LIMIT 200
                """, (rs,row) -> new Window(rs.getObject(1, LocalDateTime.class).toInstant(ZoneOffset.UTC),
                rs.getLong(2), rs.getLong(3), rs.getLong(4)), scope.app(), scope.binding(), request.clientScope(),
                at.minusDays(56), at, at.getDayOfWeek().getValue() - 1, at.getHour());
        var decisions = encode(Map.of("http4xx", baseline.evaluate(ErrorClass.HTTP_4XX, current, history),
                "http5xx", baseline.evaluate(ErrorClass.HTTP_5XX, current, history)));
        jdbc.update("""
                INSERT INTO proactive_http_windows(application_id,binding_id,client_scope,window_start,
                    requests,client_errors,server_errors,decisions_json) VALUES (?,?,?,?,?,?,?,?) AS incoming
                ON DUPLICATE KEY UPDATE
                    decisions_json=IF(proactive_http_windows.requests IS NULL,incoming.decisions_json,proactive_http_windows.decisions_json),
                    client_errors=COALESCE(proactive_http_windows.client_errors,incoming.client_errors),
                    server_errors=COALESCE(proactive_http_windows.server_errors,incoming.server_errors),
                    requests=COALESCE(proactive_http_windows.requests,incoming.requests)
                """, scope.app(),scope.binding(),request.clientScope(),at,
                current == null ? null : current.requests(), current == null ? null : current.clientErrors(),
                current == null ? null : current.serverErrors(), decisions);
    }

    private String encode(Object value) {
        try {
            return json.writeValueAsString(value);
        } catch (JsonProcessingException failure) {
            throw new IllegalStateException("Cannot encode synthetic monitoring decisions", failure);
        }
    }

    private static ExecutionRequest withOperation(ExecutionRequest request, String operation) {
        return new ExecutionRequest(request.service(),request.environment(),request.binding(),operation,
                request.actor(),request.clientScope());
    }

    private static Long count(Instant window, PolicyDispatcher.Result result, PolicyGate.Decision current) {
        if (result == null || !current.allowed() || !current.snapshot().equals(result.admittedPolicy())
                || result.status() != PolicyDispatcher.Status.SUCCESS
                || result.observation().samples().size() != 1) return null;
        Sample sample = result.observation().samples().getFirst();
        double value = sample.value();
        return sample.observedAt().equals(window) && value >= 0 && value <= 1_000_000_000
                && Math.rint(value) == value ? (long) value : null;
    }

    private static LocalDateTime utc(Instant instant) {
        return LocalDateTime.ofInstant(instant, ZoneOffset.UTC);
    }
}
