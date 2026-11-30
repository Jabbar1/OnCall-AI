# QCS OnCall AI
Single-module Spring Boot application, following the local reference apps.
Java 21 · Spring Boot 3.5.16 · Gradle wrapper 8.14.3 · MySQL · Liquibase.
M1 includes guarded synthetic polling, an opt-in local REST API, an event inbox
with atomic outbox enqueue, and a deterministic mock intelligence provider.
See [PROGRESS.md](PROGRESS.md) for acceptance results.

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

Use port **3307** in that file for the optional Compose database, or port 3306
for a locally installed MySQL server using the default port. Put the
credentials for the running development database in the ignored file.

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
The local admin UI is available at `http://127.0.0.1:8080/admin` when enabled.
Health checks report process and database availability. Ctrl-C stops the app.

## Optional local administration and polling

Both are off by default. Configure them through Spring or the ignored
`local-secrets/database.properties` file. For the REST API, set
`oncall.mock-admin.enabled=true`, `oncall.mock-admin.actor` and
`oncall.mock-admin.environment`. Set `oncall.mock-admin.token` privately to a
random credential of at least 32 URL-safe characters and pass it in an
`Authorization: Bearer` header. The environment must already exist for a
scoped administrator. Select `*` explicitly for initial provisioning,
shared configuration, and audit access. See [API contracts](docs/API_CONTRACTS.md).

Open `/admin` in a browser and sign in with the same token to list, create and
edit applications in an existing environment. An application’s connector page
manages bindings, runs a scoped mock connection test and links to policy
provenance and feature preferences. Global administrators can create shared
connector instances and browse the configuration audit. The browser session
expires after 15 minutes of inactivity. Create the initial environment through
the authenticated REST API or use an existing development environment.

For polling, first configure an application, a mock connector binding and
the relevant feature in the registry. Set `oncall.mock-polling.enabled=true`
and `oncall.mock-polling.actor`. Supply explicit local fixture grants for the
same actor, for example:

```properties
oncall.mock-grants.actor=local-poller
oncall.mock-grants.operations[0].service=demo-worker
oncall.mock-grants.operations[0].environment=demo
oncall.mock-grants.operations[0].binding=metrics
oncall.mock-grants.operations[0].operation=grafana.poll
oncall.mock-grants.operations[0].client-scope=demo-client
```

The local grant fixture configures one actor per process. The timer waits 30
seconds between ticks and reads current MySQL feature and binding settings.
An operation grant still requires an enabled feature and binding.

## Optional synthetic Slack intake

Enable `oncall.mock-slack.enabled` and configure
`oncall.mock-slack.own-bot-id` with a fixture bot ID. Supply
`oncall.mock-slack.signing-secret` privately through the ignored local
properties file or the environment. Add an enabled route in the development
database’s `slack_alert_routes` table with the synthetic workspace, channel,
bot, queue, application ID and client scope. See [API contracts](docs/API_CONTRACTS.md)
for the signed fixture format. Keep the instance on loopback.

For synthetic log searches, register a `mock-splunk` instance with endpoint
`mock://splunk`. Bind it with `catalog=synthetic-dlq`, grant and enable
`splunk.dlq-errors` for the intended scope. The provider returns structured
fixture errors.

Enable `oncall.mock-dlq.enabled` to process one pending synthetic alert per
five-second tick. Configure `oncall.mock-dlq.actor`,
`oncall.mock-dlq.log-binding` and `oncall.mock-dlq.reply-binding`. To simulate
a reply, bind a `mock-slack-thread` instance with endpoint
`mock://slack-thread` and `threadScope=<workspace>:<channel>`. Grant and
enable `slack.mock-reply` for the worker at the intended client scope.
The worker stores evidence, time-windowed incident counts and authorized
mock thread replies in MySQL. A mock reply is a local outbox record.

To inspect results, grant the local admin actor `investigations.read` on
the `investigations` scope for the application and client. The property-based
grant fixture supports one actor, so a single installation can use the same
explicit local actor for the worker and admin demo. See the
[incident and investigation read contracts](docs/API_CONTRACTS.md).

## Optional synthetic proactive monitoring

The mock poller also handles approved Prometheus HTTP counts, periodic
synthetic log error searches, and scoped SQS metric reads. Register a
`mock-prometheus` binding with `metricCatalog`, a `mock-splunk-monitor`
binding with `catalog=synthetic-errors`, or a `mock-sqs` binding with
`queueKey`. Use respective endpoints `mock://prometheus`,
`mock://splunk-monitor`, and `mock://sqs-metrics`. Enable and grant the
individual operation keys on the intended binding and client. The HTTP
catalogue uses `prometheus.requests.poll`, `prometheus.http-4xx.poll` and
`prometheus.http-5xx.poll`. Log and SQS keys are `splunk.errors.poll`,
`sqs.visible.poll` and `sqs.oldest-age.poll`.

Use the [dependency and monitoring APIs](docs/API_CONTRACTS.md) to configure a
manual graph and inspect current results. The monitor scores completed
UTC hourly HTTP windows and configurable log windows, five minutes by default.
The log checkpoint settings API controls late arrivals, retry spacing and
catch-up per application, binding and client. Synthetic fixtures
start without enough seasonal history to report a baseline.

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
- `src/main/java/com/qcs/oncall/ai`: deterministic mock and Spring AI contract adapter.
- `src/main/resources/db/changelog`: Liquibase master and forward-only schema changes.
- `src/test/java`: unit, architecture and MySQL integration tests.

The local build includes scoped admin and health APIs, dependency and anomaly
monitoring, signed Slack fixture intake, a mock DLQ worker, and mock AI
assistance. The local MOCK, loopback, and management exposure guards apply.

For assistance, register a `mock-intelligence` instance with endpoint
`mock://intelligence`. Bind it with `purpose=dlq-review`, then grant and
enable `ai.investigate` for the intended application and client. Use the
[assistance API](docs/API_CONTRACTS.md) on an existing investigation. Signed
synthetic Slack questions use an enabled `slack_question_routes` entry with
explicit sender, destination bot, scope and binding keys. Replies are local
outbox records. The standard application configures no live OpenAI client.

For release correlation, submit synthetic immutable Jenkins build metadata
and complete ECS running-task snapshots through the scoped fixture API.
A mock GitHub diff uses a `mock-github-release` binding with
`mock://github-release`, `catalog=synthetic-release` and an enabled
`releases.diff` grant. See the [release contracts](docs/API_CONTRACTS.md).

See `PROGRESS.md`, `BACKLOG.md`, and `docs/decisions/ADR-014-Single-Module-Local-MySQL.md`.
Original ZIPs and historical review evidence are retained. The single-module
layout and Liquibase choice are explicit user overrides to the supplied kit.

### Application ownership

In local administration, select an environment under **Applications** and
choose **Create application** or open an existing application. Enter the
owning team and optionally a primary on-call alias and shared team email.
Responders with incident access can see these details on the incident page.
The email is a contact reference for responders.

## Optional local operations

In the local admin, open an application and select **DLQ incidents**. Enter
its client scope to see recent incidents, open a detail page, and inspect
matching investigation findings. The workspace uses `incidents.read`
for incident access, `investigations.read` for evidence, and
`incidents.acknowledge` for acknowledgement. Acknowledgements record the
actor and time in the incident lifecycle and audit trail.

The [operations APIs](docs/API_CONTRACTS.md) support scoped incident
acknowledgement, manual escalation and verified resolution. The mock
acknowledgement SLA defaults to 30 minutes from the incident bucket start
and can be configured with `oncall.mock-operations.sla-minutes`.

Configure a daily report through the API with an IANA time zone and a
worker identity. Set `oncall.mock-operations.scheduling.enabled=true` for
the local scheduler. The report runner uses the schedule worker's explicit
grant. Daily windows follow local calendar boundaries and repeated runs
return the saved snapshot. Optional Slack output is a local mock outbox
record and requires separate publication authorization.

## Named service monitors

Select an environment on the Applications page, then open **Monitors**.
Create a name, choose a client scope and select up to 20 service bindings
of type `mock-splunk-monitor`. Set a search window and enter a synthetic
Slack workspace/channel, a `.test` email address, or both. You can change the
window on the saved monitor. One monitor owns each binding/client checkpoint.
Use the service-key filter to find bindings beyond the first 200 or narrow
the list to several services. Use `service/binding` to find a specific binding. Retry and catch-up settings remain editable
on individual bindings.

The monitor shows each service's latest scoped result, window start, error
count and baseline when available. Each binding has its own baseline.
A new window size needs four comparable weekly samples before it can
produce an elevation. Following a request across services requires a shared trace ID.

The worker still needs effective permission for `splunk.errors.poll`.
An ELEVATED window records a mock alert for each selected channel when
the worker also has `monitors.alert-slack` or `monitors.alert-email` on that
service, binding and client. The alert is deduplicated per service binding,
window and channel. Alerts are recorded in the local outbox as simulations.
