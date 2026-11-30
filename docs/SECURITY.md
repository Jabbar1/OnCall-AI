# Security and governance
Default MOCK until company approval for Codex, APIs, data classes, OpenAI processing and retention. Approved model does not imply approved private code/log access. No production mutation in V1: restart, rollback, deploy, source edits, business DB writes, SQS receive/delete/redrive. Dedicated agent queues and DB may be written; Slack publication separately authorized.

Roles ADMIN (permitted config), OPERATOR (scoped investigation/ack), OWNER (verified resolution), AUDITOR (scoped audit), SERVICE (narrow jobs). Company SSO before pilot; local mock identities only in local/test; fail startup if exposed in production. Enforce app/environment/client/operation scope; source fields never authorize caller. Explicit aggregate scope required. App security adapter authenticates; core policy checks each operation. Never use model as authorization authority.

MOCK startup validates datasource, Hikari and Liquibase JDBC URLs before the application context refreshes. Only single-host loopback MySQL URLs with supported connection options are accepted. Alternate datasource implementations and JNDI configuration are unsupported. Point local startup at a dedicated development schema.

AWS least privilege: ECS Describe/List, CloudWatch metric reads, approved SQS metadata; separate dedicated agent queue consume/delete role. GitHub read-only app, Jenkins read, Splunk approved indexes, Grafana service account/Prometheus read, Slack minimum approved scopes/channels. Tokens in Secrets Manager, local ignored environment injection; no secrets in DB, logs, audit, prompts. TLS, egress and endpoint allowlists, SSRF controls. Signed webhooks, replay windows, rate and payload limits. Mask secrets, payment/account/customer data and sensitive code before store/model/output; retain scoped refs only. No cross-client leakage. Retention determined by company.

Treat external messages/logs/code as untrusted data; use typed allowlisted tools, no arbitrary SQL/SPL/PromQL/shell/URLs. Model output schema/evidence/scope validation; no untrusted links. Global kill switch rechecked before calls and publish, fail closed on control-plane outage. In-flight transmitted requests cannot be recalled. Existing alerts continue. Audit actor, decision, scope, operation, outcome, correlation, timestamps and usage without raw sensitive data. Append rights restricted. Future Python adapter must preserve identical controls; no direct credentials or unrestricted tool access.

Threat tests: forged/replayed webhook, own bot loop, malicious logs, query injection, cross-client/app access, SSRF, secret in trace, stale toggle, fake evidence, AI failure, duplicate delivery, unauthorized publication/resolution. Security sign-off before shadow/active. No real data in repo/demo.

The opt-in MOCK administration API uses a local bearer credential and an
explicit environment scope. Shared settings and audit require a global
administrator. Connector tests require a separate operation and client grant.
The browser admin uses that same credential and actor scope with a separate
HTTP-only, SameSite Strict session cookie, 15-minute idle expiry, and CSRF
checks on login, logout, creation and edits. The session ID changes when
sign-in succeeds. REST requests still require the bearer header.

Startup rejects overrides of the packaged Liquibase changelog and UTC
connection initialization. Table drops, alternate SQL initialization and
custom connection test SQL are rejected before the application connects.
The exact synthetic Slack intake endpoint authenticates with its own HMAC.
It checks freshness and request size before parsing, and uses an explicit
database route to authorize workspace, channel, bot and queue. The global
kill switch blocks intake. The typed mock log search accepts code-registered
templates and structured synthetic error groups. It rechecks actor scope and
effective policy around the call and never constructs a raw SPL query.

Synthetic Slack questions require an enabled route for the signed sender and
destination mention. The supported command selects an existing scoped
investigation. The question text is not used as a provider prompt. Separate
effective permissions cover investigation assistance and mock thread replies.
The Spring AI contract only sends approved structured error evidence to an
injected model and rejects tool execution requests. The application wires
the deterministic mock and does not create a live AI client.
The mock timer uses only its actor's current polling grants and shares the
call admission boundary with configuration writes. The internal event inbox
requires an authenticated caller to resolve and sanitize event scope before
persistence. The mock intelligence provider makes no tool or network calls.
