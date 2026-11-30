# Test strategy and gates
JUnit, Mockito, Testcontainers MySQL, WireMock, ArchUnit, deterministic clock. No production access. Gradle check for unit/architecture; document and execute integration test task. Record actual commands, failures and skipped tests.

| ID | Acceptance |
|---|---|
| T01 | Clean wrapper build, one Gradle module with package boundaries, MySQL migration and mock startup |
| T02 | Two apps share instance; duplicate app/env and invalid mapping rejected |
| T03 | A Grafana poll off => zero new A calls, B continues; query independent; binding off blocks both |
| T04 | Global deny wins, stale cache/restart/concurrent edits cannot bypass; revision conflict and audit |
| T05 | Connector outage isolated; bounded retries; missing/disabled/unavailable not healthy |
| T06 | Slack signature/replay, approved bots accepted, own bot ignored, duplicate logical event once |
| T07 | Splunk query scope/caps, injection rejection, evidence sanitized, error fingerprint |
| T08 | Graph cycles/depth, client boundaries, dependency failure, inferred edge provenance |
| T09 | Seasonal baseline min sample, low traffic, missing telemetry, 4xx vs 5xx |
| T10 | AI provider port SDK-free, mock/adapter contract, structured output, fake evidence, injection, budget, fallback; JSON roundtrip, unknown major version rejected |
| T11 | ECS manual deployment, missed/duplicate reconcile, mixed versions, unknown digest prevents attribution |
| T12 | Report deterministic totals, timezone, dedup, partial inputs, Slack policy |
| T13 | Authorized ack/escalation/resolve, SLA, verified learning, no shadow escalation |
| T14 | Crash recovery, leases, outbox retry and ambiguous duplicate reconciliation |
| T15 | End-to-end replay and toggle demo, actual results recorded |

Gates: M1 T01–T05 mock portions, applicable T14; M2 T02–T04 UI; M3 T06/T07/T14 deterministic vertical slice; M4 T08/T09; M5 T10; M6 T11; M7 T12–T14; M8 all and security approval. Architecture tests enforce API-only dependencies for core/connectors/AI, no SDK imports in API/core, composition only in app. No separate frontend or Python runtime needed for tests.

RCA evaluation: 20–30 approved sanitized cases if available; hide verified outcome from model, compare top-1/top-3 hypotheses to engineer labels, measure unsupported claims, evidence precision, abstention, detection/investigation time, duplicate rate, manual effort. Include missing telemetry, unrelated simultaneous faults, ambiguous release, dependency outage and healthy controls. Report sample size and limits. Shadow before active; validate provider quota and SLA.

## Executable database suite
`./gradlew check` includes the mock startup guard tests. They exercise loopback
JDBC settings and confirm that the application rejects remote datasource,
Hikari and Liquibase targets before connecting. These tests require no MySQL
server or Docker.

`./gradlew clean check integrationTest bootJar` runs unit,
architecture and explicitly selected real MySQL tests. Integration tests are
JUnit-tagged `integration`, excluded from the ordinary test task, and fail if
Docker is unavailable. No H2 fallback or disabled-without-Docker skip is used.
The suite uses isolated Testcontainers databases with random disposable passwords;
it does not touch the Compose volume. It checks migration/restart, database
constraints, revision races, audit rollback, UTC with a non-UTC JVM, event/outbox
uniqueness and atomic DML rollback, checksum drift, and local HTTP health.
These are parts of T01/T04/T14, not full policy, worker or registry acceptance.

M1 coverage exercises the optional HTTP fixture against MySQL and verifies
authentication, environment scope, request size, audit actor, revision
conflicts, and connector test authorization. Policy tests assert shared
mock-instance isolation, in-flight admission ordering and global deny.
HTTP coverage also checks cross-environment denial, global-only profile
preference writes and revision conflicts for environment preferences.

The M2 application browser flow is exercised over HTTP against a running
Spring Boot app. It checks rendered templates, session sign-in and sign-out,
CSRF rejection, environment isolation, duplicate creates, unchecked
enablement fields and stale revision handling.
Connector browser coverage verifies shared instances, unsupported endpoints,
binding scope, separate metadata grants, disabled observations, feature
provenance and the configuration audit.

M5 uses a test ChatModel for Spring AI contract checks. It verifies the output
token cap, disabled internal tools, known evidence IDs, malformed responses,
and rejection of unapproved prompt input. Supervisor tests verify deadline,
tool budget, revocation and deterministic fallback. HTTP coverage checks
scoped mock assistance and signed Slack questions with deduplicated local
replies and global deny.

M3 runs real HTTP signed fixture delivery and the mock worker against pinned
MySQL. It covers authentication, stale signatures, routing, durable
acknowledgment, logical duplicates, bounded search, isolation, lease recovery,
dead letter and idempotent synthetic replies. Global deny suppresses intake
and reply, and an already accepted alert can retain partial findings.

M4 acceptance exercises a database-backed cyclic graph with per-node and
client grants, bounded traversal and partial failure. The scheduled synthetic
poller writes scoped HTTP and log windows. Tests cover 4xx/5xx separation,
seasonal comparability, insufficient telemetry, read isolation, scoped queue
metrics and the global kill switch.
Event tests cover atomic acceptance and rollback with duplicate detection.
Mock AI tests cover JSON round-trips, version rejection, and evidence and
application scope validation. The pinned Testcontainers suite remains the
canonical acceptance run. See PROGRESS.md for the native MySQL verification.

M6 covers immutable build replay and conflict, snapshot deduplication,
out-of-order events, reconciliation priority, mixed and unknown versions,
scope isolation, disabled diff access, and complete versus missing pre/post
health windows. The release fixtures use no live endpoints.

Monitor section coverage uses the signed-in admin screen to filter service
bindings, create a monitor and display a service with no recent result.
The scheduled database workflow checks two selected services and one
unselected service. It verifies scoped Slack and email outbox rows, channel
authorization, deduplication, direct settings edits, monitor window edits
and discarding an in-flight result after a window resize.

The local incident workspace is exercised over HTTP with a signed-in browser
session. The workflow covers the scoped inbox, fingerprint-filtered findings,
client isolation, independent evidence and acknowledgement grants, CSRF,
stale revisions and a single matching acknowledgement audit row.

The application admin workflow exercises creating and editing ownership
contacts, validation, stale revision handling, and omission of contact
values from audit snapshots. The incident detail workflow verifies that
responders can see ownership contacts for their authorized application.
