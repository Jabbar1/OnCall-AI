package com.qcs.oncall.app.web;

import com.qcs.oncall.api.contract.policy.PolicyStore;
import com.qcs.oncall.api.contract.policy.DispatchAdmission;
import com.qcs.oncall.app.operations.JdbcIncidentOperations;
import com.qcs.oncall.app.operations.OperationsAccess;
import com.qcs.oncall.core.operations.IncidentLifecycle;
import com.qcs.oncall.app.monitoring.MonitorSections;
import com.qcs.oncall.app.monitoring.LogHealth;
import com.qcs.oncall.api.contract.repository.ApplicationRepository;
import com.qcs.oncall.api.contract.repository.ConnectorRepository;
import com.qcs.oncall.core.registry.ConnectorRegistry;
import com.qcs.oncall.api.contract.repository.EnvironmentRepository;
import com.qcs.oncall.core.registry.ApplicationRegistry;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.ModelAndView;
import org.springframework.web.servlet.view.RedirectView;

@Controller
@RequestMapping("/admin")
@ConditionalOnProperty(name = "oncall.mock-admin.enabled", havingValue = "true")
final class AdminPages {
    private static final String SESSION_ACCESS = "oncall.admin.signedIn";
    private static final String CSRF = "oncall.admin.csrf";
    private static final int PAGE_SIZE = 25;

    record ApplicationForm(String serviceKey, String environmentKey, String profileKey, String ownerTeam,
                           String primaryContact, String teamEmail, Boolean enabled, Long expectedRevision) {
        ApplicationRepository.Ownership ownership() {
            return primaryContact == null && teamEmail == null ? null
                    : new ApplicationRepository.Ownership(optional(primaryContact),optional(teamEmail));
        }
    }

    private final MockAdminIdentity identity;
    private final ApplicationRegistry applications;
    private final ApplicationRepository applicationRepository;
    private final EnvironmentRepository environments;
    private final ConnectorRegistry connectors;
    private final ConnectorRepository connectorRepository;
    private final PolicyStore policy;
    private final AdminQueries queries;
    private final MonitorSections monitors;
    private final LogHealth logHealth;
    private final OperationsAccess operationsAccess;
    private final JdbcIncidentOperations incidents;
    private final DispatchAdmission admission;

    record MonitorMember(MonitorSections.Target target, LogHealth.Health health) {}

    AdminPages(MockAdminIdentity identity, ApplicationRegistry applications, ApplicationRepository applicationRepository,
               EnvironmentRepository environments, ConnectorRegistry connectors, ConnectorRepository connectorRepository,
               PolicyStore policy, AdminQueries queries, MonitorSections monitors, LogHealth logHealth,
               OperationsAccess operationsAccess, JdbcIncidentOperations incidents, DispatchAdmission admission) {
        this.identity = identity;
        this.applications = applications;
        this.applicationRepository = applicationRepository;
        this.environments = environments;
        this.connectors = connectors;
        this.connectorRepository = connectorRepository;
        this.policy = policy;
        this.queries = queries;
        this.monitors = monitors;
        this.logHealth = logHealth;
        this.operationsAccess = operationsAccess;
        this.incidents = incidents;
        this.admission = admission;
    }

    @ModelAttribute
    void headers(HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
        response.setHeader("Content-Security-Policy", "default-src 'none'; style-src 'self'; form-action 'self'; frame-ancestors 'none'; base-uri 'none'");
        response.setHeader("Referrer-Policy", "no-referrer");
        response.setHeader("X-Content-Type-Options", "nosniff");
    }

    @GetMapping("/applications/{id}/incidents")
    String incidentInbox(HttpServletRequest request, @PathVariable long id,
                         @RequestParam(defaultValue = "") String clientScope,
                         @RequestParam(required = false) Long before, Model model) {
        var actor = actor(request);
        model.addAttribute("application",application(request,id));
        model.addAttribute("clientScope",clientScope);
        if (!clientScope.isEmpty()) {
            validateClientScope(clientScope);
            if (before != null && before < 1) throw new IllegalArgumentException("Invalid incident page");
            actor.requireEnvironment(operationsAccess.require(id,clientScope,actor.id(),"incidents","incidents.read").environmentKey());
            var page = incidents.inbox(id,clientScope,before,PAGE_SIZE+1);
            model.addAttribute("rows",page.stream().limit(PAGE_SIZE).toList());
            model.addAttribute("next",page.size()>PAGE_SIZE ? page.get(PAGE_SIZE-1).id() : null);
        }
        return "admin/incidents";
    }

    @GetMapping("/applications/{id}/incidents/{incident}")
    String incidentDetail(HttpServletRequest request, @PathVariable long id, @PathVariable long incident,
                          @RequestParam String clientScope, Model model) {
        var actor = actor(request);
        validateClientScope(clientScope);
        var app = operationsAccess.require(id,clientScope,actor.id(),"incidents","incidents.read");
        actor.requireEnvironment(app.environmentKey());
        var details = incidents.read(incident,id,clientScope);
        boolean evidenceAccess = allowed(id,clientScope,actor,"investigations","investigations.read");
        var evidence = evidenceAccess ? incidents.evidence(incident,id,clientScope) : List.<JdbcIncidentOperations.Evidence>of();
        model.addAttribute("application",app);
        model.addAttribute("ownership",applicationRepository.ownership(id));
        model.addAttribute("incidentId",incident);
        model.addAttribute("clientScope",clientScope);
        model.addAttribute("details",details);
        model.addAttribute("evidenceAccess",evidenceAccess);
        model.addAttribute("evidence",evidence.stream().limit(PAGE_SIZE).toList());
        model.addAttribute("moreEvidence",evidence.size()>PAGE_SIZE);
        model.addAttribute("canAcknowledge",details.incident().state() == IncidentLifecycle.State.OPEN
                && operationsAccess.operational() && allowed(id,clientScope,actor,"incidents","incidents.acknowledge"));
        model.addAttribute("csrf",csrf(request.getSession(false)));
        return "admin/incident-detail";
    }

    @PostMapping("/applications/{id}/incidents/{incident}/acknowledge")
    ModelAndView acknowledgeIncident(HttpServletRequest request, @PathVariable long id, @PathVariable long incident,
                                     @RequestParam String csrf, @RequestParam String clientScope,
                                     @RequestParam long revision) {
        var actor = mutation(request,csrf);
        validateClientScope(clientScope);
        if (revision < 0) throw new IllegalArgumentException("Invalid incident revision");
        admission.run(() -> {
            var app = operationsAccess.require(id,clientScope,actor.id(),"incidents","incidents.read");
            actor.requireEnvironment(app.environmentKey());
            operationsAccess.require(id,clientScope,actor.id(),"incidents","incidents.acknowledge");
            if (!operationsAccess.operational()) throw new OperationsAccess.Denied();
            return incidents.apply(incident,id,clientScope,actor.id(),IncidentLifecycle.Action.ACKNOWLEDGE,revision,null,null);
        });
        return redirect("/admin/applications/" + id + "/incidents/" + incident + "?clientScope=" + clientScope);
    }

    private boolean allowed(long id, String client, MockAdminAccess.Actor actor, String binding, String operation) {
        try {
            operationsAccess.require(id,client,actor.id(),binding,operation);
            return true;
        } catch (OperationsAccess.Denied denied) {
            return false;
        }
    }

    private static void validateClientScope(String clientScope) {
        if (!clientScope.matches("[a-z][a-z0-9_-]{0,63}")) throw new IllegalArgumentException("Invalid client scope");
    }

    @GetMapping("/monitors")
    String monitorSections(HttpServletRequest request, @RequestParam String environment,
                           @RequestParam(defaultValue = "0") long afterId,
                           @RequestParam(defaultValue = "") String services, Model model) {
        var actor = actor(request);
        actor.requireEnvironment(environment);
        requireEnvironment(environment);
        if (afterId < 0) throw new IllegalArgumentException("Invalid monitor page");
        var page = monitors.list(environment,afterId);
        model.addAttribute("rows",page.stream().limit(PAGE_SIZE).toList());
        model.addAttribute("members",page.stream().limit(PAGE_SIZE)
                .collect(Collectors.toMap(MonitorSections.Section::id, section -> monitors.targets(section.id()).stream()
                        .map(target -> new MonitorMember(target,logHealth.read(target.application(),target.binding(),
                                target.service(),environment,target.key(),actor.id(),section.client())))
                        .toList())));
        model.addAttribute("next",page.size()>PAGE_SIZE ? page.get(PAGE_SIZE-1).id() : null);
        var available = monitors.available(environment,services);
        model.addAttribute("available",available.stream().limit(200).toList());
        model.addAttribute("moreBindings",available.size()>200);
        model.addAttribute("services",services);
        model.addAttribute("environment",environment);
        model.addAttribute("windowOptions",List.of(1,2,3,4,5,6,10,12,15));
        model.addAttribute("csrf",csrf(request.getSession(false)));
        return "admin/monitors";
    }

    @PostMapping("/monitors")
    ModelAndView createMonitor(HttpServletRequest request, @RequestParam String csrf, @RequestParam String environment,
            @RequestParam String name, @RequestParam String client, @RequestParam int window,
            @RequestParam(required = false) List<Long> bindings, @RequestParam(required = false) String slack,
            @RequestParam(required = false) String email) {
        var actor = mutation(request,csrf);
        actor.requireEnvironment(environment);
        requireEnvironment(environment);
        monitors.create(environment,name,client,window,bindings,optional(slack),optional(email),actor.id());
        return redirect("/admin/monitors?environment=" + environment);
    }

    @PostMapping("/monitors/{id}/window")
    ModelAndView resizeMonitor(HttpServletRequest request, @RequestParam String csrf, @PathVariable long id,
            @RequestParam String environment, @RequestParam int window, @RequestParam long revision) {
        var actor = mutation(request,csrf);
        actor.requireEnvironment(environment);
        requireEnvironment(environment);
        monitors.resize(environment,id,window,revision,actor.id());
        return redirect("/admin/monitors?environment=" + environment);
    }

    @GetMapping("/login")
    String login(HttpServletRequest request, Model model) {
        var session = request.getSession();
        model.addAttribute("csrf", csrf(session));
        return "admin/login";
    }

    @PostMapping(path = "/login", consumes = "application/x-www-form-urlencoded")
    ModelAndView signIn(HttpServletRequest request, HttpServletResponse response,
                        @RequestParam String token, @RequestParam String csrf) {
        if (request.getQueryString() != null) throw new IllegalArgumentException("Login requires form fields");
        var session = verifyCsrf(request, csrf);
        if (!identity.matches(token)) {
            response.setStatus(401);
            return new ModelAndView("admin/login", java.util.Map.of(
                    "csrf", csrf(session), "error", "The admin token was not recognized."));
        }
        request.changeSessionId();
        session.setAttribute(SESSION_ACCESS, true);
        session.setAttribute(CSRF, UUID.randomUUID().toString());
        session.setMaxInactiveInterval(900);
        return redirect("/admin");
    }

    @PostMapping("/logout")
    ModelAndView signOut(HttpServletRequest request, @RequestParam String csrf) {
        actor(request);
        verifyCsrf(request, csrf).invalidate();
        return redirect("/admin/login");
    }

    @GetMapping({"", "/applications"})
    String list(HttpServletRequest request, @RequestParam(required = false) String environment,
                @RequestParam(defaultValue = "0") long afterId, Model model) {
        var actor = actor(request);
        var available = availableEnvironments(actor, environment);
        var selected = environment != null ? environment
                : available.stream().findFirst().map(EnvironmentRepository.EnvironmentState::key).orElse(null);
        if (selected != null) actor.requireEnvironment(selected);
        var applicationsPage = selected == null ? List.<ApplicationRepository.Application>of()
                : applications.applications(selected, afterId, PAGE_SIZE + 1);
        var rows = applicationsPage.stream().limit(PAGE_SIZE).toList();
        model.addAttribute("rows", rows);
        model.addAttribute("globalAdmin", actor.environment().equals("*"));
        model.addAttribute("next", applicationsPage.size() > PAGE_SIZE ? rows.getLast().id() : null);
        model.addAttribute("selected", selected);
        model.addAttribute("environments", available);
        model.addAttribute("csrf", csrf(request.getSession(false)));
        return "admin/applications";
    }

    @GetMapping("/applications/new")
    String createForm(HttpServletRequest request, @RequestParam String environment, Model model) {
        actor(request).requireEnvironment(environment);
        requireEnvironment(environment);
        return form(request, model, null, new ApplicationForm("", environment, null, "", null, null, false, null), null);
    }

    @PostMapping("/applications")
    ModelAndView create(HttpServletRequest request, HttpServletResponse response, @RequestParam String csrf,
                  @ModelAttribute ApplicationForm input, Model model) {
        var actor = actor(request);
        verifyCsrf(request, csrf);
        actor.requireEnvironment(input.environmentKey());
        requireEnvironment(input.environmentKey());
        try {
            applications.register(input.serviceKey(), input.environmentKey(), optional(input.profileKey()),
                    input.ownerTeam(), Boolean.TRUE.equals(input.enabled()), actor.id(), input.ownership());
        } catch (ApplicationRepository.AlreadyRegistered conflict) {
            response.setStatus(409);
            return new ModelAndView(form(request, model, null, input, "This application is already registered in the environment."), model.asMap());
        } catch (IllegalArgumentException | ApplicationRepository.MissingReference invalid) {
            response.setStatus(400);
            return new ModelAndView(form(request, model, null, input, "Check the application key, ownership details and profile."), model.asMap());
        }
        return redirect("/admin/applications?environment=" + input.environmentKey());
    }

    @GetMapping("/applications/{id}")
    String editForm(HttpServletRequest request, @PathVariable long id, Model model) {
        var app = application(request, id);
        var ownership = applicationRepository.ownership(id);
        return form(request, model, id, new ApplicationForm(app.serviceKey(), app.environmentKey(),
                app.profileKey(), app.ownerTeam(), ownership.primaryContact(), ownership.teamEmail(), app.enabled(), app.revision()), null);
    }

    @PostMapping("/applications/{id}")
    ModelAndView edit(HttpServletRequest request, HttpServletResponse response, @PathVariable long id,
                @RequestParam String csrf, @ModelAttribute ApplicationForm input, Model model) {
        var actor = actor(request);
        verifyCsrf(request, csrf);
        var existing = application(request, id);
        var scoped = new ApplicationForm(existing.serviceKey(), existing.environmentKey(), input.profileKey(),
                input.ownerTeam(), input.primaryContact(), input.teamEmail(), input.enabled(), input.expectedRevision());
        try {
            if (input.expectedRevision() == null) throw new IllegalArgumentException("Revision is required");
            applications.update(existing.serviceKey(), existing.environmentKey(), optional(input.profileKey()),
                    input.ownerTeam(), Boolean.TRUE.equals(input.enabled()), input.expectedRevision(), actor.id(), input.ownership());
        } catch (ApplicationRepository.RevisionConflict conflict) {
            response.setStatus(409);
            return new ModelAndView(form(request, model, id, scoped, "This application changed. Reload the form before saving again."), model.asMap());
        } catch (IllegalArgumentException | ApplicationRepository.MissingReference invalid) {
            response.setStatus(400);
            return new ModelAndView(form(request, model, id, scoped, "Check ownership details and profile."), model.asMap());
        }
        return redirect("/admin/applications?environment=" + existing.environmentKey());
    }

    @GetMapping("/connectors")
    String instances(HttpServletRequest request, @RequestParam(defaultValue = "0") long afterId, Model model) {
        actor(request).requireGlobal();
        var page = connectorRepository.instances(afterId, PAGE_SIZE + 1);
        model.addAttribute("rows", page.stream().limit(PAGE_SIZE).toList());
        model.addAttribute("next", page.size() > PAGE_SIZE ? page.get(PAGE_SIZE - 1).id() : null);
        model.addAttribute("types", connectors.descriptors());
        model.addAttribute("csrf", csrf(request.getSession(false)));
        return "admin/connectors";
    }

    @PostMapping("/connectors")
    ModelAndView createInstance(HttpServletRequest request, @RequestParam String csrf,
            @RequestParam String key, @RequestParam String type, @RequestParam String endpoint,
            @RequestParam(defaultValue = "false") boolean enabled) {
        var actor = mutation(request, csrf);
        actor.requireGlobal();
        connectors.createInstance(type, key, endpoint, enabled, actor.id());
        return redirect("/admin/connectors");
    }

    @PostMapping("/connectors/{id}")
    ModelAndView updateInstance(HttpServletRequest request, @RequestParam String csrf, @PathVariable long id,
            @RequestParam(defaultValue = "false") boolean enabled, @RequestParam long revision) {
        var actor = mutation(request, csrf);
        actor.requireGlobal();
        var instance = connectorRepository.instanceById(id).orElseThrow(AdminRequestException::missing);
        connectors.setInstanceEnabled(instance.key(), enabled, revision, actor.id());
        return redirect("/admin/connectors");
    }

    @GetMapping("/applications/{id}/bindings")
    String bindings(HttpServletRequest request, @PathVariable long id,
                    @RequestParam(defaultValue = "0") long afterId, Model model) {
        var app = application(request, id);
        var page = connectorRepository.bindings(app.id(), afterId, PAGE_SIZE + 1);
        model.addAttribute("app", app);
        model.addAttribute("globalAdmin", actor(request).environment().equals("*"));
        model.addAttribute("rows", page.stream().limit(PAGE_SIZE).toList());
        model.addAttribute("next", page.size() > PAGE_SIZE ? page.get(PAGE_SIZE - 1).id() : null);
        model.addAttribute("csrf", csrf(request.getSession(false)));
        return "admin/bindings";
    }

    @PostMapping("/applications/{id}/bindings")
    ModelAndView createBinding(HttpServletRequest request, @RequestParam String csrf, @PathVariable long id,
            @RequestParam String key, @RequestParam long instanceId, @RequestParam String mappingKey, @RequestParam String mappingValue,
            @RequestParam(defaultValue = "") String operations, @RequestParam(defaultValue = "false") boolean enabled) {
        var actor = mutation(request, csrf);
        var app = application(request, id);
        var instance = connectorRepository.instanceById(instanceId).orElseThrow(AdminRequestException::missing);
        connectors.bind(app.serviceKey(), app.environmentKey(), instance.key(), key, enabled,
                Map.of(mappingKey, mappingValue), operationKeys(operations), actor.id());
        return redirect("/admin/applications/" + id + "/bindings");
    }

    @PostMapping("/applications/{id}/bindings/{bindingId}")
    ModelAndView updateBinding(HttpServletRequest request, @RequestParam String csrf, @PathVariable long id,
            @PathVariable long bindingId, @RequestParam String mappingKey, @RequestParam String mappingValue, @RequestParam long revision,
            @RequestParam(defaultValue = "") String operations, @RequestParam(defaultValue = "false") boolean enabled) {
        var actor = mutation(request, csrf);
        var app = application(request, id);
        var binding = binding(app.id(), bindingId);
        connectors.updateBinding(app.serviceKey(), app.environmentKey(), binding.key(), enabled,
                Map.of(mappingKey, mappingValue), operationKeys(operations), revision, actor.id());
        return redirect("/admin/applications/" + id + "/bindings");
    }

    @PostMapping("/applications/{id}/bindings/{bindingId}/test")
    String testBinding(HttpServletRequest request, @RequestParam String csrf, @PathVariable long id,
                       @PathVariable long bindingId, @RequestParam String clientScope, Model model) {
        var actor = mutation(request, csrf);
        var app = application(request, id);
        model.addAttribute("app", app);
        model.addAttribute("result", queries.test(app, binding(id, bindingId), actor, clientScope));
        return "admin/binding-test";
    }

    @GetMapping("/applications/{id}/bindings/{bindingId}/features")
    String features(HttpServletRequest request, @PathVariable long id, @PathVariable long bindingId,
                    @RequestParam(required = false) String clientScope, Model model) {
        var actor = actor(request);
        var app = application(request, id);
        var binding = binding(id, bindingId);
        model.addAttribute("app", app);
        model.addAttribute("binding", binding);
        model.addAttribute("clientScope", clientScope);
        model.addAttribute("features", clientScope == null ? List.of() : queries.features(app, binding, actor, clientScope));
        model.addAttribute("csrf", csrf(request.getSession(false)));
        return "admin/features";
    }

    @PostMapping("/applications/{id}/bindings/{bindingId}/features/{key}")
    ModelAndView updateFeature(HttpServletRequest request, @RequestParam String csrf, @PathVariable long id,
            @PathVariable long bindingId, @PathVariable String key, @RequestParam String clientScope,
            @RequestParam boolean enabled, @RequestParam long revision) {
        var actor = mutation(request, csrf);
        var app = application(request, id);
        var binding = binding(id, bindingId);
        if (!binding.operations().contains(key)) throw new IllegalArgumentException("Operation is not bound");
        var operation = AdminQueries.request(app, binding, key, actor, clientScope);
        policy.setOverride(PolicyStore.Scope.APPLICATION, Long.toString(app.id()), operation.operation(), enabled, revision, actor.id());
        return redirect("/admin/applications/" + id + "/bindings/" + bindingId + "/features?clientScope=" + operation.clientScope());
    }

    @GetMapping("/audit")
    String audit(HttpServletRequest request, @RequestParam(defaultValue = "0") long afterId, Model model) {
        var page = queries.audit(actor(request), afterId, PAGE_SIZE + 1);
        model.addAttribute("rows", page.stream().limit(PAGE_SIZE).toList());
        model.addAttribute("next", page.size() > PAGE_SIZE ? page.get(PAGE_SIZE - 1).id() : null);
        return "admin/audit";
    }

    private MockAdminAccess.Actor mutation(HttpServletRequest request, String submitted) {
        var actor = actor(request);
        verifyCsrf(request, submitted);
        return actor;
    }

    private ConnectorRepository.Binding binding(long appId, long bindingId) {
        return connectorRepository.bindingById(appId, bindingId).orElseThrow(AdminRequestException::missing);
    }

    private static Set<String> operationKeys(String input) {
        return java.util.Arrays.stream(input.split(",", 201)).map(String::strip).filter(key -> !key.isEmpty())
                .collect(Collectors.toUnmodifiableSet());
    }

    @ExceptionHandler({ConnectorRepository.Conflict.class, ConnectorRepository.Duplicate.class, PolicyStore.Conflict.class,
            org.springframework.dao.DuplicateKeyException.class, com.qcs.oncall.app.monitoring.LogCheckpoints.Conflict.class,
            IncidentLifecycle.Conflict.class})
    ModelAndView conflict(HttpServletResponse response) {
        response.setStatus(409);
        return new ModelAndView("admin/error", Map.of("message", "The resource already exists or has changed. Reload its settings."));
    }

    @ExceptionHandler(LoginRequired.class)
    ModelAndView loginRequired() {
        return redirect("/admin/login");
    }

    @ExceptionHandler({AdminRequestException.class, ConnectorRepository.Missing.class, IllegalArgumentException.class,
            org.springframework.web.bind.MethodArgumentNotValidException.class, OperationsAccess.Denied.class,
            JdbcIncidentOperations.Missing.class})
    ModelAndView badRequest(Exception failure, HttpServletResponse response) {
        int status = failure instanceof AdminRequestException admin ? admin.status
                : failure instanceof OperationsAccess.Denied ? 403
                : failure instanceof ConnectorRepository.Missing || failure instanceof JdbcIncidentOperations.Missing ? 404 : 400;
        response.setStatus(status);
        return new ModelAndView("admin/error", java.util.Map.of("message", switch (status) {
            case 403 -> "Access to this page or form was denied.";
            case 404 -> "The requested resource was not found.";
            case 429 -> "The connector operation limit was reached.";
            case 503 -> "The operation is currently unavailable.";
            default -> "The request could not be processed.";
        }));
    }

    private ApplicationRepository.Application application(HttpServletRequest request, long id) {
        var actor = actor(request);
        return applicationRepository.findById(id)
                .filter(app -> actor.environment().equals("*") || actor.environment().equals(app.environmentKey()))
                .orElseThrow(AdminRequestException::missing);
    }

    private List<EnvironmentRepository.EnvironmentState> availableEnvironments(MockAdminAccess.Actor actor, String requested) {
        if (!actor.environment().equals("*")) return environments.find(actor.environment()).stream().toList();
        var page = environments.list(0, 200);
        if (requested == null || page.stream().anyMatch(environment -> environment.key().equals(requested))) return page;
        var selected = requireEnvironment(requested);
        return java.util.stream.Stream.concat(java.util.stream.Stream.of(selected), page.stream()).toList();
    }

    private EnvironmentRepository.EnvironmentState requireEnvironment(String key) {
        return environments.find(key).orElseThrow(AdminRequestException::missing);
    }

    private String form(HttpServletRequest request, Model model, Long id, ApplicationForm input, String error) {
        model.addAttribute("id", id);
        model.addAttribute("input", input);
        model.addAttribute("error", error);
        model.addAttribute("csrf", csrf(request.getSession(false)));
        return "admin/application-form";
    }

    private MockAdminAccess.Actor actor(HttpServletRequest request) {
        var session = request.getSession(false);
        if (session == null || !Boolean.TRUE.equals(session.getAttribute(SESSION_ACCESS))) throw new LoginRequired();
        return identity.actor();
    }

    private static HttpSession verifyCsrf(HttpServletRequest request, String submitted) {
        var session = request.getSession(false);
        if (session == null || !(session.getAttribute(CSRF) instanceof String expected)
                || submitted.length() != expected.length()
                || !MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8), submitted.getBytes(StandardCharsets.UTF_8))) {
            throw new AdminRequestException(403, "FORBIDDEN");
        }
        return session;
    }

    private static String csrf(HttpSession session) {
        synchronized (session) {
            if (session.getAttribute(CSRF) instanceof String value) return value;
            var value = UUID.randomUUID().toString();
            session.setAttribute(CSRF, value);
            return value;
        }
    }

    private static String optional(String value) {
        return value == null || value.isBlank() ? null : value;
    }

    private static ModelAndView redirect(String path) {
        var view = new RedirectView(path, true);
        view.setExposeModelAttributes(false);
        view.setHttp10Compatible(false);
        return new ModelAndView(view);
    }

    private static final class LoginRequired extends RuntimeException {}
}
