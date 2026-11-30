package com.qcs.oncall.app.config;

import com.qcs.oncall.connectors.mock.MockMetricObserver;
import java.time.Clock;
import java.util.Map;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import static com.qcs.oncall.api.contract.metric.MetricCatalogue.Metric.*;

@Configuration(proxyBeanMethods = false)
class MockMetricConfiguration {
    @Bean
    MockMetricObserver mockPrometheusObserver() {
        return new MockMetricObserver("mock-prometheus", "mock://prometheus", "metricCatalog", Map.of(
                HTTP_REQUESTS.operation(), 100.0, HTTP_CLIENT_ERRORS.operation(), 2.0,
                HTTP_SERVER_ERRORS.operation(), 1.0), Clock.systemUTC());
    }

    @Bean
    MockMetricObserver mockSqsObserver() {
        return new MockMetricObserver("mock-sqs", "mock://sqs-metrics", "queueKey", Map.of(
                SQS_VISIBLE_MESSAGES.operation(), 12.0, SQS_OLDEST_MESSAGE_AGE.operation(), 60.0), Clock.systemUTC());
    }
}
