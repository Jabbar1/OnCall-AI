# ADR-012: Initial local build and startup boundary
Status: implemented for the first M1 increment; office standards review pending
Date: 2026-11-25

## Decision
Use Java 21, Spring Boot 3.5.16 and Gradle 8.14.3. Pin the Boot plugin and
BOM and verify the Gradle distribution using its official SHA-256. Use the
seven M1 module boundaries; only app and security have executable code in this
increment. Other module build files establish the dependency direction without
inventing placeholder services.

Spring Boot 3.5 supports Java 21 and Gradle 8.4 or later in the 8.x series.
Gradle supports running on Java 21 starting at 8.5. The installed global Gradle
9.2.1 is not used to build the service. On this machine its launcher selects
Java 25; use the wrapper with JAVA_HOME explicitly set to Java 21.

Sources checked:
- https://docs.spring.io/spring-boot/3.5/system-requirements.html
- https://docs.gradle.org/current/userguide/compatibility.html
- https://services.gradle.org/distributions/gradle-8.14.3-bin.zip.sha256

## Startup and security
The only implemented HTTP surface is Actuator health/info. Health indicates
process health, not application, connector or telemetry health. There are no
admin endpoints, mock identities or connector calls yet. A startup initializer
rejects profiles other than local/test, non-MOCK modes, non-loopback binding,
separate management listeners, expanded endpoint exposure and health details.
These guards apply to the executable main entrypoint before server startup.

## Increment boundary
This is M1-01 and the startup portion of M1-02, not completion of M1.
MySQL/Flyway version selection, Compose, durable state, registry APIs, audited
revision checks and policy dispatch remain pending. The temporary database-free
health service makes the build and startup safety independently reviewable; it
must not be treated as the T01 MySQL acceptance result. No alternate database
or persistence implementation is introduced. No Git repository was supplied;
no commits, pushes, deployments or live integration calls were made.

Historical first increment; module layout superseded by V1.1 and ADR-013.
