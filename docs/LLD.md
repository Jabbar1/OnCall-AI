# Low-level design V1.1
## Package layout in src/main/java/com/qcs/oncall
```
api: contract/{event,config,connector,policy,ai,repository}
core: registry, configuration, feature, event, workflow, dependency, anomaly, incident, reporting, knowledge, escalation
connectors: mock, slack, splunk, grafana, prometheus, aws, github, jenkins
ai: mock, provider, openai, tools, prompts, validation
app: boot, persistence, web, scheduling, security, config
```
No empty package for future implementation required. Java signatures are illustrative, not compiled:
```java
record AppKey(String serviceId, String environment) {}
record OperationContext(AppKey app, String actorId, String clientScope,
                        String investigationId, String correlationId) {}
interface PolicyGate { Decision authorize(OperationContext ctx, String bindingId, String operationKey); }
interface ConnectorRegistry { <T> T resolve(String bindingId, Class<T> port); }
interface WorkflowStep { String key(); StepResult execute(StepContext context); }
interface IntelligenceProvider { InvestigationResult investigate(InvestigationContext context); }
interface EvidenceStore { EvidenceId save(SanitizedEvidence evidence); }
```
Identity derived from authentication, not client payload; null client is not all clients. Aggregate scope explicit and authorized.

## Event sequence
1. Authenticate webhook; validate signature, timestamp, mapping and size. Persist normalized dedup key/event + outbox atomically before success ACK. Unknown app quarantined; no broad search.
2. Claim event via lease, recover expiry, retry transient failures with bounded jitter. Snapshot configuration version; recheck current policy every operation. Resolve workflow/step.
3. Deterministic M3 slice: Slack DLQ → app mapping → bounded Splunk search → fingerprint/group incident → sanitized evidence → mock thread reply. No LLM needed. Later add optional graph, metrics, AI and release steps.
4. Step results SUCCESS, SKIPPED_DISABLED, UNAVAILABLE, FAILED, INSUFFICIENT_EVIDENCE. Required failure yields PARTIAL/FAILED; optional failure disclosed. Evidence immutable IDs with source, time, scope and truncation.
5. Correlate strong trace/transaction/message IDs first, then fingerprint, time and graph; do not merge solely by time. Client scope isolation. Save investigation and notification intent transactionally. Recheck before publishing; ambiguous delivery reconciled where possible, not exactly once.

## State machines
Event RECEIVED → PROCESSING → PROCESSED/RETRY/DEAD_LETTER. Investigation QUEUED → RUNNING → COMPLETE/PARTIAL/FAILED/CANCELLED. Incident OPEN → INVESTIGATING → ACKNOWLEDGED → MITIGATED → RESOLVED; reopen audited, escalation orthogonal. RCA UNKNOWN/SUSPECTED/HUMAN_VERIFIED. Health HEALTHY/DEGRADED/CRITICAL/UNKNOWN/DISABLED; missing telemetry UNKNOWN.

## Config and concurrency
Optimistic revision locking; audit safe before/after; scheduler reconciles runtime settings and checks before dispatch/execution. Durable per-app/job/window leases for scale-out, source instance/external event ID unique, outbox idempotency key unique. UTC timestamps, explicit schedule timezone. No unbounded queues. In-flight remote call cannot be recalled; revoke suppresses further processing/publication.

## Dependencies and release
Directed source→dependency nodes for app/env, queue, DB, external API. Manual configured edges first; static inferred vs runtime observed vs owner verified recorded with provenance/time. Traverse both ways, visited set, proposed max depth 3/nodes 20, policy each hop. Weak IDs reduce confidence. ECS EventBridge and periodic reconciliation identify actual running image digests/task revisions and mixed versions. Jenkins maps full Git SHA to digest; fetch GitHub at deployed SHA. Mutable tag/build success not deployment proof. Unknown/ambiguous mapping prevents code-line attribution. Pre/post baseline compares comparable traffic; consider dependency and config causes.

## Monitoring and reports
Proposed 2–5min log, 1–5min metrics, 5min ECS reconcile, configurable to quotas. Overlap windows and dedup late logs. Minimum sample volume, seasonality, low traffic and no-data distinction. Reports use deterministic query/Java counts, optional AI narrative, unique report+scheduled UTC occurrence, partial status on missing required input. Policy severity and escalation independent of LLM.

## M1 execution boundaries

The single-process mock timer takes a bounded snapshot of its actor's polling
grants and reconciles those candidates against MySQL policy. Each call is
checked again at admission. An optional local fixture supplies initial grants.

The internal inbox writes the normalized event and one processing intent in
the existing outbox transaction. A duplicate returns DUPLICATE. An unknown
application is rejected before persistence. Worker lease, retry and
publication remain separate from this transaction.

## M3 synthetic ingress and log search

Slack request freshness and HMAC checks precede JSON parsing. An enabled
MySQL routing row determines application and client scope. Ingress takes
the mock admission lock through its route check and durable inbox
transaction. Global emergency disable suppresses event acceptance.

The mock log provider selects its registered template by operation key.
The typed request limits the window to 15 minutes and results to 50 groups.
Structured evidence consists of component, error code, count and observation
time. The service checks policy before and after provider invocation.
Fingerprints include version, environment, application, client, component
and error code. The worker groups matching fingerprints in fixed 15-minute
UTC windows and writes one investigation per event with structured evidence.

The opt-in worker claims one processing intent with a 30-second lease
and records its attempt. An expired lease can be reclaimed. Unavailable
searches and processing errors retry with a bounded delay and reach dead
letter after three attempts. Completion, group counts and the optional mock
reply commit atomically. The mock reply requires a separate effective
operation grant and configured workspace/channel match. Incomplete log
evidence produces a partial investigation. The worker never sends a network
message.

## M4 mock proactive monitoring

Manual graph edges are stored by environment and client, with transactional
configuration audit. Traversal checks each node and its configured scope,
visits both directions on request, and caps depth at three, total nodes at
twenty and adjacency scans at forty per node. Repeated nodes are skipped.
An unavailable branch returns the visits that could be read.

The synthetic HTTP and log monitor consumes the current polling grants.
It stores completed UTC windows keyed by application, binding and client.
Baselines use at least four matching samples from the last eight weeks.
HTTP compares separate 4xx and 5xx ratios at a minimum of 50 requests.
Periodic log counts compare the same five-minute seasonal slot. Incomplete
telemetry produces UNKNOWN, and a valid completed window is idempotent.
SQS fixtures expose only visible-message count and oldest-message age.

Before saving an HTTP window, the recorder checks each sample against the
policy snapshot under which it was collected. A mismatch is treated as
missing telemetry.

Periodic log polling keeps a MySQL checkpoint per application, binding and
client. The scheduler attempts one eligible completed window per scope per
tick. Its settings control the window length, a late-arrival delay, retry
delay and limit, and how far to catch up after downtime. It commits a finished
result and checkpoint together. Exhausted retries record UNKNOWN and advance.
A process failure before the database commit can repeat that read.
