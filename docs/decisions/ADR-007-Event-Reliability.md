# ADR-007: Durable events
Status: proposed V1.1 baseline; implementation review pending

## Context
Duplicate/late signals

## Decision
Dedicated queue/outbox, dedup, leases, reconciliation

## Consequences/alternatives
No exactly-once Slack guarantee; no business queue receipt.

## M3 synthetic intake

Authenticate the exact Slack request body before parsing. Match only the
synthetic message format and route by database-configured workspace, channel,
bot and queue. A stable digest of workspace, channel and message timestamp
identifies the logical message across callback retries. Commit the normalized
event and its processing intent in the existing inbox transaction before
acknowledgment. Ignore unmatched routes without retaining the original body.
The local worker claims the intent with a 30-second lease, records each
attempt and retries at most three times before dead letter. Evidence,
incident counts, mock reply and completion commit together. Mock replies
use an event-derived idempotency key. No external publisher is invoked.

The worker verifies the stored event matches the claimed application and
environment. It checks the current lease and attempt before starting a
connector call and again before completing or retrying the work.

The signed request format and freshness check follow Slack’s
[request verification documentation](https://docs.slack.dev/authentication/verifying-requests-from-slack/).
