package com.qcs.oncall.app.operations;

import com.qcs.oncall.api.contract.policy.ExecutionRequest;
import com.qcs.oncall.api.contract.policy.OperationAuthorization;
import com.qcs.oncall.api.contract.repository.ApplicationRepository;
import com.qcs.oncall.api.contract.repository.ApplicationRepository.Application;
import com.qcs.oncall.api.contract.repository.EnvironmentRepository;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
public final class OperationsAccess {
    public static final class Denied extends RuntimeException {
        public Denied() { super("Operation is unavailable for the requested scope"); }
    }

    private final ApplicationRepository applications;
    private final EnvironmentRepository environments;
    private final OperationAuthorization authorization;
    private final JdbcTemplate jdbc;

    OperationsAccess(ApplicationRepository applications, EnvironmentRepository environments,
                     OperationAuthorization authorization, JdbcTemplate jdbc) {
        this.applications = applications;
        this.environments = environments;
        this.authorization = authorization;
        this.jdbc = jdbc;
    }

    public Application require(long application, String client, String actor, String binding, String operation) {
        var app = applications.findById(application).orElseThrow(Denied::new);
        if (!app.enabled() || !"MOCK".equals(app.mode()) || environments.find(app.environmentKey())
                .filter(EnvironmentRepository.EnvironmentState::enabled).isEmpty()
                || !authorization.allows(new ExecutionRequest(app.serviceKey(),app.environmentKey(),binding,operation,actor,client))) {
            throw new Denied();
        }
        return app;
    }

    public boolean operational() {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT NOT EXISTS(SELECT 1 FROM global_settings WHERE setting_key='emergency-disable'
                    AND value_json <> CAST('false' AS JSON))
                """,Boolean.class));
    }
}
