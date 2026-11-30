# High-level design V1.1
```mermaid
flowchart TD
 Slack --> Ingress
 Splunk --> Collectors
 Grafana --> Collectors
 Prometheus --> Collectors
 ECS --> EventBridge --> AgentQueue
 Ingress --> AgentQueue
 Collectors --> AgentQueue
 AgentQueue --> Core
 Admin --> Core
 Core --> Policy
 Core --> Workflow
 Workflow --> Ports
 Ports --> Connectors
 Ports --> AIAdapter
 AIAdapter --> OpenAI
 Core --> MySQL
 Core --> Outbox --> Slack
```
Data flow, not compile-time dependencies. Dedicated agent queue in AWS; local mock transport initially. Existing alerts unchanged. Every external call and outbound intent policy-gated. Only sanitized evidence reaches model.

## One Gradle module, package boundaries
| Package under com.qcs.oncall | Owns | Allowed package dependencies |
|---|---|---|
| api | Pure contracts, IDs, events, DTOs, repository/policy/provider ports | none |
| core | Registry, feature resolution, workflows, incidents, graph, anomaly, reports, escalation, knowledge | api |
| connectors | Slack, Splunk, Grafana, Prometheus, AWS, GitHub, Jenkins, mocks | api |
| ai | IntelligenceProvider implementations, Spring AI, prompt/output validation | api |
| app | Boot composition, MySQL/Liquibase adapters, web/admin UI, scheduler, auth/audit adapters, configuration | all above |

Core business policy uses API ports. App security adapters enforce authenticated identity and scoped permissions; core decides effective operation enablement. App scheduler triggers core, never provider directly. Use ArchUnit for boundaries. The user-selected single Gradle module builds one executable JAR. ArchUnit enforces package boundaries. M1 includes the SDK-free intelligence port and deterministic mock. Spring AI integration is planned for M5. Extract Gradle modules only if subsequently justified and approved (ADR-014).

## Config and operation semantics
Global emergency deny > environment deny > disabled application > disabled instance > disabled binding > operation authorization > inherited preferences. Ordinary precedence global defaults < environment < profile < application < authorized client overrides. Client overrides cannot expand authorization. Separate `grafana.poll`, `grafana.query`, `grafana.metadata`, Prometheus operations, inbound events and publication. Poll off means no new polling, not necessarily no queries; full binding disable blocks all new calls. Recheck current policy at dispatch and output; discard results after revoke. Already transmitted remote calls cannot be recalled. Policy DB unavailable: fail closed for live operations. Direct DB reads initially; caching only if proven necessary and safe.

Modes: MOCK synthetic; SHADOW approved reads, test sink only; ACTIVE approved reads and authorized Slack outputs; MANUAL requires explicit authorized investigation, no autonomous jobs. Global deny always applies. Default MOCK.

## Reliability
Durable ingress before acknowledgment, at-least-once processing, persisted dedup, leases, outbox and bounded retries. Reconcile missed ECS events. One deployable; scale only after lease tests. Connector outages isolated. MySQL stores config/state/sanitized references, Splunk/Prometheus remain authoritative data sources.
