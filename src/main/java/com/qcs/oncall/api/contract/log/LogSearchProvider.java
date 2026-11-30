package com.qcs.oncall.api.contract.log;

import com.qcs.oncall.api.contract.policy.ExecutionRequest;
import com.qcs.oncall.api.contract.policy.PolicyStore;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;

/** Executes code-registered templates in the scope already authorized by the policy gate. */
public interface LogSearchProvider {
    String typeKey();
    int schemaVersion();
    List<ErrorGroup> search(Search search, PolicyStore.Snapshot configuration);

    enum Template {
        DLQ_ERRORS("splunk.dlq-errors"),
        PERIODIC_ERRORS("splunk.errors.poll");

        private final String operation;

        Template(String operation) { this.operation = operation; }

        public String operation() { return operation; }
    }

    enum ErrorCode { DEPENDENCY_TIMEOUT, PROCESSING_REJECTED }

    record Search(ExecutionRequest execution, Template template, Instant from, Instant to, int limit) {
        private static final Duration MAX_WINDOW = Duration.ofMinutes(15);

        public Search {
            Objects.requireNonNull(execution);
            Objects.requireNonNull(template);
            Objects.requireNonNull(from);
            Objects.requireNonNull(to);
            if (!template.operation().equals(execution.operation()) || !from.isBefore(to)
                    || Duration.between(from, to).compareTo(MAX_WINDOW) > 0 || limit < 1 || limit > 50) {
                throw new IllegalArgumentException("Invalid bounded log search");
            }
        }
    }

    /** Structured evidence contains no raw messages, signatures, stack traces or query text. */
    record ErrorGroup(String component, ErrorCode code, int count, Instant lastSeen) {
        public ErrorGroup {
            if (component == null || !component.matches("[a-z][a-z0-9_-]{0,39}") || count < 1 || count > 1_000_000) {
                throw new IllegalArgumentException("Invalid structured error group");
            }
            Objects.requireNonNull(code);
            Objects.requireNonNull(lastSeen);
        }
    }
}
