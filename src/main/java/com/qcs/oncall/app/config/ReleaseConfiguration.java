package com.qcs.oncall.app.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.qcs.oncall.api.contract.release.ReleaseEvidence.Store;
import com.qcs.oncall.app.persistence.JdbcReleaseStore;
import com.qcs.oncall.connectors.mock.MockGitDiff;
import com.qcs.oncall.connectors.mock.MockGithubReleaseType;
import com.qcs.oncall.core.release.ReleaseCorrelation;
import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionOperations;

@Configuration(proxyBeanMethods = false)
class ReleaseConfiguration {
    @Bean
    MockGithubReleaseType mockGithubReleaseType() {
        return new MockGithubReleaseType();
    }

    @Bean
    Store releaseStore(JdbcTemplate jdbc, TransactionOperations transactions, ObjectMapper json) {
        return new JdbcReleaseStore(jdbc,transactions,json,Clock.systemUTC());
    }

    @Bean
    ReleaseCorrelation releaseCorrelation(Store store) {
        return new ReleaseCorrelation(store,new MockGitDiff());
    }
}
