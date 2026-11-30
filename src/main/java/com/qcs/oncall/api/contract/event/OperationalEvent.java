package com.qcs.oncall.api.contract.event;

import java.time.Instant;
import java.util.Map;
import java.util.Objects;

/** Normalized event. Ingress must authenticate, resolve scope and sanitize attributes before construction. */
public record OperationalEvent(int schemaVersion, String eventId, String sourceInstance, String externalId,
        String eventType, String applicationId, String environment, Instant occurredAt, Instant receivedAt,
        String correlationId, String clientScope, Map<String, Object> attributes) {

    public OperationalEvent {
        if (schemaVersion != 1) throw new IllegalArgumentException("Unsupported event schema version");
        requireId(eventId, 128);
        requireId(sourceInstance, 128);
        requireId(externalId, 191);
        requireId(eventType, 128);
        requireId(applicationId, 128);
        requireId(environment, 64);
        requireId(clientScope, 64);
        if (correlationId != null) requireId(correlationId, 128);
        Objects.requireNonNull(occurredAt, "Event occurrence time is required");
        Objects.requireNonNull(receivedAt, "Event receipt time is required");
        if (attributes == null || attributes.size() > 32) throw new IllegalArgumentException("Invalid event attributes");
        attributes = Map.copyOf(attributes);
        for (var entry : attributes.entrySet()) {
            requireId(entry.getKey(), 64);
            var value = entry.getValue();
            if (!(value instanceof String string && string.length() <= 256)
                    && !(value instanceof Integer || value instanceof Long || value instanceof Boolean)) {
                throw new IllegalArgumentException("Only bounded scalar event attributes are supported");
            }
        }
    }

    private static void requireId(String value, int maxLength) {
        if (value == null || value.length() > maxLength || !value.matches("[A-Za-z0-9][A-Za-z0-9._:-]*")) {
            throw new IllegalArgumentException("Invalid event identifier");
        }
    }
}
