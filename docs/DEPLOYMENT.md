# Deployment
Local installed MySQL by default (127.0.0.1:3306); optional Compose MySQL (127.0.0.1:3307). Run the single Boot process with ./gradlew bootRun or its main class; no Docker needed for normal startup. Mock mode remains the default. One Boot process, no live endpoints or separate Python/frontend service. CI Jenkins: wrapper build, unit/integration/architecture tests, dependency and secret scans, image build, record full SHA and immutable digest. Approved registry (ECR not confirmed). Manual ECS deploy remains unchanged. No agent-triggered deployment.

Pilot: dedicated ECS service/task role, private network where feasible, TLS, Secrets Manager, dedicated schema/RDS if approved, agent SQS and agent DLQ, filtered EventBridge ECS events, scoped credentials, approved Slack callback ingress and egress allowlists. Separate readiness/liveness; connector failure not necessarily process failure. Actuator/Micrometer + existing Grafana/Splunk: queue lag, event processing, dedup, stale config, connector health, investigations, model usage, reports and delivery failures. Unknown telemetry not healthy.

Runbook: emergency disable, verify no new calls, preserve audit, existing alerting independent. Inspect dedicated agent DLQ only; approved retry, reconcile ECS, restore after review. Backup/restore DB, review migrations and recovery plan. Scale after durable lease/outbox tests. Security sign-off before live mode.

## M8 offline rehearsal and shadow approval

Run the reproducible synthetic rehearsal with Java 21 and a running Docker
daemon. The fixtures use disposable MySQL 8.4.7 databases with their original
Testcontainers setup. The rehearsal does not send Slack messages, call live AI
or mutate any deployment.

For a macOS Docker Desktop installation with a per-user socket, configure
Testcontainers before the rehearsal:

```sh
export DOCKER_HOST="unix://$HOME/.docker/run/docker.sock"
export TESTCONTAINERS_DOCKER_SOCKET_OVERRIDE=/var/run/docker.sock
```

```sh
./gradlew --offline check integrationTest bootJar pilotReplay
python3 scripts/pilot-evidence.py
```

The [replay manifest](../examples/pilot/replay-cases.json) maps each scenario to
a test and its expected behavior. The evidence command reports actual XML
results, treats missing or skipped scenarios as incomplete and emits no test
payloads. XML output lives under `build/test-results/pilotReplay`. Per-case
durations measure local test execution. Establish an approved human baseline
and collect production-like timings before calculating investigation-time
savings or RCA accuracy.

For an approved evaluation, choose sanitized cases and keep verified outcomes
separate from the system inputs. Record when the alert was received, when
evidence first became available and when a human verified the outcome.
Compare like-for-like cases with and without assistance. Report top-1/top-3
agreement, unsupported claims and abstentions using the approved outcome
labels. Track duplicates and recovery failures separately.

### Approval gates for a shadow pilot

- Security and service owners approve an isolated environment, SSO roles,
  scoped identities, approved data categories, retention, and egress controls.
- Platform owners provide a dedicated agent queue, dead-letter queue, secret
  references, rollback owner, recovery procedure and intended load limits.
- Operations owners confirm read-only connector scopes, Slack publication
  authority, synthetic replay results, pilot measurements and exit criteria.
- The existing alert pipeline continues independently. A shadow pilot requires
  explicit authorization under its approved scope. Active mode has a separate
  sign-off and remains outside the application’s local MOCK profiles.

For a rehearsal failure, preserve redacted test evidence and use the mock
emergency switch to verify that new observations and publications stop.
Review leases, dead-letter state and configuration audit before retrying.
