package com.qcs.oncall.app.config;

import com.qcs.oncall.api.contract.policy.*;
import com.qcs.oncall.api.contract.connector.ObservationProvider;
import com.qcs.oncall.app.persistence.JdbcPolicyStore;
import com.qcs.oncall.app.security.MockOperationAuthorization;
import com.qcs.oncall.app.security.MockDispatchAdmission;
import org.springframework.transaction.support.TransactionOperations;
import com.qcs.oncall.connectors.mock.MockGrafanaObserver;
import com.qcs.oncall.core.feature.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.util.List;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;

@Configuration(proxyBeanMethods=false)
public class PolicyConfiguration {
    @Bean MockDispatchAdmission mockDispatchAdmission() { return new MockDispatchAdmission(); }
    @Bean PolicyStore policyStore(JdbcTemplate jdbc,PlatformTransactionManager manager,ObjectMapper json,TransactionOperations mutations) {
        return new JdbcPolicyStore(jdbc,manager,json,Clock.systemUTC(),mutations);
    }
    @Bean MockOperationAuthorization operationAuthorization(MockDispatchAdmission admission) { return new MockOperationAuthorization(admission); }
    @Bean PolicyGate policyGate(PolicyStore store,MockOperationAuthorization authorization) { return new FeaturePolicy(store,authorization); }
    @Bean ObservationProvider mockGrafanaObserver() { return new MockGrafanaObserver(Clock.systemUTC()); }
    @Bean PolicyDispatcher policyDispatcher(PolicyGate gate,MockDispatchAdmission admission,List<ObservationProvider> providers) { return new PolicyDispatcher(gate,admission,providers,4); }
    @Bean PollingCoordinator pollingCoordinator(PolicyGate gate,PolicyDispatcher dispatcher) { return new PollingCoordinator(gate,dispatcher); }
}
