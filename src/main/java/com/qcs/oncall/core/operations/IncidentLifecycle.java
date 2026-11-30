package com.qcs.oncall.core.operations;

import java.time.Instant;

public final class IncidentLifecycle {
    public enum State { OPEN, ACKNOWLEDGED, RESOLVED }
    public enum Action { ACKNOWLEDGE, ESCALATE, RESOLVE }
    public enum Resolution { DEPENDENCY_RECOVERED, CONFIGURATION_CORRECTED, FALSE_POSITIVE, OTHER_VERIFIED }
    public enum Sla { PENDING, ACKNOWLEDGED_ON_TIME, ACKNOWLEDGED_LATE, OVERDUE }

    public record Incident(State state, long revision, Instant acknowledgementDue, String acknowledgedBy,
            Instant acknowledgedAt, Instant escalatedAt, String verifiedBy, Long verifiedEventId,
            Resolution resolution, Instant resolvedAt) {
        public Sla sla(Instant now) {
            if (acknowledgedAt == null) return now.isBefore(acknowledgementDue) ? Sla.PENDING : Sla.OVERDUE;
            return acknowledgedAt.isAfter(acknowledgementDue) ? Sla.ACKNOWLEDGED_LATE : Sla.ACKNOWLEDGED_ON_TIME;
        }
    }

    public static final class Conflict extends RuntimeException {
        public Conflict() { super("Incident revision or transition changed"); }
    }

    public Incident apply(Incident current, Action action, long expectedRevision, String actor, Instant now,
                          Long verifiedEventId, Resolution resolution) {
        if (current.revision() != expectedRevision) throw new Conflict();
        long revision = expectedRevision + 1;
        return switch (action) {
            case ACKNOWLEDGE -> {
                if (current.state() != State.OPEN) throw new Conflict();
                yield new Incident(State.ACKNOWLEDGED,revision,current.acknowledgementDue(),actor,now,current.escalatedAt(),
                        null,null,null,null);
            }
            case ESCALATE -> {
                if (current.state() != State.OPEN || current.sla(now) != Sla.OVERDUE || current.escalatedAt() != null) {
                    throw new Conflict();
                }
                yield new Incident(State.OPEN,revision,current.acknowledgementDue(),null,null,now,null,null,null,null);
            }
            case RESOLVE -> {
                if (current.state() != State.ACKNOWLEDGED) throw new Conflict();
                if (verifiedEventId == null || verifiedEventId < 1 || resolution == null) {
                    throw new IllegalArgumentException("Verified evidence and resolution are required");
                }
                yield new Incident(State.RESOLVED,revision,current.acknowledgementDue(),current.acknowledgedBy(),
                        current.acknowledgedAt(),current.escalatedAt(),actor,verifiedEventId,resolution,now);
            }
        };
    }
}
