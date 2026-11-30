# Project progress
Baseline 2026-11-25. Initial build/startup implementation evidence appended below; full M1 acceptance pending.
| Milestone | Status | Evidence |
|---|---|---|
| M0 Design kit | Initial implementation review complete; human approval pending | docs/INITIAL_REVIEW.md |
| M1 Foundation | In progress: single-module user amendment, M1-02 complete, M1-03 partial | Liquibase M1 schema, audited environment adapter, Compose and integration tests; latest log below |
| M2 Admin portal | Not started | None |
| M3 Slack + Splunk | Not started | None |
| M4 Dependencies + proactive | Not started | None |
| M5 OpenAI | Not started | None |
| M6 Release + code | Not started | None |
| M7 Operations | Not started | None |
| M8 Pilot/demo | Not started | None |

## Work log template (append per increment)
Date / task ID / branch or commit / changed files / commands actually run / results incl. skipped / acceptance evidence / security impact / deviations / blockers / next step.

## Current blockers and assumptions
No original source repository or Git baseline was supplied. The only initial
input was the starter-kit ZIP. No live credentials or company version standards
were supplied; these do not block synthetic implementation. Java 21 is installed
and used. Docker engine 29.9.3 is available. Local MySQL migrations have now been exercised; no live connector calls have been made. The remaining M1 tasks are pending work, not blocked
by missing credentials.

## 2026-11-25 — first M1 increment
- Scope: M1-01 and startup portion of M1-02. No branch/commit: workspace is not
  a Git repository. Original ZIP retained; extraction used `unzip -n`.
- Files: root Gradle build/settings and verified wrapper; seven module build
  files; app entrypoint/config; security startup guard; unit, HTTP integration
  and ArchUnit tests; README/BACKLOG; INITIAL_REVIEW and ADR-010.
- Versions: Java 21.0.9, Gradle 8.14.3, Spring Boot 3.5.16; ArchUnit 1.4.1.
  Official compatibility references are in ADR-010.
- Environment checks: `java -version`; `gradle --version`; `docker --version`;
  `docker info --format '{{.ServerVersion}}'`. Sandbox initially denied Gradle
  cache and Docker socket access; authorized reruns succeeded.
- Wrapper bootstrap: installed Gradle 9.2.1 generated a temporary wrapper;
  wrapper regenerated with 8.14.3 and the official distribution SHA-256.
- Build command (with JAVA_HOME set to the installed Java 21):
  `./gradlew wrapper --gradle-version 8.14.3 --distribution-type bin --gradle-distribution-sha256-sum bd71102213493060956ec229d946beee57158dbd89d0e62b91bca0fa2c5f3531 clean check :oncall-app:bootJar`.
- Final result: BUILD SUCCESSFUL; 16 tests, zero failures/errors/skips.
  Thirteen guard cases, two application integration cases and one architecture
  case. The other five modules have no source/tests yet; NO-SOURCE is not
  evidence of their functional acceptance.
- Earlier failures: a factory refactor during the first build caused a stale
  main/test compile mismatch; clean rebuild resolved it. One test fixture tried
  to set a null MockEnvironment property and threw NPE; corrected to remove the
  property source and reran the full clean build successfully.
- HTTP integration starts a real local server on an ephemeral port, checks
  health=UP and env endpoint=404, then closes it. Production profile is rejected
  through the real main entrypoint. No service remains running from these tests.
- Artifact: `oncall-app/build/libs/oncall-app-0.1.0-SNAPSHOT.jar`.
- Security impact: mock/loopback startup only; no live adapters, identity,
  mutation routes, secrets or production access. Health is process health only.
- Deviations: database-free bootstrap is a deliberately limited first increment
  (ADR-010); T01 MySQL startup and T02–T05/T14 are not claimed. Architecture
  checks currently cover only implemented classes, with future module checks
  becoming effective when those classes exist.
- Not run: MySQL migration/restart, Testcontainers, policy toggles, registry/API
  authorization, outbox recovery; these implementations do not yet exist.
- Next: complete M1-02 Compose and M1-03 MySQL/Flyway schema/repositories with
  integration tests, then application/connector registries and runtime policy.

## 2026-11-25 — V1.1 review and Liquibase/MySQL increment
- User request: review/apply V1.1, use Liquibase instead of Flyway, implement
  Compose/MySQL, run integration tests, and update progress. No Git baseline.
- V1.1 review: docs/V11_REVIEW.md. Adopted five-module layout and updated design,
  prompts and examples while retaining historical implementation evidence.
  Former security source/tests moved into app/security; retired empty
  persistence/admin modules and old security directory preserved with pre-update
  documents at /private/tmp/qcs-pre-v11-ua0vpd7j. Both source ZIPs retained.
- ADR collision: original local build ADR renamed ADR-012; V1.1 ADR-010/011
  retained; ADR-013 records Liquibase, MySQL and consolidation decisions.
- Read-only neighboring-app review: malipo-rpps-gateway Gradle and XML Liquibase
  master conventions. No neighboring files changed or business schemas copied.
- Changed implementation: compose.yaml, local environment/run/smoke scripts,
  five-module settings/build dependencies, app datasource/Liquibase config,
  XML master + 12 SQL changesets, API environment repository port, app JDBC
  environment adapter/composition, moved startup guard, architecture/unit/MySQL
  integration tests. Other repository adapters remain future work.
- Dependency evidence: `./gradlew :oncall-app:dependencies --configuration runtimeClasspath`
  resolved Liquibase 4.31.1 and Connector/J 9.7.0 under pinned Boot 3.5.16.
  Compose/Testcontainers image pinned to mysql:8.4.7 (local-only compatibility
  baseline, not a statement that this is the latest production patch).
- Setup: `python3 scripts/init-local-env.py`; `docker compose up -d --wait mysql`.
  Generated ignored mode-0600 .env without printing credentials; MySQL became
  healthy on loopback port 3307 with a dedicated persistent volume/schema.
- First command: `./gradlew clean check :oncall-app:integrationTest :oncall-app:bootJar`
  (JAVA_HOME selected Java 21). Unit/architecture passed; integration 7/9 passed.
  Two fixture failures: MySQL CHECK error 3819 translated as UncategorizedSQLException,
  and CREATE TRIGGER required privileges unavailable to the schema user.
  Fixed CHECK assertions to verify MySQL error 3819; used a test-only audit CHECK
  constraint to induce an actual failed insert, with no elevated DB grants.
- Rerun: `./gradlew check :oncall-app:integrationTest :oncall-app:bootJar`
  BUILD SUCCESSFUL; 15 unit/architecture tests + 9 integration tests, no skips.
- Database evidence: 12 applied changesets/tables; restart does not reapply them;
  unique/FK/JSON/scope checks; exactly one concurrent revision update commits;
  failed audit insertion rolls back state; UTC DATETIME(6) under Pacific/Honolulu
  JVM; event/outbox duplicate prevention and atomic DML rollback; checksum drift
  rejects startup; HTTP health UP and non-exposed env endpoint=404.
- Compose smoke: built JAR reached HTTP health UP against the actual Compose
  database, then its temporary process was stopped. MySQL container restart
  and final verification results are appended below.
- Scope: M1-01 layout/build and M1-02 local startup/Compose complete. M1-03 schema
  and environment persistence implemented; other registry adapters pending.
  M1-08 has schema only; no worker, leases, ingress or outbox dispatch implemented.
  T01 startup/migration and parts of T04/T14 verified, not whole M1 gates.
- Security: localhost-only development DB, generated ignored credentials,
  dedicated schema user; no production/live APIs, AI, Slack or business queues.
  Environment port is internal; authorization must precede any future REST use.
  MySQL DDL is forward-only/nontransactional; rollback test covers DML, not DDL.
  Separate migration/runtime grants and remote TLS remain pilot work.
- Next: M1-04 profile/application registry adapters and validation, followed by
  connector registries and runtime policy. M1-10 AI port/mock remains pending.

### Final verification of this increment
- Strengthened the database test to fully close the first Spring application
  context before reopening it, and assert MySQL error code 3819 for CHECK failures.
  `./gradlew :oncall-app:integrationTest`: BUILD SUCCESSFUL (15 seconds), all
  9 integration tests passed. Latest XML reports: 15 unit/architecture + 9
  integration, zero failures/errors/skips.
- `docker compose restart mysql` and `docker compose up -d --wait mysql` succeeded.
  `python3 scripts/smoke-local.py` succeeded before and after the container restart.
  Final smoke log reports Liquibase Run: 0, Previously run: 12, Total: 12;
  HTTP health UP. Application process stopped by the smoke script.
- MySQL Compose remains running for local development; the named volume is retained.
  All Testcontainers databases were ephemeral; no live integrations were invoked.
- No remaining execution blocker for this increment. M1 remains incomplete as
  described above; no policy, full registry or worker acceptance is claimed.

## 2026-11-25 — single module and optional Compose
- Explicit user request supersedes the V1.1 five-module layout. Consolidated
  existing sources/resources/tests under root src; one build.gradle/settings.gradle
  and one executable JAR. Kept Java package boundaries and ArchUnit checks.
  Retired module directories preserved at /private/tmp/qcs-pre-single-module-6ovsnn9x.
- Normal entrypoints: `./gradlew bootRun`, OnCallApplication.main in the IDE,
  or `java -jar build/libs/qcs-oncall-ai-0.1.0-SNAPSHOT.jar`.
  No Docker/Compose/Python helper is required for ordinary startup with local MySQL.
- Added application-local.yml: default 127.0.0.1:3306/qcs_oncall; QCS_DB_URL,
  QCS_DB_USERNAME and QCS_DB_PASSWORD configurable. No password default.
  Existing local schema/user must be provisioned by the developer as documented.
- Optional Compose stays on 3307. scripts/run-compose.sh explicitly selects it
  and loads ignored .env; scripts/run-local.sh simply invokes root bootRun.
  Built-JAR smoke script accepts the same environment as normal startup and
  no longer implicitly loads Compose credentials.
- Updated README, AGENTS, backlog, HLD/LLD, testing, deployment, consistency review,
  M1 prompt and ADR-014. Original ZIPs/history retained; no unrelated app changes.
- Validation (Java 21): `./gradlew clean check integrationTest bootJar`:
  BUILD SUCCESSFUL, 15 unit/architecture + 9 real MySQL integration tests;
  zero failures/errors/skips. Database tests now pass through QCS_DB_* overrides,
  including clean schema, restart, revisions/audit, constraints and UTC cases.
- Normal root bootRun exercised through the optional Compose helper against the
  already-running local MySQL: started successfully on port 8080; curl health
  returned {"status":"UP"}. Liquibase reported 0 new / 12 previously applied,
  confirming preserved migration identity. Stopped this app with Ctrl-C afterward.
- No native MySQL installation/schema was created or modified on port 3306.
  Runtime TCP connection configuration was verified against local container MySQL;
  local installed MySQL uses the same JDBC configuration with a different URL.
- Security impact: no new exposed APIs, credentials committed, live connector
  calls or production changes. MOCK/loopback startup guards remain intact.
- No blocker for this refactor; M1-03 remains partial and registry/policy work
  is still pending. Next: profile/application registry and validation.
- Built-JAR smoke also passed using explicit local database environment variables:
  `python3 scripts/smoke-local.py` reported HTTP health UP from the root
  build/libs/qcs-oncall-ai-0.1.0-SNAPSHOT.jar and stopped its temporary process.

## 2026-11-25 — local file startup and registry service development
- Configured application-local.yml to import optional:file:./local-secrets/database.properties.
  local-secrets/ was already ignored. Created a mode-0600 file using the existing
  local Compose database credentials without printing them. This workspace uses
  port 3307; installed MySQL can be selected by editing this ignored file. No
  native MySQL passwords were guessed or changed. Added a nonsecret copy template.
- IntelliJ setup: JDK 21, OnCallApplication main, project-root working directory,
  no database environment variables or active-profile arguments. Updated README
  and ADR-014. Local secrets are outside packaged resources and absent from JAR.
- On the user's request to start service development, implemented the next M1-04
  increment: ApplicationRegistry business validation, pure repository contract,
  JDBC application/profile adapter and composition. Profile create/read; application
  create, service+environment lookup and revision-checked profile/owner/enablement
  updates. New applications are MOCK. Mutations and safe audit are transactional.
- Added 2 registry unit tests and 4 real MySQL tests covering scoped identity,
  duplicates, missing references, restart, concurrent edits and audit rollback.
  No HTTP endpoints added ahead of authentication/scoped authorization work.
- `./gradlew check integrationTest bootJar` with Java 21: BUILD SUCCESSFUL in
  17 seconds; 17 unit/architecture tests and 13 integration tests passed, zero
  failures/errors/skips. Earlier local-file-only build also passed all prior 24 tests.
- Validation checked JAR entries: no local-secrets, .env or database.properties
  packaged. Confirmed ignored file mode 0600; no credentials printed.
- Scope remains incremental: M1-04 partial; profile updates/defaults, list APIs,
  caller authorization and connector/policy services remain pending. Next is
  completing registry operations before authenticated REST onboarding.
- No-environment-variable startup smoke passed: cleared QCS_DB_*,
  SPRING_DATASOURCE_* and SPRING_APPLICATION_JSON from the launched process;
  scripts/smoke-local.py started the built JAR, observed health UP, and stopped it.
  Only the ignored file supplied the local database connection and password.

## 2026-11-25 — registry completion increment (verification blocked)
- Implemented revision-checked profile-default creation/update and immutable
  profile snapshots. Feature keys must be registered in feature_definitions;
  validation and audited mutations run in one database transaction.
- Added bounded keyset listing (1–200 rows) for environments/profiles and
  environment-scoped applications, ordered by ID. No public endpoints added.
- Added 2 unit tests and 4 MySQL integration tests for input bounds, immutable
  defaults, registration validation/restart, scoped pagination, audit rollback
  and concurrent profile updates. These new tests have NOT been executed.
- Attempted `./gradlew check integrationTest bootJar` with Java 21. The command
  was not executed: automatic approval review failed because the workspace owner
  spend cap was reached. This was a review failure, not a finding of unsafe code.
  Do not treat earlier passing tests as validation of this increment.
- Next action: workspace owner resolves the spend cap, then run the command above,
  fix any failures and review results before advancing to connector registries.

## 2026-11-26 — resumed verification
- Read AGENTS and current design/backlog; git status still reports no repository.
- Retried `./gradlew check integrationTest bootJar` with Java 21: BUILD SUCCESSFUL
  in 18 seconds. Prior approval/spend-cap blocker no longer prevents execution.
  All 36 tests passed (19 unit/architecture, 17 MySQL integration), no skips.
- Registry defaults, immutable snapshots, bounded/environment-scoped pagination,
  concurrency, rollback and restart tests are now verified. Starting M1-05 mock
  connector type/instance/binding registry; no live calls or public REST yet.

## 2026-11-26 — M1-05 mock connector registry
- Added API ConnectorType descriptors and ConnectorRepository contracts, core
  ConnectorRegistry, MockGrafanaType validation, JDBC persistence and app wiring.
  Startup validates persisted descriptors against code registration; duplicate
  code descriptors and incompatible persisted schema versions fail explicitly.
- Instances are shared configuration; bindings belong to an application scoped
  by service/environment. Create/read and revision-checked enablement/mapping/
  operation updates are persisted with transactional safe audit. Type/feature
  registration is atomic with instance creation and never overwrites mismatches.
- Mock-only endpoint mock://grafana; only dashboardUid mappings and declared
  grafana.poll/query/metadata operation keys accepted. No network execution,
  testConnection, real credentials, public REST or live SDK added.
- Added 5 unit tests and 4 MySQL integration tests for descriptors/immutability,
  rejected URLs/mappings/operations, shared-instance independent bindings,
  cross-app isolation, duplicate/stale revisions, audit rollback, restart and
  schema mismatch startup rejection. Architecture tests cover the new packages.
- `./gradlew check integrationTest bootJar` (Java 21): BUILD SUCCESSFUL in 20s.
  Final XML totals: 24 unit/architecture + 21 MySQL integration tests = 45;
  zero failures, errors or skips. Executable JAR built successfully.
- Updated README, BACKLOG, REGISTRY_IMPLEMENTATION and added
  docs/CONNECTOR_REGISTRY_IMPLEMENTATION.md. Source directory is still not a
  Git repository, so no branch/commit or diff evidence is claimed.
- Scope/limitations: M1-05 internal mock configuration is implemented and tested;
  full milestone is not complete. Binding disable persistence/isolation is proven,
  not the T03 no-new-calls guarantee (there is no provider dispatcher yet).
  Connector list/REST/connection-test endpoints and live mapping types remain pending.
- Next: M1-06 feature resolution and fail-closed policy gate, then M1-07
  reconciliation and dispatch tests proving no calls after disable and no fallback
  provider bypass. Stay within M1; no deployment/push or live integration.
- Updated JAR smoke: `python3 scripts/smoke-local.py` with Java 21 reached HTTP
  health UP using local configuration; the temporary application process was
  stopped by the script. Existing local MySQL remains available.

## 2026-11-29 — M1 MOCK database startup hardening
- Continued from the local implementation and the shared V1.1 discussion.
  The later local decisions in ADR-013/014 keep Liquibase and one Gradle module.
  No Git metadata was present for branch or commit evidence.
- The startup initializer validates Spring's bound datasource, Hikari and
  Liquibase JDBC URLs before context refresh. It accepts single-host loopback
  MySQL with the documented options and rejects alternate datasource routing.
  Rejection messages identify the offending property without printing its URL.
- Initial `./gradlew check` reached the pinned wrapper after downloading into
  a temporary Gradle cache, then failed because Java 21 was absent. With the
  temporary Microsoft JDK 21.0.13.1 toolchain, `./gradlew check bootJar`
  completed successfully. XML reports show 48 tests, zero failures, errors or
  skips. The three startup tests cover remote overrides through the normal
  Spring application initializer. The guard tests cover accepted local URLs
  and rejected alternate datasource settings.
- The Docker-backed MySQL `integrationTest` suite and local database smoke
  were not run. Docker was unavailable, and this increment did not start or
  migrate a database. No live connector, AI or publication was invoked.
- M1 remains in progress. The current internal mock policy and polling code
  predates this increment. Next, coordinate committed revocation with call
  admission and verify concurrent dispatch and policy reads for T03/T04.

## 2026-11-29 — M1-07 mock dispatch and policy commit ordering
- Added a shared admission boundary for synthetic dispatch, application-managed
  configuration transactions, and mock grant changes. It covers policy check,
  observation and result check on dispatch, and transaction completion on writes.
  A committed disable is visible to the next dispatch. A pending change can wait
  for an admitted synthetic call, with a five-second admission timeout.
- Dispatch and config writes reject ambient database transactions to preserve
  commit ordering and avoid consuming another pool connection while holding
  one. Standalone policy checks still read fresh configuration. See ADR-004
  for single-process scope and the direct SQL and live connector limitations.
- `./gradlew --offline check bootJar` on Java 21 passed after rerunning outside
  the sandbox, which denied Gradle's local lock socket. Final XML reports show
  51 tests, zero failures, errors or skips. Concurrent tests verified grant
  revocation cannot interleave between policy check and provider invocation,
  and admission remains held until a configuration commit returns. An ambient
  transaction regression test verified rejection before another transaction starts.
- Docker-backed MySQL integration and local startup smoke were not run. The
  workspace has no Git metadata. No live calls, deployments, or database
  migrations were performed. M1 remains open. Next verify T03/T04 with MySQL and
  wire the polling scheduler to the guarded dispatcher.

## 2026-11-29 — M1 local foundation completion and verification
- Wired the opt-in 30-second mock timer to bounded, explicit polling grants,
  fresh policy reconciliation and guarded dispatch. Added MySQL regression
  coverage for a committed disable, a concurrent admitted call, shared-instance
  isolation, independent query enablement and global deny.
- Fixed connector type registration audit so an additional instance records
  its own creation without duplicating the type registration event.
- Added opt-in bearer-authenticated local administration with explicit
  environment/global scope, bounded request bodies and pagination, registry
  CRUD, application feature revisions, emergency disable, scoped metadata tests
  and global audit reads. The caller's configured identity supplies the audit actor.
- Added a versioned normalized event and inbox port. The JDBC adapter writes
  the event and processing intent atomically, deduplicates by source and
  external ID and rejects unknown application scope. Durable worker leases
  and retry execution are later work.
- Added versioned investigation DTOs and a deterministic mock intelligence
  provider with scope, version and evidence validation. No tools or model calls.
- Java 21: `./gradlew --offline check bootJar` passed with 54 tests and an
  executable JAR. `./gradlew --offline integrationTest` stopped during suite
  initialization because Testcontainers could not find Docker. None of its
  pinned MySQL 8.4 test bodies ran.
- Ran `./gradlew --offline check integrationTest bootJar` in a temporary
  verification copy with only the Testcontainers fixtures pointed at isolated
  loopback MySQL 9.7 schemas. All 54 unit/architecture and 36 integration tests
  passed with no errors or skips. Built-JAR smoke with
  `python3 scripts/smoke-local.py` returned HTTP health UP against a separate
  disposable schema. The MySQL and application processes were stopped.
- The earlier native integration attempt surfaced a collation mismatch in the
  new audit assertion and an existing fault-injection CHECK that rejected its
  setup row. The audit assertion now uses a string ID parameter. The CHECK
  rejects the attempted revision while preserving valid setup.
- The normal profiles still enforce MOCK and loopback. REST and the timer are
  disabled by default. The local timer and admission guarantee are
  single-process. Public event ingress, live integrations, SSO and production
  access were outside this increment. No push, deploy or work against a
  business database. Keep M1 open until the pinned MySQL 8.4 acceptance run.

## 2026-11-29 — M1 inherited preference REST endpoints
- Added revision-checked environment and profile preference updates to the local
  admin API. Environment access is scoped to the configured administrator.
  Profile updates require global scope because applications in multiple
  environments can share a profile. Both use the existing audited policy store
  and its dispatch admission boundary.
- HTTP tests verify cross-environment and profile authorization, stale
  revisions, missing profiles, application override precedence and the audit
  record for a global profile update. Updated the REST contract and backlog.
- Java 21: `./gradlew --offline check bootJar` passed 54 tests and rebuilt the
  executable JAR. The temporary native MySQL 9.7 fixture passed all 37
  integration tests using `./gradlew --offline check integrationTest bootJar`.
  The built-JAR smoke script returned health UP. No failures, errors or skips
  in the native runs. The disposable database and app were stopped.
- Docker is still unavailable in this workspace. The pinned MySQL 8.4 suite
  was not rerun in this increment and remains the M1 sign-off gate. M2 starts
  with the server-rendered application list, create and edit flow.

## 2026-11-29 — Native development toolchain and pinned M1 acceptance
- Installed Microsoft OpenJDK 21.0.13.1 in the macOS user JavaVirtualMachines
  directory and signed Docker Desktop 4.100.1 in Applications. Verified
  Docker Engine 29.9.3 and Compose v5.7.1. Existing Python, MySQL and the
  repository's Gradle wrapper were already available.
- With the installed Java 21, `./gradlew --offline --rerun-tasks check bootJar`
  passed 54 unit/architecture tests and rebuilt the executable JAR.
- With Docker Desktop's user socket selected via DOCKER_HOST and
  TESTCONTAINERS_DOCKER_SOCKET_OVERRIDE pointing to /var/run/docker.sock
  inside the Docker VM, `./gradlew --offline check integrationTest bootJar`
  passed all 37 integration tests on pinned mysql:8.4.7. No failures, errors
  or skips. This ran the repository's original Testcontainers fixtures.
- M1 MOCK acceptance is complete. M2 begins with the server-rendered
  application list, create and edit flow. No deployment or business database
  changes were made.

## 2026-11-29 — M2-01 application administration
- Added the opt-in Thymeleaf browser flow at /admin for listing, creating and
  editing applications. It uses the existing environment scope, application
  registry, audited writes and optimistic revisions. Shared CSS is served
  locally. Connector, feature and audit pages remain M2-02 and M2-03.
- Local credentials are shared with REST. Browser authentication uses a rotated
  session ID, HTTP-only SameSite Strict cookie, 15-minute idle expiry, and
  CSRF protection. REST retains bearer authentication. Updated ADR-011 to
  record the Spring Boot-managed Thymeleaf and local stylesheet choice.
- The new browser-flow test caught two defects. Form saves now send 303 See
  Other and missing checkbox values map to disabled. The final original
  Testcontainers run on Docker Desktop with mysql:8.4.7 passed
  `./gradlew --offline check integrationTest bootJar` on Java 21. XML totals
  were 54 unit/architecture and 38 integration tests with zero failures,
  errors or skips. Rebuilt the executable JAR.
- No live calls, deployment or business database access. Next M2 increment
  is connector instance and binding management.

## 2026-11-29 — M2 connector, feature and audit acceptance
- Added browser pages to create and enable shared mock connector instances,
  manage application bindings and run separately authorized connection tests.
  Application feature forms show the effective decision and provenance for an
  explicit binding and client scope. Global administrators can browse the
  paginated audit with escaped details. The browser and REST paths reuse the
  same scoped policy inspection, connector test and audit queries.
- HTTP regression coverage verifies shared-instance binding isolation, an
  unsupported endpoint, scope and CSRF rejection, stale revisions, independent
  poll/query preferences, global-deny provenance, scoped metadata grants,
  disabled calls, and audit visibility.
- Java 21 with the original Docker-backed mysql:8.4.7 fixtures:
  `./gradlew --offline check integrationTest bootJar` passed in 1m 27s.
  XML reports record 54 unit/architecture and 39 integration tests, with no
  failures, errors or skips. The JAR was rebuilt. No live integrations,
  deployment, or business database access.
- M2 local MOCK acceptance is complete. The next milestone is M3 signed Slack
  ingress, approved Splunk query templates and a deterministic synthetic DLQ
  investigation. M4 through M8 remain in the backlog.

## 2026-11-29 — M3 deterministic synthetic DLQ investigation
- Added opt-in signed Slack intake with raw-body HMAC, five-minute freshness,
  bounded bodies, database authorization and global deny. It ignores own-bot,
  unsupported and unmatched fixture events. The event inbox atomically records
  a normalized event and processing intent before acknowledgment. Slack retries
  deduplicate by workspace, channel and message timestamp.
- Added the bounded mock Splunk DLQ template, structured error evidence and
  scope-aware fingerprints. Added the opt-in worker with persisted leases,
  bounded retry and dead letter, UTC incident grouping, complete or partial
  findings, and a separately authorized local mock thread reply.
- Added scoped incident and investigation reads. The browser binding form accepts
  the mock connector mapping key and value. Shared features and actor checks
  continue to apply. The existing M1 migration files remain unchanged and
  the M3 route table and result tables are forward-only changes.
- The final `./gradlew --offline check integrationTest bootJar` run on Java 21
  and pinned Docker MySQL 8.4.7 passed 54 unit/architecture tests and 41
  integration tests, with zero failures, errors or skips. It rebuilt the JAR.
  The M3 acceptance path covers authorization, durable acknowledgment and
  rollback, lease recovery, dead-letter exhaustion, grouping, mock reply
  deduplication and direct scoped result reads. A test-only shared emergency
  revision conflict found during development was fixed by isolating fixture state.
- M3 MOCK acceptance is complete. No live Slack, Splunk, SQS or AI calls,
  deployment, or business database access occurred. Real Slack formats and
  Splunk indexes still require approved office inputs. M4 starts with dependency
  graph configuration and safe proactive monitoring.

## 2026-11-29 — M4 MOCK dependency and proactive monitoring acceptance
- Added a MySQL-backed manual dependency graph with scoped, audited writes.
  Upstream and downstream traversal checks per-node grants, avoids cycles,
  bounds depth and fan-out, preserves provenance and returns partial results
  when a branch is unavailable. Optional inferred/runtime discovery is deferred.
- Added synthetic Prometheus and SQS metric catalogues and a separate periodic
  mock Splunk template. The stored M3 connector descriptors remain compatible.
  SQS exposes only scoped visible-message count and oldest-message age.
- The opt-in mock poller stores completed hourly HTTP and five-minute log
  windows. It compares matching UTC seasonal buckets, keeps 4xx and 5xx ratios
  separate, and reports UNKNOWN when telemetry or comparable history is
  insufficient. Added scoped graph, HTTP/log health and queue metrics APIs.
- Final Java 21 and pinned Docker MySQL 8.4.7 run:
  `./gradlew --offline check integrationTest bootJar` succeeded in 1m 29s,
  with 57 unit/architecture tests and 42 integration tests. No failures,
  errors or skips. The executable JAR was rebuilt. Coverage includes cycles,
  traversal limits, partial reads, client isolation, low traffic, comparable
  histories, scheduled storage and global deny.
- M4 MOCK acceptance is complete. No live calls, production deployments or
  business SQS operations were performed. Live dashboards, labels and units
  remain dependent on the approved office inputs. The single Gradle module
  and package boundaries are preserved. M5 is the next milestone.

## 2026-11-29 — M5 MOCK investigation assistance
- Added a Spring AI OpenAI 1.1.8 adapter behind the existing provider port
  while preserving the single Gradle module. Verified the contract using a
  fake ChatModel. No live model client is wired. The versioned prompt uses
  approved structured synthetic evidence, a 256-token cap and disables
  internal tools. Output accepts known evidence IDs only, then uses fixed
  wording and requires human validation.
- Added a bounded supervisor and the optional scoped DLQ log search. The
  mock API and signed Slack fixture use a two-second work budget. Invalid
  results, provider failure, timeout and saturation fall back to partial
  findings. Revocation suppresses the result. Added scoped help on existing
  investigations and allowlisted Slack questions with idempotent mock
  outbox replies. The two reply and investigation permissions are checked
  independently.
- On Java 21 with pinned Docker MySQL 8.4.7, the final
  `./gradlew --offline check integrationTest bootJar` run passed in 1m 39s.
  All 60 unit/architecture and 42 integration tests passed with no failures
  or skips. The JAR was rebuilt. Tests cover fake evidence, duplicate keys,
  tool budgets, deadlines, revocation, authorization and signed mock Q&A.
- M5 MOCK acceptance is complete. Approved model, data categories, budget,
  retention and client configuration are still required for live activation.
  No live AI or Slack calls, deployment or business database operations were
  performed. M6 release identity and correlation is next.

## 2026-11-29 — M6 MOCK release identity and correlation
- Recorded immutable Jenkins build metadata and complete synthetic ECS task
  snapshots by application and client. Replays are idempotent, conflicting IDs
  return conflict, observed time controls ordering, and reconciliation wins
  equal-time ties. Repeated observations of the same digest set preserve the
  recorded transition time.
- Added independently gated mock GitHub diff metadata and scoped pre/post
  HTTP windows. Mixed versions and unknown digests prevent code attribution.
  A comparison does not establish a causal link or prove live ECS state.
- Java 21 with Docker MySQL 8.4.7:
  `./gradlew --offline check integrationTest bootJar` succeeded in 1m 44s,
  with 60 unit/architecture tests and 43 integration tests. No failures or
  skips. The JAR was rebuilt. No live Jenkins, GitHub or ECS actions occurred.

## 2026-11-29 — M7 MOCK operations
- Added incident acknowledgement, escalation and verified resolution with
  scoped actor grants, optimistic revisions and transactionally audited
  transitions. Verified resolution requires a scoped evidence event in the
  same incident window. Escalation records a local mock intent.
- Added daily report schedules, calendar and time-zone boundaries, deterministic
  partial totals, replay-safe report snapshots and separately gated mock
  output. Optional handover and configurable workflows remain deferred.
- Java 21 with Docker MySQL 8.4.7:
  `./gradlew --offline check integrationTest bootJar` passed in 1m 39s,
  with 61 unit/architecture and 44 integration tests, no failures or skips.
  Tests cover 23-hour/25-hour days, scope, SLA, incident revisions, evidence
  ownership, scheduled report replay, mock output and global deny.

## 2026-11-29 — M8 offline pilot rehearsal
- Added `pilotReplay`, a nine-case synthetic manifest, an evidence extractor
  and a pilot runbook covering scope, rollback and approval gates. The
  extractor treats missing, ambiguous and skipped results as incomplete.
- The final Java 21 / Docker MySQL 8.4.7 command
  `./gradlew --offline check integrationTest bootJar pilotReplay` passed in
  2m 52s. XML reports contain 61 unit/architecture tests, 44 integration
  tests and nine separate replay scenarios. No failures, errors or skips.
  `python3 scripts/pilot-evidence.py` reported 9/9 PASS and generated
  `build/pilot-evidence.json`. The JAR was rebuilt.
- Locally authorized MOCK development is complete through the offline
  rehearsal. The optional discovery and handover work remains deferred.
  Approved historical inputs, enterprise SSO and security review, an
  authorized shadow environment, measured business baseline and active
  sign-off remain external gates. No live deployment, integration calls
  or business SQS/database operations were performed.

## 2026-11-29 — Cross-cutting code review and reliability fixes
- Expanded the MOCK startup guard to reject destructive Liquibase settings
  and overrides of the packaged changelog, SQL initialization, and UTC
  connection SQL before connecting to MySQL.
- Verified DLQ event scope against the claimed application and environment,
  and fenced processing and retries with the active lease and attempt.
  Added a deadline check immediately before starting an AI tool.
- Retained each successful observation's admitted policy and verified it
  before storing an HTTP window. Stale samples now yield missing telemetry.
- Chose authoritative same-time ECS snapshots before applying the history
  limit, so replay bursts do not hide the preceding deployment. A complete
  transition time is left unknown when the bounded history is exhausted.
- Java 21 with pinned Docker MySQL 8.4.7:
  `./gradlew --offline check integrationTest bootJar pilotReplay` passed
  with 67 unit/architecture, 44 integration, and nine replay tests.
  No failures, errors, or skips. Refreshed `build/pilot-evidence.json`.
  Also reran the release integration case with an explicit preceding-
  snapshot assertion in a separate test task and verified it passed.
- No database migrations, live calls, deployments, or business SQS or
  database changes were required for this review.

## 2026-11-29 — Packaged JAR real-time runtime rehearsal
- Reviewed startup guards, HTTP authentication and request routing, persisted
  policy, worker lease checks and mock reply idempotency. Ran the built JAR
  on loopback against a disposable pinned MySQL 8.4.7 Docker instance.
  Configured synthetic resources through the running REST API and used a
  signed HTTP fixture. The scheduling loop processed the alert without a test
  invoking the worker directly.
- The second run verified admin session sign-in and the rendered application
  list. The signed alert was acknowledged in 33 ms and investigation completed
  in 3.20 seconds with one structured evidence group and one local mock reply.
  A duplicate kept one event, a cross-client read was denied, and mock AI
  required human validation. These timings describe one local run.
- Emergency disable suppressed a fresh alert. Restarting the JAR against the
  same disposable schema restored health after 12.95 seconds and preserved
  the investigation and disabled state. After re-enable a fresh event completed
  in 4.85 seconds. The original alert still deduplicated.
- Two separate packaged-JAR startup checks rejected the production profile
  and destructive Liquibase startup. Stopped the temporary JAR and MySQL
  container after the checks. No application code changes or live service calls
  were needed for this rehearsal.

## 2026-11-30 — Configurable Splunk window checkpoints
- Added audited, revision-checked log settings scoped to application, binding
  and client. They can be read and changed through the local admin API.
  Defaults preserve five-minute windows, with zero late delay, 30-second
  retry delay, two retries and at most six catch-up windows.
- The periodic mock log monitor persists a next window and retry state and
  commits completed decisions and cursor changes together. Existing windows
  retain their five-minute width. Distinct widths use distinct histories.
  The one-process admission boundary still protects connector dispatch.
- The first run exposed a static initialization ordering defect and a Slack
  fixture signature that aged while the host was paused. Corrected both.
  Java 21 and pinned Docker MySQL 8.4.7:
  `./gradlew --offline check integrationTest bootJar` passed after the fixes.
  Reports contain 67 unit/architecture tests and 45 integration tests with
  no failures, errors or skips. Coverage includes persisted retry/cursor
  state, catch-up bounds, retry exhaustion, settings conflicts and width
  isolation. The executable JAR was rebuilt.
- No live Splunk calls or production changes. The existing 30-second scheduler
  cadence is preserved. A crash between the read and its checkpoint commit
  may repeat that read.

## 2026-11-30 — Named service monitor sections
- Added a Monitors screen under the local admin Applications page. Each
  named section has one environment and client, up to 20 selected Splunk
  monitoring bindings, a changeable search window, and mock Slack and/or
  email destinations. One monitor owns a binding/client checkpoint and
  preserves its other retry settings when changing the window.
- An elevated result records one separately authorized simulated outbox
  alert per selected channel, binding and window. Existing effective
  polling policy still controls searches. Email uses synthetic addresses
  under the .test domain. No external notification transport was used.
- Java 21 and pinned Docker MySQL 8.4.7: the final
  `./gradlew --offline check integrationTest bootJar` run passed in 1m 34s.
  The browser test verifies creation and rendering. The database workflow
  verifies multiple bindings, checkpoint updates and deduplicated mock
  Slack and email outcomes. No replay suite was run for this increment.

## 2026-11-30 — Developer, tester and on-call monitor review

- Developer review identified an in-flight checkpoint race and a conflict
  between monitor window ownership and independent retry settings. The writer
  now locks and compares the persisted checkpoint before advancing it or
  publishing results. A monitor resize preserves late-arrival, retry and
  catch-up settings, and direct edits can still adjust those settings.
- Tester review identified the 200-binding picker cutoff and a gap in
  multi-service scheduler coverage. The signed-in picker now accepts bounded
  filters by service or service/binding key. The scheduler regression covers
  two selected services and one unselected service, channel grants, outbox
  deduplication and an in-flight window resize.
- On-call review identified missing results on the Monitors page. The page now
  uses the same scoped health reader as the API and shows the latest fresh
  window, counts and baseline where available. Mock outbox entries now include
  the service and environment. Polling and alert authorization remain scoped.
  Individual request tracing requires a shared trace identifier.
- Final Java 21 run of `./gradlew --offline check integrationTest bootJar`
  passed in 1m 50s. All 67 standard tests and 46 MySQL integration tests
  passed with zero skipped. The initial run caught a browser fixture that
  reused a window width with recent data. The final fixture verifies the new
  window, scoped counts, and denied access after grant revocation.
  Pilot replay and live integrations were outside this increment.

## 2026-11-30 — Browser incident workspace

- Added a local application and client scoped DLQ inbox, incident detail,
  and acknowledgement form. The inbox shows newest incident groups first.
  Detail shows ownership, lifecycle, acknowledgement SLA and up to 25
  matching findings. Findings require the investigation-read grant.
- Acknowledgement goes through dispatch admission and the existing incident
  lifecycle transaction, including audit and revision checks. No changes to
  the schema, REST contract or notification transports.
- This increment uses existing synthetic DLQ incidents. Linking proactive
  monitor findings into incidents remains the next workflow increment.
- Java 21 `./gradlew --offline check integrationTest bootJar` completed in
  1m 53s. All 67 standard tests and 46 Docker MySQL integration tests passed
  with zero skips. The HTTP regression confirmed scoped matching evidence,
  grant revocation, CSRF, stale-revision rejection and one audit row.
  Pilot replay and live integrations were outside this increment.

## 2026-11-30 — Application ownership details

- Added an Ownership section to the existing local application create and
  edit forms. Each application retains its required owning team and can
  store a primary on-call contact and shared team email.
- Added a forward-only migration with nullable contact fields. The existing
  application revision guards ownership changes. Older application updates
  that omit the fields preserve saved contacts.
- The scoped incident detail displays ownership contacts. Configuration
  audit snapshots record whether contacts are configured and omit their
  raw values. Existing REST request and response contracts remain intact.
- Java 21 `./gradlew --offline check integrationTest bootJar` passed in
  1m 54s. All 67 standard tests and 46 MySQL integration tests passed with
  zero skips. The tests covered create, edit, validation, legacy field
  preservation, audit redaction and scoped incident display. Pilot replay
  and live integrations were outside this increment.
