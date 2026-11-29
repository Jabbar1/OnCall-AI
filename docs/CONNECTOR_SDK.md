# Connector SDK V1.1
Connector type implements narrow provider ports; instance is configured endpoint/account; binding maps app/environment to allowed resources and operations. Register Spring beans in app composition; reject duplicate type IDs/schema mismatch. Core depends only on api, never concrete connector. Capability decides what to do, workflow decides sequence.
```java
interface ConnectorDescriptor {
 String typeKey();
 Set<String> operationKeys();
 ValidationResult validate(InstanceConfig instance, BindingConfig binding);
}
interface LogProvider { LogResult search(OperationContext ctx, ApprovedQueryRequest request); }
interface MetricProvider { MetricResult query(OperationContext ctx, MetricQueryRequest request); }
interface CodeProvider { CodeResult compare(OperationContext ctx, VersionComparison request); }
interface DeploymentProvider { DeploymentResult current(OperationContext ctx); }
interface QueueMetricProvider { QueueMetrics read(OperationContext ctx); }
interface NotificationProvider { DeliveryResult publish(OperationContext ctx, NotificationIntent intent); }
```
Illustrative signatures. Add narrow build/dashboard/inbound ports when needed. Policy-gated dispatcher resolves binding, validates scope, operation and query template; no direct AI adapter access. Connection test separately authorized, minimal read, no automatic test on disabled binding.

| Connector | Mapping and result | Boundary |
|---|---|---|
| Slack | workspace/channel IDs, trusted integration bot IDs; thread refs | signature, dedup, ignore own bot only, authorized output |
| Splunk | approved indexes/aliases/template/window; error groups/snippets | bounded search jobs, no arbitrary SPL |
| Grafana | dashboard UID, approved panels; metadata/results | separate metadata/poll/query flags; no writes |
| Prometheus | approved PromQL/labels/range/step; series/unit | independent enablement, scoped labels |
| AWS SQS/CloudWatch | queue ARN/region; approximate counts/age | no business queue ReceiveMessage/delete/redrive |
| ECS | account/cluster/service; tasks/digests | no UpdateService/RunTask |
| GitHub | approved repo/full SHA; diffs/snippets | read-only, size caps |
| Jenkins | approved job/build; metadata/log excerpt | no build trigger |

Normalize observedAt/sourceRef/status/truncation and errors DISABLED, UNAVAILABLE, FORBIDDEN, NO_DATA, LIMIT_EXCEEDED, INVALID_CONFIG. Per-instance timeout, rate/concurrency limit, circuit breaker, transient idempotent retry+jitter; honor Retry-After, no auth retries. TLS, allowlisted endpoints, safe URL paths/no arbitrary redirects. Sanitized evidence only.

New connector: implement port+descriptor, validate mapping/schema, register bean, document permissions, WireMock success/429/auth/timeout/malformed/limit tests, policy/redaction/no-call tests and example. New type needs deployment; new instance/app config only. No runtime JAR loading.
