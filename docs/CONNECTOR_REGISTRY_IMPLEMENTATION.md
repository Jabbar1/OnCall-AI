# Mock connector registry (M1-05 increment)

The service composes a code-registered ConnectorType catalog with the core
ConnectorRegistry and a JDBC ConnectorRepository. Core depends only on API
contracts; concrete provider validation lives in connectors/mock. No dynamic
plugins, provider switch, HTTP client or live credentials are introduced.

Implemented configuration:
- Immutable type descriptors, schema versions and string operation keys.
- Duplicate code descriptors rejected during bean construction; persisted
  unknown/mismatched descriptors reject application startup.
- Reusable instance create/read and revision-checked enable/disable.
- Application-scoped binding create/read/update, immutable instance assignment,
  validated resource mappings and allowed operations, revision checks.
- Transactional audit for type-registration decisions, instances and bindings;
  rollback on audit failure. Duplicate keys and missing resources are explicit errors.
- Register operation feature definitions as disabled by default in the same
  transaction as instance creation. Existing incompatible definitions are not overwritten.

The only implementation is `mock-grafana`, schema 1, endpoint `mock://grafana`.
It exposes configuration for `grafana.poll`, `grafana.query`, `grafana.metadata`.
A binding requires exactly one `dashboardUid` (1–40 alphanumeric/underscore/dash
characters) and a subset of supported operations. No arbitrary query, URL, token
or extra mapping key is accepted. An empty operation set grants nothing.

A single instance can be bound to two applications (service+environment identity).
Each binding independently stores its enabled flag, mapping and operation set.
Instance configuration cannot be swapped through a binding update; create a new
binding if changing the instance. Configuration can be prepared while disabled;
this registry performs no connection tests or provider calls.

No HTTP/auth surface or execution dispatcher exists yet. Enabled configuration
is not authorization to execute: M1-06 must enforce the global/environment/app/
instance/binding/operation policy immediately before each call and at output.
In particular, this increment proves persisted binding isolation, not T03's
zero-call-after-disable behavior. That remains a future policy/dispatcher test.
Secret references/live endpoint configuration, connection tests, paginated
connector APIs and provider failure isolation remain subsequent work.

Tests cover duplicate descriptors/keys, immutable config, invalid endpoints and
mappings, unsupported operations, two apps sharing one instance, cross-app lookup
and update isolation, restart persistence, stale revision, audit rollback and
startup rejection on schema mismatch. See PROGRESS.md for executed evidence.
