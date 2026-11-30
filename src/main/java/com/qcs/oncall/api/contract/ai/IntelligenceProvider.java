package com.qcs.oncall.api.contract.ai;

import com.qcs.oncall.api.contract.event.OperationalEvent;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;

/** Accepts scoped, sanitized inputs after authorization at the calling boundary. */
public interface IntelligenceProvider {
    InvestigationResult investigate(InvestigationContext context);

    record Evidence(String id, String summary, String source, Instant observedAt) {
        public Evidence {
            bounded(id, 128);
            bounded(summary, 1_024);
            bounded(source, 128);
            Objects.requireNonNull(observedAt, "Evidence observation time is required");
        }
    }

    record Budget(int maxToolCalls, int timeoutSeconds) {
        public Budget {
            if (maxToolCalls < 0 || maxToolCalls > 10 || timeoutSeconds < 1 || timeoutSeconds > 120) {
                throw new IllegalArgumentException("Invalid investigation budget");
            }
        }
    }

    record InvestigationContext(int schemaVersion, String investigationId, String applicationId, String environment,
            String clientScope, OperationalEvent event, List<Evidence> evidence,
            List<String> allowedOperations, Budget budget) {
        public InvestigationContext {
            version(schemaVersion);
            bounded(investigationId, 128);
            Objects.requireNonNull(event, "Investigation event is required");
            Objects.requireNonNull(budget, "Investigation budget is required");
            if (!event.applicationId().equals(applicationId) || !event.environment().equals(environment)
                    || !event.clientScope().equals(clientScope)) {
                throw new IllegalArgumentException("Investigation and event scopes differ");
            }
            evidence = limited(evidence, 50);
            var ids = new HashSet<String>();
            for (var entry : evidence) {
                if (!ids.add(entry.id())) throw new IllegalArgumentException("Duplicate evidence ID");
            }
            allowedOperations = limited(allowedOperations, 20);
            for (var operation : allowedOperations) {
                if (operation.length() > 128 || !operation.matches("[a-z][a-z0-9_-]*(\\.[a-z][a-z0-9_-]*)+")) {
                    throw new IllegalArgumentException("Invalid investigation operation");
                }
            }
        }
    }

    enum RootCauseStatus { UNKNOWN, SUSPECTED }
    enum Confidence { LOW, MEDIUM, HIGH }

    record Hypothesis(String description, List<String> evidenceIds, Confidence confidence) {
        public Hypothesis {
            bounded(description, 1_024);
            evidenceIds = limited(evidenceIds, 50);
            if (evidenceIds.isEmpty()) throw new IllegalArgumentException("Hypothesis requires evidence");
            evidenceIds.forEach(id -> bounded(id, 128));
            Objects.requireNonNull(confidence, "Hypothesis confidence is required");
        }
    }

    record InvestigationResult(int schemaVersion, String investigationId, String summary,
            RootCauseStatus rootCauseStatus, List<Hypothesis> hypotheses, List<String> alternatives,
            List<String> affectedApplications, List<String> missingEvidence, List<String> recommendedActions,
            boolean requiresHumanValidation) {
        public InvestigationResult {
            version(schemaVersion);
            bounded(investigationId, 128);
            bounded(summary, 2_048);
            Objects.requireNonNull(rootCauseStatus, "Root cause status is required");
            hypotheses = limited(hypotheses, 5);
            alternatives = strings(alternatives);
            affectedApplications = strings(affectedApplications);
            missingEvidence = strings(missingEvidence);
            recommendedActions = strings(recommendedActions);
            if (!requiresHumanValidation || rootCauseStatus == RootCauseStatus.SUSPECTED && hypotheses.isEmpty()) {
                throw new IllegalArgumentException("Invalid investigation conclusion");
            }
        }

        public void validateAgainst(InvestigationContext context) {
            if (!investigationId.equals(context.investigationId())
                    || affectedApplications.stream().anyMatch(id -> !id.equals(context.applicationId()))) {
                throw new IllegalArgumentException("Result outside authorized investigation scope");
            }
            var ids = new HashSet<String>();
            context.evidence().forEach(entry -> ids.add(entry.id()));
            for (var hypothesis : hypotheses) {
                if (!ids.containsAll(hypothesis.evidenceIds())) {
                    throw new IllegalArgumentException("Result references unknown evidence");
                }
            }
        }
    }

    private static List<String> strings(List<String> values) {
        var snapshot = limited(values, 20);
        snapshot.forEach(value -> bounded(value, 1_024));
        return snapshot;
    }

    private static <T> List<T> limited(List<T> values, int limit) {
        if (values == null || values.size() > limit) throw new IllegalArgumentException("Invalid investigation list size");
        return List.copyOf(values);
    }

    private static void bounded(String value, int maxLength) {
        if (value == null || value.isBlank() || value.length() > maxLength) {
            throw new IllegalArgumentException("Invalid investigation text");
        }
    }

    private static void version(int schemaVersion) {
        if (schemaVersion != 1) throw new IllegalArgumentException("Unsupported investigation schema version");
    }
}
