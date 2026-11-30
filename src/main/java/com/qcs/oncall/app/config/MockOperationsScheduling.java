package com.qcs.oncall.app.config;

import com.qcs.oncall.app.operations.JdbcDailyReports;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "oncall.mock-operations.scheduling.enabled", havingValue = "true")
@EnableScheduling
class MockOperationsScheduling {
    private final JdbcDailyReports reports;

    MockOperationsScheduling(JdbcDailyReports reports) {
        this.reports = reports;
    }

    @Scheduled(initialDelay = 60_000, fixedDelay = 60_000)
    void runDailyReports() {
        reports.runDue();
    }
}
