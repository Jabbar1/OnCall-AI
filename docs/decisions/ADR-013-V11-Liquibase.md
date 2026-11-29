# ADR-013: V1.1 consolidation and Liquibase on local MySQL
Status: implemented; broader M1 features remain pending
Date: 2026-11-25

## Decisions and precedence
The user supplied V1.1 and explicitly requested Liquibase. Adopt the five-module
layout from V1.1: api, core, connectors, ai, app. Move the existing startup guard
and tests to app/security; app owns JDBC and migration resources. No extra service
or AI SDK is introduced. The AI module has no implementation yet (M1-10 pending).

Liquibase replaces the kit's Flyway recommendation. Spring Boot's pinned 3.5.16
BOM manages Liquibase 4.31.1 and MySQL Connector/J 9.7.0. MySQL 8.4.7 is pinned
for reproducible local-only tests, not a claim that it is the newest patch or an
approved production version. Compose and Testcontainers use the same image tag.
Use an XML master under db/changelog with a formatted SQL include. A neighboring
application's Gradle and XML master were reviewed read-only for convention;
no business schema, credentials or dependency versions were copied.

## Database contract
Twelve M1 tables implement the V1.1 logical schema with InnoDB, utf8mb4 and
case-sensitive utf8mb4_0900_as_cs keys. Reserved key columns are named
`environment_key` and `profile_key`. Non-null canonical scope keys and GLOBAL `*`
are database constrained; scope-reference authorization/validation remains a
future service responsibility. JSON validity is enforced by MySQL; JSON contents
must still be validated/sanitized by the future registry/ingress services.

UTC DATETIME(6) is paired with UTC JDBC sessions. The environment adapter writes
UTC LocalDateTime from an injected Clock, avoiding JVM-default timezone behavior.
Environment create/update and safe audit metadata share a transaction. An
expected revision is required for updates; failed audit inserts roll back the
mutation. The internal port is not an authorization boundary or an exposed API.
Other registry adapters remain pending; event/outbox tables are schema only,
not a worker/lease or delivery implementation.

MySQL DDL implicitly commits. Use one table per forward-only changeset with
runInTransaction:false. Never edit applied changesets or clear checksums to
hide drift. A partially failed DDL migration requires inspection and a reviewed
forward repair; no claim of transactional DDL rollback or automatic undo.

## Local operation
Compose exposes only 127.0.0.1:3307 and uses a dedicated named volume/schema.
Generated local credentials are in ignored .env (0600); no committed passwords.
The non-root schema user can migrate its dedicated schema. Separate migration
and runtime grants, remote TLS, SSO and production permissions remain pilot work.
The local URL explicitly disables TLS only for this loopback development setup.
No live connectors, Slack, AI, production databases or business queues are used.

## Verification and sources
Run `./gradlew clean check :oncall-app:integrationTest :oncall-app:bootJar`.
Docker is required for integrationTest; missing Docker fails the task, not skips.
Integration tests run with Pacific/Honolulu JVM timezone to expose UTC mistakes.
Actual results are recorded in PROGRESS.md.

- https://docs.spring.io/spring-boot/3.5/how-to/data-initialization.html
- https://java.testcontainers.org/modules/databases/mysql/
- https://dev.mysql.com/doc/relnotes/mysql/8.4/en/news-8-4-7.html

ADR-012 records the earlier seven-module database-free increment; this ADR
supersedes that layout. V1.1's ADR-010 and ADR-011 retain their supplied numbers.
