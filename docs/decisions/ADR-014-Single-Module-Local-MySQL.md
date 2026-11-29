# ADR-014: Single module and normal local MySQL startup
Status: implemented at user request
Date: 2026-11-25

## Decision
Match the reference applications' ordinary Spring Boot project structure: one
Gradle project, one build.gradle, src/main/java, src/main/resources and src/test.
No included subprojects or empty module directories. Existing Java packages stay
stable; ArchUnit retains dependency/cycle checks. This supersedes the module
layout in V1.1/ADR-001/ADR-013, not the business policy or migration contracts.
Old module directories were preserved outside the project at
/private/tmp/qcs-pre-single-module-6ovsnn9x. No unrelated repositories changed.

## Local startup
Run `./gradlew bootRun`, the OnCallApplication main class in the IDE, or the
bootJar using Java 21. Default profile is local. application-local.yml defaults
to MySQL 127.0.0.1:3306/qcs_oncall with username qcs_app; QCS_DB_URL,
QCS_DB_USERNAME and QCS_DB_PASSWORD override the connection. Standard Spring
SPRING_DATASOURCE_* overrides also work. Password has no committed default.
The caller must create a dedicated schema/user before startup. Liquibase applies
only to that configured schema, and rejects drift. No H2 or automatic DB fallback.

Compose is an optional database convenience, never a dependency of bootRun or
normal startup. It still exposes its dedicated database on loopback port 3307.
The optional scripts/run-compose.sh loads its ignored .env and selects port 3307;
ordinary bootRun/IDE startup does not read that file or require Python/Docker.
scripts/run-local.sh is now only a compatibility wrapper around root bootRun.

## Verification and scope
`./gradlew clean check integrationTest bootJar` uses the root tasks. Integration
tests still require Docker for isolated Testcontainers MySQL; this requirement
is separate from running the application against an existing MySQL server.
The database tests exercise the QCS_DB_* configuration override path. Migration
resources and logical filenames did not change, preserving existing checksums
and DATABASECHANGELOG identity. Local MOCK/loopback guards remain enforced.
Actual commands, results and startup evidence appear in PROGRESS.md.

## Local file amendment
At the user's request, application-local.yml imports optional:file:./local-secrets/database.properties.
The directory is ignored; credentials remain outside packaged resources. The
workspace file reuses the existing local Compose DB credentials and port 3307.
Fresh setups use the example with their installed MySQL credentials. IntelliJ
uses project-root working directory and needs no database environment variables.
