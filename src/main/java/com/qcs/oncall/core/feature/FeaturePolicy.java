package com.qcs.oncall.core.feature;

import com.qcs.oncall.api.contract.policy.*;
import static com.qcs.oncall.api.contract.policy.PolicyGate.Status.*;

public final class FeaturePolicy implements PolicyGate {
    private final PolicyStore store;
    private final OperationAuthorization authorization;
    public FeaturePolicy(PolicyStore store,OperationAuthorization authorization) {
        this.store=store; this.authorization=authorization;
    }
    @Override public Decision authorize(ExecutionRequest request) {
        try {
            if(!authorization.allows(request)) return deny(FORBIDDEN,"Caller scope not authorized","AUTHORIZATION");
            var loaded=store.read(request);
            if(loaded.isEmpty()) return deny(MISSING,"Required configuration is missing","REGISTRY");
            var state=loaded.get();
            if(state.emergencyDisabled()) return deny(DISABLED,"Global emergency disable","GLOBAL_DENY");
            if(!state.environmentEnabled()) return deny(DISABLED,"Environment disabled","ENVIRONMENT_DENY");
            if(!state.applicationEnabled()) return deny(DISABLED,"Application disabled","APPLICATION_DENY");
            if(!state.instanceEnabled()) return deny(DISABLED,"Connector instance disabled","INSTANCE_DENY");
            if(!state.bindingEnabled()) return deny(DISABLED,"Application binding disabled","BINDING_DENY");
            if(!"MOCK".equals(state.mode())) return deny(FORBIDDEN,"Only mock execution is implemented","MODE");
            if(!state.declaredOperations().contains(request.operation()) || !state.bindingOperations().contains(request.operation()))
                return deny(FORBIDDEN,"Operation not granted on binding","OPERATION");
            if(state.preferences().isEmpty()) return deny(INVALID_CONFIG,"Missing default preference","DEFINITION");
            var effective=state.preferences().get(state.preferences().size()-1);
            if(!effective.enabled()) return deny(DISABLED,"Feature disabled",effective.source());
            // Recheck caller grants after the database read, too.
            if(!authorization.allows(request)) return deny(FORBIDDEN,"Caller scope revoked","AUTHORIZATION");
            return new Decision(ALLOWED,"Enabled",effective.source(),state);
        } catch(PolicyStore.InvalidConfiguration invalid) {
            return deny(INVALID_CONFIG,"Invalid persisted policy","CONTROL_PLANE");
        } catch(RuntimeException unavailable) {
            return deny(UNAVAILABLE,"Policy or authorization unavailable","CONTROL_PLANE");
        }
    }
    private Decision deny(Status status,String reason,String source) { return new Decision(status,reason,source,null); }
}
