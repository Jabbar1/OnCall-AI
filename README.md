# QCS OnCall AI
Single-module Spring Boot application, following the local reference apps.
Java 21 · Spring Boot 3.5.16 · Gradle wrapper 8.14.3 · MySQL · Liquibase.
M1 is in progress. The code includes an internal mock policy gate and polling
coordinator. REST APIs, the admin UI, and AI remain pending.

## Run normally with local MySQL (no Docker required)
Use an existing local MySQL 8.4 server. Create a dedicated `qcs_oncall` schema
and user with permissions to migrate and read/write that schema. For example,
run this as your local database administrator, replacing the password placeholder:

```sql
CREATE DATABASE qcs_oncall CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_as_cs;
CREATE USER 'qcs_app'@'localhost' IDENTIFIED BY '<choose-a-local-password>';
GRANT ALL PRIVILEGES ON qcs_oncall.* TO 'qcs_app'@'localhost';
```

## Run directly from IntelliJ
`application-local.yml` automatically imports the ignored file
`local-secrets/database.properties`, relative to the project root.

This workspace already has that file configured for its existing local MySQL
on port **3307** (the optional Compose database). No database environment variables
are needed. Keep that database running, or edit the ignored file to use your
installed MySQL on port 3306 and its credentials.

For a fresh checkout, copy `examples/database.properties.example` to
`local-secrets/database.properties`, replace its password placeholder, and set
any URL/username overrides there. The tracked YAML defaults to port 3306 and
username qcs_app. The ignored file is outside src/main/resources, so it is not
packaged in the JAR. Never commit it; keep its permissions restricted (0600).

In IntelliJ:
1. Import the root Gradle project and select **JDK 21**.
2. Run `com.qcs.oncall.app.OnCallApplication`.
3. Set the working directory to the project root (`$PROJECT_DIR$`).
4. Leave environment variables and active profiles empty; `local` is the default.

Liquibase runs automatically. From a terminal configured to use JDK 21, simply
run `./gradlew bootRun`. No database exports, Python or Compose helper are needed.
Environment overrides remain available for local MySQL. MOCK startup accepts
single-host JDBC URLs for `127.0.0.1`, `localhost`, or `[::1]`, with the
connection options shown in the example properties file. The check
also covers Hikari JDBC URL and Liquibase URL overrides. Normal startup does
not read the Compose `.env` file or start a database automatically.

The application listens at `http://127.0.0.1:8080`. Check
`http://127.0.0.1:8080/actuator/health`; expected response is `{"status":"UP"}`.
The root `/` has no UI yet. Health checks process/database availability, not
external service health. Ctrl-C stops the app; it does not stop your database.

## Optional: use Docker Compose for MySQL
Only use this route if you want the project to provide a local database.
Requires Docker Desktop/engine with Compose and Python 3 for credential generation.

```sh
python3 scripts/init-local-env.py
docker compose up -d --wait mysql
./scripts/run-compose.sh
```

Compose supplies MySQL 8.4.7 at `127.0.0.1:3307`, a dedicated `qcs_oncall` schema
and persistent volume. The helper selects that URL and exports generated
credentials from ignored `.env` (0600). It still runs the normal root `bootRun`.
The setup script never replaces an existing .env; retain it with the volume,
since MySQL initialization credentials apply only to an empty volume.
`docker compose stop mysql` stops this project's database without deleting data.

## Build and test
```sh
./gradlew clean check bootJar  # unit/architecture; no Docker required
./gradlew integrationTest     # isolated Testcontainers MySQL; Docker required
java -jar build/libs/qcs-oncall-ai-0.1.0-SNAPSHOT.jar
```

The JAR reads the same ignored local configuration when launched from the project
root. With that file configured, `python3 scripts/smoke-local.py` temporarily starts the
built JAR, checks health, and stops it. Integration tests never use your local
schema/Compose volume and fail if Docker is unavailable; they do not silently skip.

## Structure and current scope
- `src/main/java/com/qcs/oncall/api`: pure contracts and repository ports.
- `src/main/java/com/qcs/oncall/app`: main class, persistence, configuration and security.
- `src/main/java/com/qcs/oncall/core`: registry validation and orchestration.
- `src/main/java/com/qcs/oncall/connectors/mock`: mock connector descriptors and validation.
- AI implementations remain pending; no empty subprojects.
- `src/main/resources/db/changelog`: Liquibase master and 12 M1 schema changesets.
- `src/test/java`: unit, architecture and MySQL integration tests.

Implemented: database schema, environment persistence, profile registration, and
application registration/scoped lookup/revision updates with transactional audit.
The core registry is currently an internal service; HTTP endpoints are not yet exposed. No live AI, Slack or production access. Local MOCK,
loopback and management-exposure guards remain enforced. Profile defaults and bounded registry lists are implemented. A mock Grafana
instance/binding registry now supports shared instances and audited updates.
Scoped mock grants and explicit polling ticks are implemented internally.
Scheduler integration, authorization APIs, and outbox workers remain pending.

See `PROGRESS.md`, `BACKLOG.md`, and `docs/decisions/ADR-014-Single-Module-Local-MySQL.md`.
Original ZIPs and historical review evidence are retained. The single-module
layout and Liquibase choice are explicit user overrides to the supplied kit.
