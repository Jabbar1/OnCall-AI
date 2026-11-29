# ADR-007: Durable events
Status: proposed V1.1 baseline; implementation review pending

## Context
Duplicate/late signals

## Decision
Dedicated queue/outbox, dedup, leases, reconciliation

## Consequences/alternatives
No exactly-once Slack guarantee; no business queue receipt.
