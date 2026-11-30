package com.qcs.oncall.app.config;

import com.qcs.oncall.app.scheduling.MockPollingScheduler;
import com.qcs.oncall.app.monitoring.HttpWindowRecorder;
import com.qcs.oncall.app.monitoring.LogWindowRecorder;
import com.qcs.oncall.app.monitoring.LogCheckpoints;
import com.qcs.oncall.core.investigation.ScopedLogSearch;
import com.qcs.oncall.api.contract.policy.DispatchAdmission;
import com.qcs.oncall.api.contract.policy.PolicyGate;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionOperations;
import com.qcs.oncall.app.security.MockOperationAuthorization;
import com.qcs.oncall.core.feature.PollingCoordinator;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "oncall.mock-polling.enabled", havingValue = "true")
@EnableScheduling
class MockPollingConfiguration {
    @Bean
    MockPollingScheduler mockPollingScheduler(PollingCoordinator coordinator, MockOperationAuthorization authorization,
            @Value("${oncall.mock-polling.actor}") String actor, HttpWindowRecorder windows, LogWindowRecorder logs) {
        return new MockPollingScheduler(coordinator, authorization, actor, windows, logs);
    }
    @Bean
    HttpWindowRecorder httpWindowRecorder(JdbcTemplate jdbc, ObjectMapper json, TransactionOperations transactions,
            DispatchAdmission admission, PolicyGate gate) {
        return new HttpWindowRecorder(jdbc, json, transactions, admission, gate, Clock.systemUTC());
    }
    @Bean
    LogWindowRecorder logWindowRecorder(JdbcTemplate jdbc, ObjectMapper json, TransactionOperations transactions,
            DispatchAdmission admission, ScopedLogSearch search, LogCheckpoints checkpoints, com.qcs.oncall.app.monitoring.MonitorSections monitors) {
        return new LogWindowRecorder(jdbc, json, transactions, admission, search, Clock.systemUTC(), checkpoints, monitors);
    }
}
