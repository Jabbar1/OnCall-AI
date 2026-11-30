package com.qcs.oncall.app.security;

import com.qcs.oncall.api.contract.policy.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/** Local internal identity fixture, not SSO. No grants by default and no HTTP mutation route. */
public final class MockOperationAuthorization implements OperationAuthorization {
    public record Grant(String service,String environment,String binding,String operation,String clientScope) {}
    private final Map<String,Set<Grant>> grants=new ConcurrentHashMap<>();
    private final DispatchAdmission admission;

    public MockOperationAuthorization(DispatchAdmission admission) { this.admission = admission; }

    public void replaceGrants(String authenticatedActor,Set<Grant> scopedGrants) {
        if(authenticatedActor==null || !authenticatedActor.matches("[A-Za-z0-9@._:-]{1,128}")) throw new IllegalArgumentException("Invalid actor");
        if(scopedGrants.size()>200) throw new IllegalArgumentException("Too many grants");
        var snapshot = Set.copyOf(scopedGrants);
        for (var grant : snapshot) {
            new ExecutionRequest(grant.service(), grant.environment(), grant.binding(),
                    grant.operation(), authenticatedActor, grant.clientScope());
        }
        admission.run(() -> grants.put(authenticatedActor, snapshot));
    }
    public List<ExecutionRequest> pollingRequests(String actor) {
        return grants.getOrDefault(actor, Set.of()).stream()
                .filter(grant -> grant.operation().endsWith(".poll"))
                .map(grant -> new ExecutionRequest(grant.service(), grant.environment(), grant.binding(),
                        grant.operation(), actor, grant.clientScope()))
                .sorted(Comparator.comparing(ExecutionRequest::service)
                        .thenComparing(ExecutionRequest::environment)
                        .thenComparing(ExecutionRequest::binding)
                        .thenComparing(ExecutionRequest::operation)
                        .thenComparing(ExecutionRequest::clientScope))
                .toList();
    }

    @Override public boolean allows(ExecutionRequest request) {
        return grants.getOrDefault(request.actor(),Set.of()).contains(new Grant(request.service(),request.environment(),
                request.binding(),request.operation(),request.clientScope()));
    }
}
