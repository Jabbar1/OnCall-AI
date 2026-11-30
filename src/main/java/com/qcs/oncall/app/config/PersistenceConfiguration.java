package com.qcs.oncall.app.config;

import com.qcs.oncall.api.contract.repository.EnvironmentRepository;
import com.qcs.oncall.app.security.MockDispatchAdmission;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionCallback;
import com.qcs.oncall.app.persistence.JdbcEnvironmentRepository;
import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Configuration(proxyBeanMethods = false)
public class PersistenceConfiguration {
    @Bean TransactionOperations policyMutationTransactions(PlatformTransactionManager manager,
            MockDispatchAdmission admission) {
        var transactions = new TransactionTemplate(manager);
        transactions.setTimeout(5);
        return new TransactionOperations() {
            @Override
            public <T> T execute(TransactionCallback<T> action) {
                return admission.run(() -> transactions.execute(action));
            }
        };
    }

    @Bean com.qcs.oncall.api.contract.repository.ApplicationRepository applicationRepository(
            JdbcTemplate jdbc, TransactionOperations mutations, com.fasterxml.jackson.databind.ObjectMapper json) {
        return new com.qcs.oncall.app.persistence.JdbcApplicationRepository(jdbc,
                mutations, Clock.systemUTC(), json);
    }
    @Bean com.qcs.oncall.core.registry.ApplicationRegistry applicationRegistry(
            com.qcs.oncall.api.contract.repository.ApplicationRepository repository) {
        return new com.qcs.oncall.core.registry.ApplicationRegistry(repository);
    }

    @Bean com.qcs.oncall.api.contract.event.EventInbox eventInbox(
            JdbcTemplate jdbc, TransactionOperations transactions, com.fasterxml.jackson.databind.ObjectMapper json) {
        return new com.qcs.oncall.app.persistence.JdbcEventInbox(jdbc, transactions, json, Clock.systemUTC());
    }

    @Bean com.qcs.oncall.app.persistence.JdbcDependencyGraph dependencyGraph(JdbcTemplate jdbc, TransactionOperations transactions) {
        return new com.qcs.oncall.app.persistence.JdbcDependencyGraph(jdbc, transactions, Clock.systemUTC());
    }

    @Bean EnvironmentRepository environmentRepository(JdbcTemplate jdbc, TransactionOperations mutations) {
        return new JdbcEnvironmentRepository(jdbc, mutations, Clock.systemUTC());
    }
}
