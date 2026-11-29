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
