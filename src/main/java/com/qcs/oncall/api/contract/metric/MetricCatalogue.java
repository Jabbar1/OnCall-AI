package com.qcs.oncall.api.contract.metric;

import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;

public final class MetricCatalogue {
    public enum Unit { REQUESTS_PER_WINDOW, MESSAGES, SECONDS }
    public enum Metric {
        HTTP_REQUESTS("mock-prometheus", "prometheus.requests.poll", Unit.REQUESTS_PER_WINDOW),
        HTTP_CLIENT_ERRORS("mock-prometheus", "prometheus.http-4xx.poll", Unit.REQUESTS_PER_WINDOW),
        HTTP_SERVER_ERRORS("mock-prometheus", "prometheus.http-5xx.poll", Unit.REQUESTS_PER_WINDOW),
        SQS_VISIBLE_MESSAGES("mock-sqs", "sqs.visible.poll", Unit.MESSAGES),
        SQS_OLDEST_MESSAGE_AGE("mock-sqs", "sqs.oldest-age.poll", Unit.SECONDS);

        private final String type;
        private final String operation;
        private final Unit unit;

        Metric(String type, String operation, Unit unit) {
            this.type = type;
            this.operation = operation;
            this.unit = unit;
        }

        public String operation() { return operation; }
        public Unit unit() { return unit; }
    }

    public static Set<String> operations(String type) {
        return Arrays.stream(Metric.values()).filter(metric -> metric.type.equals(type))
                .map(Metric::operation).collect(Collectors.toUnmodifiableSet());
    }

    private MetricCatalogue() {}
}
