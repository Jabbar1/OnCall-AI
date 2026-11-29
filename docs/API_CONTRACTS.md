# API and event contracts
Base /api/v1; JSON, UTC ISO-8601, authenticated except health and signed ingress. Opaque IDs, pagination default 50/max 200. Error {code,message,requestId,fieldErrors}; no traces. GET 200, create 201, async 202, invalid 400, unauthenticated 401, forbidden 403, missing 404, conflict 409, limit 429, unavailable 503. Mutations use expectedRevision for optimistic concurrency; audit and scope every request. App web adapter delegates to core. Generate OpenAPI as implemented.

| Method/path | Contract | Milestone |
|---|---|---|
| GET/POST /environments | list/create key, enabled | M1 |
| GET/POST /profiles | key, defaults | M1 |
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
| PUT /settings/emergency-disable | enabled, expectedRevision | M1 |
| GET /audit | scoped paginated view | M1 |
| POST /events/slack | signed event/challenge, durable dedup | M3 |
| GET /incidents | scoped filters | M3 |
| GET /investigations/{id} | state, findings, evidence and gaps | M3 |
| GET /applications/{id}/health | source status and freshness | M4 |
| POST /investigations | scoped app/window/trigger, async ID | M5 |
| POST /events/jenkins | approved authenticated callback | M6 |
| GET /applications/{id}/deployments | ECS release history | M6 |
| POST /incidents/{id}/acknowledge | authenticated actor, revision | M7 |
| POST /incidents/{id}/resolve | verified resolution/evidence, revision | M7 |
| POST /reports/{id}/run | authorized async execution | M7 |

Admin environment/profile feature overrides use same service; finalize routes in M1. Disable instead of deleting audit-linked config. Event required fields schemaVersion,eventId,sourceInstance,externalId,eventType,occurredAt,receivedAt,attributes. Resolve app/env from authorized mapping; optional correlationId,clientScope,fingerprint,sourceRef. Dedup sourceInstance/externalId, quarantine unknown app. Reject unsupported major version; no raw secrets. See examples/operational-event.json.

Feature example: PUT /api/v1/applications/42/features/grafana.poll with {"enabled":false,"expectedRevision":3,"config":{}}. Return effectiveEnabled, revision, provenance, reason. No new polling for A, B unaffected. Query independently enabled; binding disable blocks both.

AI port is not a public endpoint. JSON schemas/examples define a language-neutral contract for future adapters; any remote transport requires ADR and auth. No public model tool execution endpoint.
