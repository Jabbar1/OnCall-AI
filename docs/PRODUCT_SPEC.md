# Product specification V1.1
## Context
Internal management demo, then approved pilot for 10–30 Java microservices serving production clients. AWS ECS, Amazon SQS, Splunk Cloud with multiple indexes, Grafana/Prometheus, Slack DLQ/incidents/reports channels, GitHub, Jenkins builds and manual ECS deployments. Existing Grafana/Splunk alerts reach Slack; reuse them, do not replace. Gradle/MySQL and OpenAI confirmed. QCS Health Dashboard screenshot shows environment/service/client filters, RPS, HTTP error rate, P99 latency and log error rate; actual queries and units not verified. Other dashboard contents unknown.

## Users and goals
Operators receive evidence-backed investigations and acknowledge; owners verify root causes; administrators configure apps and connectors; leads receive escalations; auditors inspect scoped audit. Reduce repetitive reporting and investigation, proactively discover cross-service and client problems, correlate actual deployed code, learn verified resolutions.

| ID | Requirement | Milestone |
|---|---|---|
| FR01 | Multi-app/environment registry, owners, profiles and scope | M1 |
| FR02 | Shared connector instances and runtime feature toggles | M1 |
| FR03 | Lightweight admin UI, configuration and audit | M2 |
| FR04 | Signed Slack alerts, trusted monitoring bots, dedup, ignore own bot | M3 |
| FR05 | Scoped Splunk logs, error fingerprints and deterministic DLQ investigation | M3 |
| FR06 | Cross-service graph, upstream/downstream, queues/DB/external nodes | M4 |
| FR07 | Proactive errors/metrics, missing telemetry, client scope, optional Grafana/Prometheus | M4 |
| FR08 | Structured AI RCA, alternatives, evidence, abstention | M5 |
| FR09 | ECS deployment truth, Jenkins digest/build and Git SHA mapping | M6 |
| FR10 | Scheduled configurable reports, deterministic counts | M7 |
| FR11 | Incident grouping, authority, acknowledgement, escalation, human closure | M3/M7 |
| FR12 | Verified knowledge and feedback | M7 |
| FR13 | Authorized interactive Slack investigation | M5 |
| FR14 | Shift handover and platform health | M7 |
| FR15 | Replay, shadow pilot, management demo | M8 |

## Quality and scope
One deployable, config-only onboarding where telemetry exists, fault isolation, durable state, independent critical alerts, scoped evidence, bounded budgets, simple extension. Proposed pilot targets: 50% initial investigation effort reduction, 80% report effort reduction, 70% duplicate alerts reduction where reliably grouped; measure, not guarantee. Zero unauthorized actions; evaluate missed alerts. No automatic remediation, deploy, rollback, message replay, business DB write or private data export. Unknown causes and incomplete evidence explicitly labeled.

## Demo
Two synthetic linked apps: alert → mapped service → approved Splunk evidence → dependency check → optional metrics → AI hypothesis (M5) → actual release mapping (M6) → simulated Slack thread → validated resolution and report (M7). Toggle Grafana for one app, prove other unaffected. M3 demonstrates first deterministic vertical slice without waiting for AI. No deliberate production fault.
