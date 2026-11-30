package com.qcs.oncall.app.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.qcs.oncall.api.contract.policy.DispatchAdmission;
import com.qcs.oncall.api.contract.policy.PolicyGate;
import com.qcs.oncall.app.investigation.MockDlqWorker;
import com.qcs.oncall.core.investigation.ScopedLogSearch;
import java.time.Clock;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.support.TransactionOperations;

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "oncall.mock-dlq.enabled", havingValue = "true")
@EnableScheduling
class MockDlqConfiguration {
    @Bean
    MockDlqWorker mockDlqWorker(JdbcTemplate jdbc, TransactionOperations transactions, ObjectMapper json,
            ScopedLogSearch logs, PolicyGate gate, DispatchAdmission admission,
            @Value("${oncall.mock-dlq.actor}") String actor,
            @Value("${oncall.mock-dlq.log-binding}") String logBinding,
            @Value("${oncall.mock-dlq.reply-binding}") String replyBinding) {
        return new MockDlqWorker(jdbc, transactions, json, logs, gate, admission, Clock.systemUTC(),
                actor, logBinding, replyBinding);
    }

    @Bean
    DlqScheduler dlqScheduler(MockDlqWorker worker) {
        return new DlqScheduler(worker);
    }

    record DlqScheduler(MockDlqWorker worker) {
        @Scheduled(initialDelay = 5_000, fixedDelay = 5_000)
        public void investigate() {
            worker.tick();
        }
    }
}
