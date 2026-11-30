package com.qcs.oncall.app.web;

import com.qcs.oncall.api.contract.policy.DispatchAdmission;
import com.qcs.oncall.app.operations.JdbcIncidentOperations;
import com.qcs.oncall.app.operations.JdbcDailyReports;
import com.qcs.oncall.app.operations.OperationsAccess;
import com.qcs.oncall.core.operations.IncidentLifecycle.Action;
import com.qcs.oncall.core.operations.IncidentLifecycle.Resolution;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.*;
import static com.qcs.oncall.app.web.MockAdminAccess.ACTOR;

@RestController
@RequestMapping("/api/v1")
@ConditionalOnProperty(name = "oncall.mock-admin.enabled", havingValue = "true")
class MockOperationsController {
    record ReportInput(String zone, String worker, String replyBinding, String threadScope, boolean enabled) {}
    record ScheduleUpdate(Boolean enabled, Long expectedRevision) {}
    record Transition(Long expectedRevision, Long verifiedEventId, Resolution resolution) {}

    private final OperationsAccess access;
    private final JdbcIncidentOperations incidents;
    private final DispatchAdmission admission;
    private final JdbcDailyReports reports;

    MockOperationsController(OperationsAccess access, JdbcIncidentOperations incidents, DispatchAdmission admission, JdbcDailyReports reports) {
        this.access = access;
        this.incidents = incidents;
        this.admission = admission;
        this.reports = reports;
    }

    @GetMapping("/incidents/{id}/lifecycle")
    JdbcIncidentOperations.Details incident(@RequestAttribute(ACTOR) MockAdminAccess.Actor actor, @PathVariable long id,
            @RequestParam long applicationId, @RequestParam String clientScope) {
        actor.requireEnvironment(access.require(applicationId,clientScope,actor.id(),"incidents","incidents.read").environmentKey());
        return incidents.read(id,applicationId,clientScope);
    }

    @GetMapping("/knowledge/verified-resolutions")
    java.util.List<JdbcIncidentOperations.Details> learning(@RequestAttribute(ACTOR) MockAdminAccess.Actor actor,
            @RequestParam long applicationId, @RequestParam String clientScope, @RequestParam(defaultValue = "25") int limit) {
        actor.requireEnvironment(access.require(applicationId,clientScope,actor.id(),"incidents","incidents.read").environmentKey());
        return incidents.verified(applicationId,clientScope,limit);
    }

    @PostMapping("/incidents/{id}/acknowledge")
    JdbcIncidentOperations.Details acknowledge(@RequestAttribute(ACTOR) MockAdminAccess.Actor actor, @PathVariable long id,
            @RequestParam long applicationId, @RequestParam String clientScope, @RequestBody Transition body) {
        return apply(actor,id,applicationId,clientScope,"incidents.acknowledge",Action.ACKNOWLEDGE,body);
    }

    @PostMapping("/incidents/{id}/escalate")
    JdbcIncidentOperations.Details escalate(@RequestAttribute(ACTOR) MockAdminAccess.Actor actor, @PathVariable long id,
            @RequestParam long applicationId, @RequestParam String clientScope, @RequestBody Transition body) {
        return apply(actor,id,applicationId,clientScope,"incidents.escalate",Action.ESCALATE,body);
    }

    @PostMapping("/incidents/{id}/resolve")
    JdbcIncidentOperations.Details resolve(@RequestAttribute(ACTOR) MockAdminAccess.Actor actor, @PathVariable long id,
            @RequestParam long applicationId, @RequestParam String clientScope, @RequestBody Transition body) {
        return apply(actor,id,applicationId,clientScope,"incidents.resolve",Action.RESOLVE,body);
    }

    @PostMapping("/reports")
    @ResponseStatus(org.springframework.http.HttpStatus.CREATED)
    JdbcDailyReports.Schedule createReport(@RequestAttribute(ACTOR) MockAdminAccess.Actor actor,
            @RequestParam long applicationId, @RequestParam String clientScope, @RequestBody ReportInput input) {
        return admission.run(() -> {
            requireReport(actor,applicationId,clientScope,"reports.configure");
            if (!access.operational()) throw new OperationsAccess.Denied();
            return reports.create(applicationId,clientScope,input.zone(),input.worker(),input.replyBinding(),
                    input.threadScope(),input.enabled(),actor.id());
        });
    }

    @GetMapping("/reports")
    JdbcDailyReports.Schedule reportSchedule(@RequestAttribute(ACTOR) MockAdminAccess.Actor actor,
            @RequestParam long applicationId, @RequestParam String clientScope) {
        requireReport(actor,applicationId,clientScope,"reports.read");
        return reports.find(applicationId,clientScope);
    }

    @PatchMapping("/reports/{id}")
    JdbcDailyReports.Schedule setReportEnabled(@RequestAttribute(ACTOR) MockAdminAccess.Actor actor,
            @PathVariable long id, @RequestBody ScheduleUpdate update) {
        if (update.enabled() == null || update.expectedRevision() == null || update.expectedRevision() < 0) {
            throw new IllegalArgumentException("Report enablement and revision required");
        }
        return admission.run(() -> {
            var schedule = reports.find(id);
            requireReport(actor,schedule.applicationId(),schedule.clientScope(),"reports.configure");
            if (!access.operational()) throw new OperationsAccess.Denied();
            return reports.setEnabled(schedule,update.enabled(),update.expectedRevision(),actor.id());
        });
    }

    @PostMapping("/reports/{id}/run")
    JdbcDailyReports.Run runReport(@RequestAttribute(ACTOR) MockAdminAccess.Actor actor, @PathVariable long id,
            @RequestParam(required = false) java.time.LocalDate day) {
        var schedule = reports.find(id);
        requireReport(actor,schedule.applicationId(),schedule.clientScope(),"reports.run");
        return reports.run(schedule,day,actor.id());
    }

    private void requireReport(MockAdminAccess.Actor actor, long app, String client, String operation) {
        actor.requireEnvironment(access.require(app,client,actor.id(),"reports",operation).environmentKey());
    }

    private JdbcIncidentOperations.Details apply(MockAdminAccess.Actor actor, long id, long application, String client,
                                                  String permission, Action action, Transition body) {
        if (body.expectedRevision() == null || body.expectedRevision() < 0) throw new IllegalArgumentException("Revision required");
        return admission.run(() -> {
            actor.requireEnvironment(access.require(application,client,actor.id(),"incidents",permission).environmentKey());
            if (!access.operational()) throw new OperationsAccess.Denied();
            return incidents.apply(id,application,client,actor.id(),action,body.expectedRevision(),body.verifiedEventId(),body.resolution());
        });
    }
}
