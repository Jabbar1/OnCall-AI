package com.qcs.oncall.app.web;

import com.qcs.oncall.api.contract.dependency.DependencyGraph.*;
import com.qcs.oncall.api.contract.policy.DispatchAdmission;
import com.qcs.oncall.api.contract.policy.ExecutionRequest;
import com.qcs.oncall.api.contract.policy.OperationAuthorization;
import com.qcs.oncall.api.contract.repository.ApplicationRepository;
import com.qcs.oncall.app.persistence.JdbcDependencyGraph;
import com.qcs.oncall.core.dependency.DependencyTraversal;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/dependencies")
@ConditionalOnProperty(name = "oncall.mock-admin.enabled", havingValue = "true")
final class MockDependencyController {
    record EdgeInput(Node source, Node target) {}

    private final JdbcDependencyGraph graph;
    private final DependencyTraversal traversal;
    private final OperationAuthorization authorization;
    private final ApplicationRepository applications;
    private final DispatchAdmission admission;

    MockDependencyController(JdbcDependencyGraph graph, OperationAuthorization authorization,
                             ApplicationRepository applications, DispatchAdmission admission) {
        this.graph = graph;
        this.traversal = new DependencyTraversal(graph);
        this.authorization = authorization;
        this.applications = applications;
        this.admission = admission;
    }

    @GetMapping
    DependencyTraversal.Result traverse(@RequestAttribute(MockAdminAccess.ACTOR) MockAdminAccess.Actor actor,
            @RequestParam String environment, @RequestParam String clientScope,
            @RequestParam Type type, @RequestParam String key, @RequestParam Direction direction) {
        var scope = scope(actor, environment, clientScope);
        var root = new Node(type, key);
        return admission.run(() -> {
            require(actor, scope, root, "dependencies.read");
            return traversal.traverse(scope, root, direction, node -> allows(actor, scope, node, "dependencies.read"));
        });
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    Edge create(@RequestAttribute(MockAdminAccess.ACTOR) MockAdminAccess.Actor actor,
                @RequestParam String environment, @RequestParam String clientScope, @RequestBody EdgeInput input) {
        var scope = scope(actor, environment, clientScope);
        if (input.source() == null || input.target() == null) throw new IllegalArgumentException("Dependency endpoints required");
        return admission.run(() -> {
            require(actor, scope, input.source(), "dependencies.write");
            require(actor, scope, input.target(), "dependencies.write");
            return graph.recordManual(scope, input.source(), input.target(), actor.id());
        });
    }

    private static Scope scope(MockAdminAccess.Actor actor, String environment, String clientScope) {
        var scope = new Scope(environment, clientScope);
        actor.requireEnvironment(scope.environment());
        return scope;
    }

    private void require(MockAdminAccess.Actor actor, Scope scope, Node node, String operation) {
        if (!allows(actor, scope, node, operation)) throw new AdminRequestException(403, "FORBIDDEN");
    }

    private boolean allows(MockAdminAccess.Actor actor, Scope scope, Node node, String operation) {
        String binding = "dependency-" + node.type().name().toLowerCase(java.util.Locale.ROOT).replace('_', '-');
        var grant = new ExecutionRequest(node.key(), scope.environment(), binding, operation, actor.id(), scope.client());
        if (!authorization.allows(grant)) return false;
        return node.type() != Type.APPLICATION || applications.find(node.key(), scope.environment())
                .filter(app -> app.enabled() && app.mode().equals("MOCK")).isPresent();
    }
}
