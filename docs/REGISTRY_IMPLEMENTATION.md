# Registry service increment
The single-module service now composes `ApplicationRegistry` (core) with
`ApplicationRepository` (pure API port) and `JdbcApplicationRepository` (adapter).
No Spring/JDBC/provider dependency is introduced into core or API.

Verified internal operations:
- Create/read/update a profile with immutable boolean defaults. Defaults must
  reference registered feature definitions; updates require expectedRevision.
  Profile-update verification passed on 2026-11-26 (see PROGRESS.md).
- Register an application by canonical service/environment keys, optional profile,
  owner team and enabled flag. New registrations always use MOCK mode.
- Read by service plus environment; no service-only cross-environment lookup.
- Update profile/owner/enabled using expectedRevision. Service/environment identity
  and mode cannot be changed through this operation. Disable rather than delete.

Missing environment/profile references and duplicate registration have explicit
errors. Database uniqueness and foreign keys remain the final race-safe guards.
Application/profile creation and application updates atomically append safe audit
metadata. Concurrent edits with the same revision permit only one commit.
An enabled record does not bypass environment, connector or future execution policy.

This is an internal service, not an authenticated REST API. Actor identifiers
must eventually come from authenticated ingress, never from untrusted request
payloads. Caller-scope authorization,
connector registries and REST endpoints remain subsequent work. No production
rows or live systems are touched by the tests; fixtures use isolated MySQL.

Verified cases: application identity across two environments, duplicate profiles
and applications, missing references without partial audit writes, persisted
changes after restart, concurrent revisions, audit-failure rollback and negative
input validation. See PROGRESS.md for actual commands/counts.

Latest increment adds ID-cursor listing with limits 1–200; application listing
requires an environment. Profile concurrency/rollback and pagination tests passed on the 2026-11-26
retry; the previous approval/spend-cap blocker is resolved.
