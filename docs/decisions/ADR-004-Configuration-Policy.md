# ADR-004: Runtime toggles
Status: proposed V1.1 baseline; implementation review pending

## Context
Grafana optional per application

## Decision
DB settings, per-operation flags, deny wins and recheck

## Consequences/alternatives
No stale cache bypass; transmitted requests cannot be recalled.

## M1 mock dispatch
One application instance orders synthetic observations, registry and feature
transactions, and mock grant changes through a shared admission lock. Dispatch
holds admission from the fresh policy check through observation and the result
check. A configuration write holds admission through transaction commit or
rollback. This makes a committed disable visible before the next observation
starts. A disable requested during an admitted observation waits for that
observation. Admission waits at most five seconds.

Dispatch and configuration mutations must start outside an existing database
transaction. This keeps writes from committing after admission is released and
prevents a waiting dispatcher from holding a connection while acquiring its
policy-read connection. Standalone gate reads still use a fresh snapshot.

The lock covers this process and the application-managed write paths.
Multi-instance execution and direct SQL editing while the application is running
are outside this guarantee. Live connectors need their own reviewed admission
and timeout semantics before enablement.
