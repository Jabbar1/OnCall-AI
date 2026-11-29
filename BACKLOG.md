# Detailed backlog V1.1
M1-01 layout/build updated; M1-02 local Compose implemented; M1-03 schema, environment and application adapters implemented; profile registration added (remaining registry features pending). See PROGRESS.md for executed verification. P0 mandatory unless marked P1. Test IDs in docs/TESTING.md. Work in order and stop at milestone boundaries.

| ID | Task | Acceptance |
|---|---|---|
| M1-01 | Implemented: versions, Gradle wrapper, one Gradle module with package boundaries | T01; pinned ADR |
| M1-02 | Implemented: Boot composition, mock mode, Compose MySQL | T01; no live network |
| M1-03 | Partial: Liquibase M1 schema, audited environment/application persistence and profile registration | T01/T04; constraints and restart |
| M1-04 | In progress: registry operations, profile defaults and bounded listings implemented; tests verified 2026-11-26; REST pending | T02 |
| M1-05 | In progress: mock descriptor/instance/binding registry, audited revisions and shared-instance tests; execution/API pending | T02; shared mock instance |
| M1-06 | Partial: feature resolution and mock authorization gate in workspace; verification pending | T03/T04 |
| M1-07 | Partial: explicit polling reconciliation and single-process mock dispatch ordered with policy commits; MySQL acceptance and scheduler integration pending | T03; no disabled calls |
| M1-08 | Event/outbox schema and ports | T14 applicable |
| M1-09 | REST/auth mock/audit and revisions | T02/T04 |
| M1-10 | IntelligenceProvider DTOs/mock; no live SDK | T01/T10 applicable |
| M1-11 | Failure isolation, architecture tests, docs | T01–T05 |
| M2-01 | Server-rendered application list/create/edit | T02 UI |
| M2-02 | Connector instance/binding and validation UI | T02/T05 |
| M2-03 | Feature toggle/provenance and audit UI | T03/T04 |
| M3-01 | Signed Slack ingress, parsing, dedup | T06 |
| M3-02 | Splunk templates and sanitized errors | T07 |
| M3-03 | Fingerprint and incident grouping | T07; client isolation |
| M3-04 | Evidence/investigation/outbox mock reply | T14 |
| M3-05 | Deterministic end-to-end DLQ demo | T06/T07; no AI |
| M4-01 | Manual dependency graph/traversal | T08 |
| M4-02 | Grafana metadata/Prometheus adapters | T03/T05 |
| M4-03 | Metric catalogue and baselines | T09 |
| M4-04 | Scheduled log/metric anomalies | T09 |
| M4-05 | SQS metrics and client scope | T08; no receive |
| M4-06 | Optional inferred/runtime discovery (P1) | T08 provenance |
| M5-01 | Spring AI OpenAI adapter, mock default | T10 |
| M5-02 | Bounded tool facade, schemas, prompt version | T10 |
| M5-03 | RCA validation/fallback, Slack Q&A | T10 |
| M6-01 | Jenkins metadata and GitHub diff | T11 |
| M6-02 | ECS events and reconciliation | T11 |
| M6-03 | Digest/SHA and mixed-version registry | T11 |
| M6-04 | Pre/post health and code RCA | T11 |
| M7-01 | Reports, scheduler, output | T12 |
| M7-02 | Lifecycle, ownership and escalation | T13 |
| M7-03 | Verified resolution and knowledge | T13 |
| M7-04 | Handover/configurable workflow (P1) | T12/T13 |
| M8-01 | Historical replay and RCA metrics | T15 |
| M8-02 | Security, SSO and scope | approval/threat tests |
| M8-03 | Approved shadow pilot and recovery | T14/T15 |
| M8-04 | Demo and measured business value | T15 |
| M8-05 | Active mode review (P1) | explicit sign-off |

Future separate ADR: Python adapter, new AI providers, advanced ML, new connector types, remediation, commercial multi-tenancy. No automatic production mutations in V1.
