package com.qcs.oncall.app.web;

import com.qcs.oncall.api.contract.policy.DispatchAdmission;
import com.qcs.oncall.api.contract.policy.ExecutionRequest;
import com.qcs.oncall.api.contract.policy.OperationAuthorization;
import com.qcs.oncall.api.contract.policy.PolicyGate;
import com.qcs.oncall.api.contract.release.ReleaseEvidence.*;
import com.qcs.oncall.api.contract.repository.ApplicationRepository;
import com.qcs.oncall.api.contract.repository.ApplicationRepository.Application;
import com.qcs.oncall.api.contract.repository.ConnectorRepository;
import com.qcs.oncall.api.contract.repository.EnvironmentRepository;
import com.qcs.oncall.core.release.ReleaseCorrelation;
import com.qcs.oncall.connectors.mock.MockGithubReleaseType;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;
import static com.qcs.oncall.api.contract.metric.MetricCatalogue.Metric.*;

@RestController
@RequestMapping("/api/v1")
@ConditionalOnProperty(name = "oncall.mock-admin.enabled", havingValue = "true")
final class MockReleaseController {
    record HealthWindow(Instant start, long requests, long clientErrors, long serverErrors) {}
    record Comparison(String status, HealthWindow before, HealthWindow after) {}

    private final ApplicationRepository applications;
    private final ConnectorRepository connectors;
    private final EnvironmentRepository environments;
    private final OperationAuthorization authorization;
    private final PolicyGate gate;
    private final JdbcTemplate jdbc;
    private final DispatchAdmission admission;
    private final ReleaseCorrelation releases;
    private final Store store;

    MockReleaseController(ApplicationRepository applications, ConnectorRepository connectors, EnvironmentRepository environments,
            OperationAuthorization authorization, PolicyGate gate, JdbcTemplate jdbc,
            DispatchAdmission admission, ReleaseCorrelation releases, Store store) {
        this.applications = applications;
        this.connectors = connectors;
        this.environments = environments;
        this.authorization = authorization;
        this.gate = gate;
        this.jdbc = jdbc;
        this.admission = admission;
        this.releases = releases;
        this.store = store;
    }

    @PostMapping("/events/jenkins")
    Store.Recorded build(@RequestAttribute(MockAdminAccess.ACTOR) MockAdminAccess.Actor actor,
                         @RequestParam long applicationId, @RequestParam String clientScope, @RequestBody Build build) {
        return admission.run(() -> {
            var app = scope(actor,applicationId,clientScope,"releases.record-build");
            requireOperational();
            return store.recordBuild(app.id(),clientScope,build,actor.id());
        });
    }

    @PostMapping("/applications/{id}/deployments")
    Store.Recorded snapshot(@RequestAttribute(MockAdminAccess.ACTOR) MockAdminAccess.Actor actor,
                            @PathVariable long id, @RequestParam String clientScope, @RequestBody Snapshot snapshot) {
        return admission.run(() -> {
            var app = scope(actor,id,clientScope,"releases.observe");
            requireOperational();
            return store.recordSnapshot(app.id(),clientScope,snapshot,actor.id());
        });
    }

    @GetMapping("/applications/{id}/deployments")
    ReleaseCorrelation.Result deployments(@RequestAttribute(MockAdminAccess.ACTOR) MockAdminAccess.Actor actor,
                                          @PathVariable long id, @RequestParam String clientScope,
                                          @RequestParam(required = false) String diffBinding) {
        return admission.run(() -> {
            var app = scope(actor,id,clientScope,"releases.read");
            return releases.current(app.id(),clientScope,diffBinding != null && allowsDiff(actor,app,clientScope,diffBinding));
        });
    }

    @GetMapping("/applications/{id}/deployments/health")
    Comparison health(@RequestAttribute(MockAdminAccess.ACTOR) MockAdminAccess.Actor actor, @PathVariable long id,
                      @RequestParam long bindingId, @RequestParam String clientScope) {
        return admission.run(() -> {
            var app = scope(actor,id,clientScope,"releases.read");
            requireOperational();
            var binding = connectors.bindingById(id,bindingId).orElseThrow(AdminRequestException::missing);
            for (var metric : List.of(HTTP_REQUESTS, HTTP_CLIENT_ERRORS, HTTP_SERVER_ERRORS)) {
                var allowed = gate.authorize(new ExecutionRequest(app.serviceKey(),app.environmentKey(),binding.key(),
                        metric.operation(),actor.id(),clientScope));
                if (!allowed.allowed() || !"mock-prometheus".equals(allowed.snapshot().typeKey())) {
                    throw new AdminRequestException(403,"FORBIDDEN");
                }
            }
            return compareHealth(app,clientScope,binding.id());
        });
    }

    private boolean allowsDiff(MockAdminAccess.Actor actor, Application app, String client, String binding) {
        var decision = gate.authorize(new ExecutionRequest(app.serviceKey(),app.environmentKey(),binding,
                MockGithubReleaseType.OPERATION,actor.id(),client));
        if (!decision.allowed()) return false;
        var config = decision.snapshot();
        return "mock-github-release".equals(config.typeKey()) && config.schemaVersion() == 1
                && "mock://github-release".equals(config.endpointRef())
                && java.util.Map.of("catalog","synthetic-release").equals(config.mapping());
    }

    private Comparison compareHealth(Application app, String clientScope, long bindingId) {
        var release = releases.current(app.id(),clientScope,false);
        if (release.current().status() != ReleaseCorrelation.Status.IDENTIFIED || release.previous() == null
                || release.previous().status() != ReleaseCorrelation.Status.IDENTIFIED) {
            return new Comparison("UNVERIFIED_RELEASE",null,null);
        }
        var observed = release.effectiveSince();
        var floor = observed.truncatedTo(ChronoUnit.HOURS);
        var before = floor.minus(1,ChronoUnit.HOURS);
        var after = floor.equals(observed) ? floor : floor.plus(1,ChronoUnit.HOURS);
        if (release.previous().observation().observedAt().isAfter(before)) {
            return new Comparison("BASELINE_WINDOW_MISSING",null,null);
        }
        var old = window(app.id(),bindingId,clientScope,before);
        var updated = window(app.id(),bindingId,clientScope,after);
        return new Comparison(old != null && updated != null ? "WINDOWS_AVAILABLE" : "INSUFFICIENT_TELEMETRY",old,updated);
    }

    private HealthWindow window(long application, long binding, String client, Instant start) {
        return jdbc.query("""
                SELECT requests,client_errors,server_errors FROM proactive_http_windows
                WHERE application_id=? AND binding_id=? AND client_scope=? AND window_start=? AND requests>=50
                """, (rs,row) -> new HealthWindow(start,rs.getLong(1),rs.getLong(2),rs.getLong(3)),
                application,binding,client,LocalDateTime.ofInstant(start,ZoneOffset.UTC)).stream().findFirst().orElse(null);
    }

    private Application scope(MockAdminAccess.Actor actor, long id, String client, String operation) {
        var app = applications.findById(id).orElseThrow(AdminRequestException::missing);
        actor.requireEnvironment(app.environmentKey());
        if (!app.enabled() || !"MOCK".equals(app.mode()) || !authorization.allows(request(actor,app,client,operation))
                || environments.find(app.environmentKey()).filter(EnvironmentRepository.EnvironmentState::enabled).isEmpty()) {
            throw new AdminRequestException(403,"FORBIDDEN");
        }
        return app;
    }

    private static ExecutionRequest request(MockAdminAccess.Actor actor, Application app, String client, String operation) {
        return new ExecutionRequest(app.serviceKey(),app.environmentKey(),"releases",operation,actor.id(),client);
    }

    private boolean operational() {
        return jdbc.queryForObject("""
                SELECT NOT EXISTS(SELECT 1 FROM global_settings WHERE setting_key='emergency-disable'
                    AND value_json<>CAST('false' AS JSON))
                """,Boolean.class);
    }

    private void requireOperational() {
        if (!operational()) throw new AdminRequestException(403,"FORBIDDEN");
    }
}
