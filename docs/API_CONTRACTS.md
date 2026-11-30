# API and event contracts
Base /api/v1; JSON, UTC ISO-8601, authenticated except health and signed ingress. Opaque IDs, pagination default 50/max 200. Error {code,message,requestId,fieldErrors}; no traces. GET 200, create 201, async 202, invalid 400, unauthenticated 401, forbidden 403, missing 404, conflict 409, limit 429, unavailable 503. Mutations use expectedRevision for optimistic concurrency; audit and scope every request. App web adapter delegates to core. Generate OpenAPI as implemented.

| Method/path | Contract | Milestone |
|---|---|---|
| GET/POST /environments | list/create key, enabled | M1 |
| GET/POST /profiles | key, defaults | M1 |
| PATCH /environments/{key} | enabled and expectedRevision | M1 |
| PATCH /profiles/{key} | defaults and expectedRevision | M1 |
| GET/POST /applications | serviceKey, environmentKey, profileKey, ownerTeam, enabled, mode | M1 |
| GET/PATCH /applications/{id} | update allowed fields, expectedRevision | M1 |
| GET /connector-types | descriptors, operation keys | M1 |
| GET/POST /connector-instances | instanceKey,typeKey,endpointRef,secretRef,enabled,config | M1 |
| PATCH /connector-instances/{id} | revision; no secret exposure | M1 |
| GET/POST /applications/{id}/bindings | bindingKey,instanceId,enabled,mapping | M1 |
| PATCH /applications/{id}/bindings/{bindingId} | update mapping/enablement, revision | M1 |
| POST /applications/{id}/bindings/{bindingId}/test | scoped minimal read | M1 |
| GET /applications/{id}/features | effective values, provenance, deny reasons | M1 |
| PUT /applications/{id}/features/{key} | enabled, config, expectedRevision | M1 |
| PUT /environments/{environment}/features/{key} | environment preference, expectedRevision | M1 |
| PUT /profiles/{profile}/features/{key} | profile preference, expectedRevision | M1 |
| PUT /settings/emergency-disable | enabled, expectedRevision | M1 |
| GET /audit | scoped paginated view | M1 |
| POST /events/slack | signed event/challenge, durable dedup | M3 |
| GET /incidents | applicationId, clientScope, afterId and limit | M3 |
| GET /investigations/{id} | event ID, applicationId and clientScope | M3 |
| GET /applications/{id}/health | source status and freshness | M4 |
| GET /applications/{id}/log-health | latest scoped synthetic log decision | M4 |
| GET/PUT /applications/{id}/bindings/{bindingId}/log-settings | periodic Splunk window settings and persisted checkpoint | M4 follow-up |
| GET /applications/{id}/bindings/{bindingId}/queue-metrics | scoped synthetic SQS visible count and oldest age | M4 |
| GET/POST /dependencies | scoped traversal and manual edge creation | M4 |
| POST /investigations | scoped app/window/trigger, async ID | M5 |
| POST /events/jenkins | approved authenticated callback | M6 |
| GET /applications/{id}/deployments | latest and preceding distinct mock ECS deployment | M6 |
| POST /applications/{id}/deployments | authenticated complete mock ECS snapshot | M6 |
| GET /applications/{id}/deployments/health | scoped pre/post HTTP windows | M6 |
| POST /incidents/{id}/acknowledge | authenticated actor, revision | M7 |
| POST /incidents/{id}/resolve | verified resolution/evidence, revision | M7 |
| POST /reports/{id}/run | authorized async execution | M7 |

Disable instead of deleting audit-linked config. Event required fields schemaVersion,eventId,sourceInstance,externalId,eventType,occurredAt,receivedAt,attributes. Resolve app/env from authorized mapping. The internal inbox requires an explicit application, environment and client scope. It rejects unknown applications before persistence and deduplicates on sourceInstance/externalId. Reject unsupported major versions and sanitize the event before calling the inbox. See examples/operational-event.json.

Feature example: PUT /api/v1/applications/42/features/grafana.poll?bindingId=7&clientScope=demo-client with {"enabled":false,"expectedRevision":3,"config":{}}. Return effectiveEnabled, revision, provenance, reason. Changing the application override affects its bindings and clients, subject to more specific preferences and deny gates. Query is independently enabled. Binding disable blocks both.

AI port is not a public endpoint. JSON schemas/examples define a language-neutral contract for future adapters; any remote transport requires ADR and auth. No public model tool execution endpoint.

## M1 local fixture

The credential maps to one configured administrator and an environment or
explicit global scope. Shared settings and audit require global scope. Lists
use `afterId` and `limit`, and application lists require `environmentKey`.
Mutation bodies are capped at 32 KiB. Updates use explicit boolean fields and
`expectedRevision`. Optional instance and feature config must be empty.
Instance secret references are unsupported in M1.

Environment preference writes require access to the target environment.
Profile preference writes require a global administrator because a profile
can be shared across environments. Both accept `enabled`, `expectedRevision`
and optional empty `config`. Both return the saved revision. The application
feature view reports the effective setting for a particular binding and client.

The feature view resolves effective configuration for an explicit
`bindingId` and `clientScope`. Connector tests require a `clientScope` in the
body and a separate operation grant for the registered metadata operation.
The test returns execution status and reason.

## M3 synthetic Slack intake

`POST /api/v1/events/slack` is opt-in in MOCK mode. It accepts JSON up to
32 KiB. The adapter verifies Slack v0 HMAC over the exact request bytes
and accepts request timestamps within five minutes of local time. A signed
URL verification request receives its bounded challenge. A fixture alert
must match `DLQ queue=<queue-key> count=<integer>` and an enabled database
route for the workspace, channel, bot and queue. That route supplies the
application, environment and client scope. The configured own bot is ignored.

Acknowledgments use HTTP 200 with ACCEPTED, DUPLICATE or IGNORED. The first
two responses follow durable inbox handling. The inbox deduplicates by
workspace, channel and message timestamp, including deliveries with
different callback IDs. Invalid signatures return 401 and database
unavailability returns 503. The raw Slack body and unknown fields are not stored.

The incident and investigation reads require the local admin credential and
an explicit `investigations.read` grant on the `investigations` scope for that
application, environment, and client. Incident rows report the time window and
occurrence count. Investigation details report complete or partial status,
the log search status, and structured evidence.

## M4 synthetic monitoring

`GET /api/v1/dependencies` takes `environment`, `clientScope`, `type`, `key`
and `direction`. It returns visits, edge provenance, and flags for reaching
a bound or encountering an unavailable read. `POST` takes the same
environment and client scope with a JSON body containing `source` and
`target` nodes. Nodes have a type and canonical key. Grant
`dependencies.read` or `dependencies.write` for each node with binding
`dependency-application`, `dependency-queue`, `dependency-database` or
`dependency-external-api` as appropriate. Created edges have manual provenance.

HTTP and log health require an explicit `bindingId` and `clientScope`.
Queue metrics require `clientScope` and use the binding from the path.
Each read checks its actual operation grant and effective policy.
Health returns the stored window start and the available decisions;
missing, stale and insufficient telemetry report UNKNOWN.

### Periodic Splunk checkpoints

The log settings route requires `clientScope` and an administrator with access
to the binding's application environment. GET returns the effective settings,
revision, next window and retry state. PUT validates the whole settings body
and rejects stale revisions with 409. For example:

```json
{
  "windowMinutes": 5,
  "lateDelaySeconds": 0,
  "retryDelaySeconds": 30,
  "maxRetries": 2,
  "catchUpWindows": 6,
  "expectedRevision": 0
}
```

Supported window lengths are 1, 2, 3, 4, 5, 6, 10, 12 and 15 minutes.
Late delay accepts 0–900 seconds. Retry delay accepts 30–900 seconds.
Max retries accepts 0–5 additional attempts. Catch-up accepts 1–24 windows.
Settings take effect without restart. Changing the length starts a checkpoint
for the new width, and baseline comparisons use only windows of that width.

## M5 mock investigation assistance

POST /api/v1/investigations/{id}/assist accepts applicationId, clientScope and
aiBinding, with optional logBinding for one approved scoped lookup. It uses
the investigation read grant and checks the effective ai.investigate policy.
The response reports completion mode and a validated version 1 result.
It takes no prompt body.

The signed Slack fixture supports the exact
`<@MENTION> investigation=<event-id>` command on a configured workspace,
channel, sender and mention route. A mock answer also requires a separate
reply grant and a matching thread binding. Logical message retries
deduplicate.

## M6 synthetic release correlation

The Jenkins fixture accepts applicationId and clientScope plus buildId,
image digest and full commit SHA in the body. The deployment fixture accepts
clientScope and a complete running-task snapshot, including an observation
ID, observed time, source EVENTBRIDGE or RECONCILE, and up to 100 task IDs
with immutable digests. The local bearer identity needs the matching
releases.record-build, releases.observe, or releases.read grant on the
releases scope. The emergency switch blocks new fixture ingestion.

Deployment reads report the latest recorded deployment and preceding
distinct digest set. An optional diffBinding needs a separately enabled
releases.diff feature on the mock GitHub binding. Unknown or mixed
versions suppress comparison. Health additionally requires bindingId
and effective grants for all three HTTP metrics in that client scope.

## M7 local operations

Incident lifecycle, escalation, acknowledgement and resolution take
applicationId and clientScope. Changes require expectedRevision. Resolve
also requires verifiedEventId from the same incident fingerprint and
window plus a controlled resolution code. The local actor needs the
corresponding incidents.read, incidents.acknowledge, incidents.escalate
or incidents.resolve grant on the incidents scope. Escalation is recorded
as an idempotent local intent only after the fixture SLA is overdue.
GET /api/v1/knowledge/verified-resolutions lists scope-filtered verified
resolution records.

POST /api/v1/reports configures one daily report per application and client.
The body provides zone, worker, enabled and optionally both replyBinding
and threadScope. GET /api/v1/reports reads the same scoped configuration.
PATCH /api/v1/reports/{id} toggles it with expectedRevision. POST
/api/v1/reports/{id}/run optionally takes day, a completed date in the
configured zone within the last year. The id identifies the schedule.
The response contains a run id, the saved report and its replay flag.
Use reports.configure, reports.read or reports.run on the reports scope.
