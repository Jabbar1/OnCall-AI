package com.qcs.oncall.api.contract.event;

/** Internal persistence boundary for authenticated, scoped and sanitized events. */
public interface EventInbox {
    enum Acceptance { ACCEPTED, DUPLICATE }

    /** Records the event and schedules its processing atomically. */
    Acceptance accept(OperationalEvent event);
}
