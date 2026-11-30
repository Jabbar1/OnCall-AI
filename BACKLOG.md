# Detailed backlog V1.1
M1 foundation acceptance passed on the pinned Docker-backed MySQL 8.4 suite. See PROGRESS.md for verification. P0 mandatory unless marked P1. Test IDs in docs/TESTING.md. Work in order and stop at milestone boundaries.

| ID | Task | Acceptance |
|---|---|---|
| M1-01 | Implemented: versions, Gradle wrapper, one Gradle module with package boundaries | T01; pinned ADR |
| M1-02 | Implemented: Boot composition, mock mode, Compose MySQL | T01; no live network |
| M1-03 | Implemented: Liquibase M1 schema, audited environment/application persistence and profile registration | T01/T04; constraints and restart |
| M1-04 | Implemented: registry operations, profile defaults, bounded listings and opt-in local REST | T02 |
| M1-05 | Implemented: mock descriptor/instance/binding registry, audited revisions, shared-instance configuration and guarded metadata test | T02; shared mock instance |
| M1-06 | Implemented: fail-closed feature resolution and scoped mock authorization | T03/T04 |
| M1-07 | Implemented: opt-in mock scheduler and single-process dispatch ordered with policy commits | T03; no disabled calls |
| M1-08 | Implemented: schema and atomic inbox/outbox port | T14 applicable |
| M1-09 | Implemented: opt-in authenticated REST, bounded bodies, scoped access, application/environment/profile preferences, audit and revisions | T02/T04 |
| M1-10 | Implemented: versioned IntelligenceProvider DTOs and deterministic mock | T01/T10 applicable |
| M1-11 | Verified: failure isolation, architecture tests, documentation and pinned MySQL/Docker acceptance | T01–T05 |
| M2-01 | Implemented and verified: server-rendered application list/create/edit | T02 UI |
| M2-02 | Implemented and verified: connector instances, application bindings and validation UI | T02/T05 |
| M2-03 | Implemented and verified: application feature toggles, effective provenance and audit UI | T03/T04 |
| M2-04 | Application ownership form with team, on-call contact and shared email | Scoped admin form and incident detail |
| M3-01 | Implemented and verified: signed Slack fixture ingress, scoped routing and durable deduplication | T06 |
| M3-02 | Implemented and verified: bounded mock Splunk template and structured errors | T07 |
| M3-03 | Implemented and verified: scoped error fingerprints and 15-minute incident grouping | T07; client isolation |
| M3-04 | Implemented and verified: DLQ investigations, leases, bounded retry and separately authorized mock reply | T14 |
| M3-05 | Verified: synthetic end-to-end DLQ flow and authorized result APIs | T06/T07; no AI |
| M4-01 | Implemented and verified: audited manual dependency graph and bounded, scoped traversal | T08 |
| M4-02 | Verified: guarded mock Grafana metadata and synthetic Prometheus observations | T03/T05 |
| M4-03 | Implemented and verified: typed metrics and seasonal HTTP/log baselines | T09 |
| M4-04 | Implemented and verified: scheduled synthetic log and HTTP windows and scoped status APIs | T09 |
| M4-05 | Implemented and verified: synthetic SQS metrics and client scope | T08; no receive |
| M4-06 | Deferred optional inferred/runtime discovery (P1). Provenance survives traversal. | T08 provenance |
| M4-07 | Named monitor review: scoped per-service status, binding search and stale checkpoint protection | T09 and monitor scheduler regression |
| M5-01 | Verified: pinned Spring AI OpenAI adapter contract; deterministic mock wired by default | T10 |
| M5-02 | Verified: versioned evidence selection, scoped log tool, deadlines and bounded concurrency | T10 |
| M5-03 | Verified: deterministic partial fallback, scoped assistance and signed synthetic Slack Q&A | T10 |
| M6-01 | Verified: immutable Jenkins fixtures and gated synthetic GitHub diff | T11 |
| M6-02 | Verified: scoped ECS fixture events and reconciliation snapshots | T11 |
| M6-03 | Verified: digest/SHA registry, mixed-version and unknown attribution guards | T11 |
| M6-04 | Verified: scoped pre/post health and synthetic code comparison | T11 |
| M7-01 | Verified: local daily schedules, deterministic reports and gated mock output | T12 |
| M7-02 | Verified: scoped lifecycle, SLA, authority and local escalation | T13 |
| M7-03 | Verified: human resolution records tied to scoped incident evidence | T13 |
| M7-04 | Deferred optional handover/configurable workflow (P1) | T12/T13 |
| M7-05 | Browser incident workspace for scoped DLQ inbox, evidence and acknowledgement | T07/T13 |
| M7-06 | Planned: link proactive monitor elevations to incidents with evidence-backed grouping | Include unrelated simultaneous failures and per-service authorization |
| M8-01 | Synthetic replay verified; approved historical cases and RCA measurement pending | T15 |
| M8-02 | Local scope and startup guards verified; enterprise SSO and security sign-off pending | approval/threat tests |
| M8-03 | Offline recovery rehearsed; approved live shadow pilot pending | T14/T15 |
| M8-04 | Reproducible synthetic demo and evidence implemented; measured business value pending | T15 |
| M8-05 | Active mode review deferred (P1) | explicit sign-off |

Future separate ADR: Python adapter, new AI providers, advanced ML, new connector types, remediation, commercial multi-tenancy. No automatic production mutations in V1.
