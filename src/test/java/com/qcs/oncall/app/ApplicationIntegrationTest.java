package com.qcs.oncall.app;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.qcs.oncall.api.contract.repository.EnvironmentRepository;
import org.junit.jupiter.api.Test;
import org.springframework.boot.web.servlet.context.ServletWebServerApplicationContext;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import static org.junit.jupiter.api.Assertions.*;

@org.junit.jupiter.api.Tag("integration")
@org.testcontainers.junit.jupiter.Testcontainers
class ApplicationIntegrationTest {
    @org.testcontainers.junit.jupiter.Container
    static final org.testcontainers.containers.MySQLContainer<?> MYSQL = new org.testcontainers.containers.MySQLContainer<>("mysql:8.4.7")
            .withDatabaseName("qcs_test").withUsername("qcs_test").withPassword(java.util.UUID.randomUUID().toString());
    @Test void mainPathStartsMockServiceAndExposesHealthOnly() throws Exception {
        var app = OnCallApplication.createApplication();
        try (var context = (ServletWebServerApplicationContext) app.run("--server.port=0", "--QCS_DB_URL=" + MYSQL.getJdbcUrl(), "--QCS_DB_USERNAME=" + MYSQL.getUsername(), "--QCS_DB_PASSWORD=" + MYSQL.getPassword())) {
            int port = context.getWebServer().getPort();
            try (var client = HttpClient.newHttpClient()) {
                var response = client.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/actuator/health")).build(), HttpResponse.BodyHandlers.ofString());
                assertEquals(200, response.statusCode());
                assertEquals("{\"status\":\"UP\"}", response.body());
                var env = client.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/actuator/env")).build(), HttpResponse.BodyHandlers.ofString());
                assertEquals(404, env.statusCode());
            }
        }
    }
    @Test void localAdminRequiresAuthenticationEnforcesScopeAndAuditsRevisions() throws Exception {
        var app = OnCallApplication.createApplication();
        var token = java.util.UUID.randomUUID().toString();
        var environment = "test-" + java.util.UUID.randomUUID();
        var json = new ObjectMapper();
        try (var context = (ServletWebServerApplicationContext) app.run("--server.port=0", "--QCS_DB_URL=" + MYSQL.getJdbcUrl(),
                "--QCS_DB_USERNAME=" + MYSQL.getUsername(), "--QCS_DB_PASSWORD=" + MYSQL.getPassword(),
                "--oncall.mock-admin.enabled=true", "--oncall.mock-admin.actor=test-admin",
                "--oncall.mock-admin.environment=" + environment, "--oncall.mock-admin.token=" + token,
                "--oncall.mock-polling.enabled=true", "--oncall.mock-polling.actor=local-poller");
                var client = HttpClient.newHttpClient()) {
            assertEquals(1, context.getBean(org.springframework.scheduling.config.ScheduledTaskHolder.class)
                    .getScheduledTasks().size());
            var environments = context.getBean(EnvironmentRepository.class);
            environments.create(environment, true, "fixture");
            var outside = "test-" + java.util.UUID.randomUUID();
            environments.create(outside, true, "fixture");
            var foreign = context.getBean(com.qcs.oncall.core.registry.ApplicationRegistry.class)
                    .register("synthetic", outside, null, "synthetic-team", true, "fixture");

            String base = "http://127.0.0.1:" + context.getWebServer().getPort() + "/api/v1";
            assertEquals(401, call(client, base + "/environments", "GET", null, null).statusCode());
            assertEquals(401, call(client, base + "/connector-types", "GET", "invalid", null).statusCode());
            assertEquals(403, call(client, base + "/audit", "GET", token, null).statusCode());
            assertEquals(403, call(client, base + "/applications?environmentKey=other", "GET", token, null).statusCode());
            assertEquals(403, call(client, base + "/applications/" + foreign.id(), "GET", token, null).statusCode());
            String body = """
                    {"serviceKey":"synthetic","environmentKey":"%s","ownerTeam":"synthetic-team","enabled":true}
                    """.formatted(environment);
            assertEquals(413, call(client, base + "/applications", "POST", token, " ".repeat(32_769)).statusCode());
            var created = call(client, base + "/applications", "POST", token, body);
            assertEquals(201, created.statusCode(), created.body());
            JsonNode resource = json.readTree(created.body());
            long id = resource.required("id").longValue();
            assertEquals("MOCK", resource.required("mode").textValue());
            var patch = "{\"ownerTeam\":\"synthetic-team\",\"enabled\":false,\"expectedRevision\":0}";
            var changed = call(client, base + "/applications/" + id, "PATCH", token, patch);
            assertEquals(200, changed.statusCode(), changed.body());
            assertFalse(json.readTree(changed.body()).required("enabled").booleanValue());
            assertEquals(409, call(client, base + "/applications/" + id, "PATCH", token, patch).statusCode());
            var connectors = context.getBean(com.qcs.oncall.core.registry.ConnectorRegistry.class);
            String instance = "test-" + java.util.UUID.randomUUID();
            connectors.createInstance("mock-grafana", instance, "mock://grafana", true, "fixture");
            var binding = connectors.bind("synthetic", environment, instance, "metrics", true,
                    java.util.Map.of("dashboardUid", "synthetic"),
                    java.util.Set.of("grafana.metadata"), "fixture");
            String preference = "{\"enabled\":true,\"expectedRevision\":0}";
            String environmentFeature = base + "/environments/" + environment + "/features/grafana.metadata";
            assertEquals(403, call(client, base + "/environments/" + outside + "/features/grafana.metadata",
                    "PUT", token, preference).statusCode());
            assertEquals(403, call(client, base + "/profiles/example/features/grafana.metadata",
                    "PUT", token, preference).statusCode());
            var updatedPreference = call(client, environmentFeature, "PUT", token, preference);
            assertEquals(200, updatedPreference.statusCode(), updatedPreference.body());
            assertEquals(1, json.readTree(updatedPreference.body()).required("revision").longValue());
            assertEquals(409, call(client, environmentFeature, "PUT", token, preference).statusCode());
            String appUrl = base + "/applications/" + id;
            String testUrl = appUrl + "/bindings/" + binding.id() + "/test";
            String clientContext = "{\"clientScope\":\"client-one\"}";
            assertEquals(403, call(client, testUrl, "POST", token, clientContext).statusCode());
            var authorization = context.getBean(com.qcs.oncall.app.security.MockOperationAuthorization.class);
            authorization.replaceGrants("test-admin", java.util.Set.of(new com.qcs.oncall.app.security.MockOperationAuthorization.Grant(
                    "synthetic", environment, "metrics", "grafana.metadata", "client-one")));
            var blocked = call(client, testUrl, "POST", token, clientContext);
            assertEquals(200, blocked.statusCode());
            assertEquals("DISABLED", json.readTree(blocked.body()).required("status").textValue());
            String scope = "?bindingId=" + binding.id() + "&clientScope=client-one";
            var feature = call(client, appUrl + "/features/grafana.metadata" + scope, "PUT", token,
                    "{\"enabled\":true,\"expectedRevision\":0}");
            assertEquals(200, feature.statusCode(), feature.body());
            var visible = call(client, appUrl + "/features" + scope, "GET", token, null);
            assertEquals(200, visible.statusCode(), visible.body());
            var effective = json.readTree(visible.body()).get(0);
            assertFalse(effective.required("effectiveEnabled").booleanValue());
            assertEquals(1, effective.required("revision").longValue());
            assertEquals("APPLICATION_DENY", effective.required("provenance").textValue());
            assertEquals(200, call(client, appUrl, "PATCH", token,
                    "{\"ownerTeam\":\"synthetic-team\",\"enabled\":true,\"expectedRevision\":1}").statusCode());
            assertEquals(200, call(client, appUrl + "/features/grafana.metadata" + scope, "PUT", token,
                    "{\"enabled\":false,\"expectedRevision\":1}").statusCode());
            var disabled = json.readTree(call(client, appUrl + "/features" + scope, "GET", token, null).body()).get(0);
            assertFalse(disabled.required("effectiveEnabled").booleanValue());
            assertEquals("APPLICATION", disabled.required("provenance").textValue());
            var jdbc = context.getBean(org.springframework.jdbc.core.JdbcTemplate.class);
            assertEquals(3, jdbc.queryForObject("""
                    SELECT COUNT(*) FROM configuration_audit WHERE actor_id='test-admin'
                    AND resource_type='APPLICATION' AND resource_key=?
                    """, Integer.class, Long.toString(id)));
        }
    }

    @Test void globalAdministratorCanSetProfilePreferenceWithAnAuditedRevision() throws Exception {
        var token = java.util.UUID.randomUUID().toString();
        var profile = "test-" + java.util.UUID.randomUUID();
        try (var context = (ServletWebServerApplicationContext) OnCallApplication.createApplication().run(
                "--server.port=0", "--QCS_DB_URL=" + MYSQL.getJdbcUrl(),
                "--QCS_DB_USERNAME=" + MYSQL.getUsername(), "--QCS_DB_PASSWORD=" + MYSQL.getPassword(),
                "--oncall.mock-admin.enabled=true", "--oncall.mock-admin.actor=test-global",
                "--oncall.mock-admin.environment=*", "--oncall.mock-admin.token=" + token);
                var client = HttpClient.newHttpClient()) {
            String base = "http://127.0.0.1:" + context.getWebServer().getPort() + "/api/v1";
            String createProfile = "{\"key\":\"" + profile + "\"}";
            assertEquals(201, call(client, base + "/profiles", "POST", token, createProfile).statusCode());
            context.getBean(com.qcs.oncall.core.registry.ConnectorRegistry.class)
                    .createInstance("mock-grafana", profile, "mock://grafana", true, "fixture");

            String feature = "/features/grafana.poll";
            String body = "{\"enabled\":true,\"expectedRevision\":0}";
            assertEquals(404, call(client, base + "/profiles/absent" + feature, "PUT", token, body).statusCode());
            var updated = call(client, base + "/profiles/" + profile + feature, "PUT", token, body);
            assertEquals(200, updated.statusCode(), updated.body());
            assertEquals(1, new ObjectMapper().readTree(updated.body()).required("revision").longValue());
            var jdbc = context.getBean(org.springframework.jdbc.core.JdbcTemplate.class);
            assertEquals(1, jdbc.queryForObject("""
                    SELECT COUNT(*) FROM configuration_audit
                    WHERE actor_id='test-global' AND resource_type='FEATURE_OVERRIDE'
                    AND safe_after_json->>'$.scope'='PROFILE' AND safe_after_json->>'$.scopeKey'=?
                    """, Integer.class, profile));
        }
    }

    @Test void adminPagesRequireSessionAndCsrfAndRespectRegistryRevisions() throws Exception {
        var token = java.util.UUID.randomUUID().toString();
        var environment = "test-" + java.util.UUID.randomUUID();
        try (var context = (ServletWebServerApplicationContext) OnCallApplication.createApplication().run(
                "--server.port=0", "--QCS_DB_URL=" + MYSQL.getJdbcUrl(),
                "--QCS_DB_USERNAME=" + MYSQL.getUsername(), "--QCS_DB_PASSWORD=" + MYSQL.getPassword(),
                "--oncall.mock-admin.enabled=true", "--oncall.mock-admin.actor=browser-admin",
                "--oncall.mock-admin.environment=" + environment, "--oncall.mock-admin.token=" + token);
                var client = HttpClient.newBuilder().cookieHandler(new java.net.CookieManager()).build()) {
            var environments = context.getBean(EnvironmentRepository.class);
            environments.create(environment, true, "fixture");
            var foreign = "test-" + java.util.UUID.randomUUID();
            environments.create(foreign, true, "fixture");
            var registry = context.getBean(com.qcs.oncall.core.registry.ApplicationRegistry.class);
            var outside = registry.register("foreign-app", foreign, null, "fixture", true, "fixture");
            var base = "http://127.0.0.1:" + context.getWebServer().getPort() + "/admin";
            assertEquals(303, call(client, base, "GET", null, null).statusCode());
            var login = call(client, base + "/login", "GET", null, null);
            assertEquals(200, login.statusCode(), login.body());
            var loginCsrf = csrfFrom(login.body());
            assertEquals(403, form(client, base + "/login", "csrf=invalid&token=" + token).statusCode());
            assertEquals(401, form(client, base + "/login", "csrf=" + loginCsrf + "&token=invalid").statusCode());
            assertEquals(303, form(client, base + "/login", "csrf=" + loginCsrf + "&token=" + token).statusCode());

            var list = call(client, base + "/applications", "GET", null, null);
            assertEquals(200, list.statusCode(), list.body());
            assertFalse(list.body().contains("foreign-app"));
            assertEquals(404, call(client, base + "/applications/" + outside.id(), "GET", null, null).statusCode());
            assertEquals(404, call(client, base + "/applications/" + outside.id() + "/bindings", "GET", null, null).statusCode());
            assertEquals(403, call(client, base + "/connectors", "GET", null, null).statusCode());
            assertEquals(403, call(client, base + "/audit", "GET", null, null).statusCode());
            assertEquals(403, call(client, base + "/applications?environment=" + foreign, "GET", null, null).statusCode());
            var create = call(client, base + "/applications/new?environment=" + environment, "GET", null, null);
            assertEquals(200, create.statusCode(), create.body());
            String csrf = csrfFrom(create.body());
            var data = "&serviceKey=synthetic-browser&ownerTeam=fixture&enabled=true&environmentKey=" + environment
                    + "&primaryContact=fixture-oncall&teamEmail=fixture-team%40example.test";
            assertEquals(403, form(client, base + "/applications", "csrf=" + loginCsrf + data).statusCode());
            assertEquals(303, form(client, base + "/applications", "csrf=" + csrf + data).statusCode());
            assertEquals(409, form(client, base + "/applications", "csrf=" + csrf + data).statusCode());
            var created = registry.find("synthetic-browser", environment).orElseThrow();
            String editUrl = base + "/applications/" + created.id();
            var ownerForm = call(client, editUrl, "GET", null, null);
            assertEquals(200,ownerForm.statusCode(),ownerForm.body());
            assertTrue(ownerForm.body().contains("fixture-oncall"),ownerForm.body());
            assertTrue(ownerForm.body().contains("fixture-team@example.test"),ownerForm.body());
            var update = "csrf=" + csrf + "&ownerTeam=updated&expectedRevision=0";
            assertEquals(303, form(client, editUrl, update).statusCode());
            assertEquals(409, form(client, editUrl, update).statusCode());
            var saved = registry.find("synthetic-browser", environment).orElseThrow();
            assertFalse(saved.enabled());
            assertEquals(1, saved.revision());
            assertEquals("updated", saved.ownerTeam());
            var repository = context.getBean(com.qcs.oncall.api.contract.repository.ApplicationRepository.class);
            assertEquals("fixture-team@example.test",repository.ownership(created.id()).teamEmail());
            var contacts = "csrf=" + csrf + "&ownerTeam=updated&expectedRevision=1&primaryContact=&teamEmail=";
            assertEquals(400,form(client,editUrl,contacts + "invalid-email").statusCode());
            assertEquals(303,form(client,editUrl,contacts + "new-team%40example.test").statusCode());
            assertNull(repository.ownership(created.id()).primaryContact());
            assertEquals("new-team@example.test",repository.ownership(created.id()).teamEmail());
            var jdbc = context.getBean(org.springframework.jdbc.core.JdbcTemplate.class);
            assertEquals(0,jdbc.queryForObject("""
                    SELECT COUNT(*) FROM configuration_audit WHERE resource_type='APPLICATION' AND resource_key=?
                    AND (safe_after_json LIKE '%@example.test%' OR safe_before_json LIKE '%@example.test%')
                    """,Integer.class,Long.toString(created.id())));
            assertEquals(303, form(client, base + "/logout", "csrf=" + csrf).statusCode());
            assertEquals(303, call(client, editUrl, "GET", null, null).statusCode());
        }
    }

    @Test void connectorPagesShareAnInstanceDisplayPolicyAndRequireMetadataGrant() throws Exception {
        var token = java.util.UUID.randomUUID().toString();
        var environment = "test-" + java.util.UUID.randomUUID();
        try (var context = (ServletWebServerApplicationContext) OnCallApplication.createApplication().run(
                "--server.port=0", "--QCS_DB_URL=" + MYSQL.getJdbcUrl(),
                "--QCS_DB_USERNAME=" + MYSQL.getUsername(), "--QCS_DB_PASSWORD=" + MYSQL.getPassword(),
                "--oncall.mock-admin.enabled=true", "--oncall.mock-admin.actor=connector-admin",
                "--oncall.mock-admin.environment=*", "--oncall.mock-admin.token=" + token);
                var client = HttpClient.newBuilder().cookieHandler(new java.net.CookieManager()).build()) {
            long auditStart = context.getBean(org.springframework.jdbc.core.JdbcTemplate.class)
                    .queryForObject("SELECT COALESCE(MAX(id),0) FROM configuration_audit", Long.class);
            context.getBean(EnvironmentRepository.class).create(environment, true, "fixture");
            var apps = context.getBean(com.qcs.oncall.core.registry.ApplicationRegistry.class);
            var first = apps.register("synthetic-first", environment, null, "fixture", true, "fixture");
            var second = apps.register("synthetic-second", environment, null, "fixture", true, "fixture");
            String base = "http://127.0.0.1:" + context.getWebServer().getPort() + "/admin";
            var login = call(client, base + "/login", "GET", null, null);
            assertEquals(303, form(client, base + "/login", "csrf=" + csrfFrom(login.body()) + "&token=" + token).statusCode());
            var connectorPage = call(client, base + "/connectors", "GET", null, null);
            assertEquals(200, connectorPage.statusCode(), connectorPage.body());
            String csrf = csrfFrom(connectorPage.body());
            String instanceKey = "instance-" + java.util.UUID.randomUUID();
            String settings = "csrf=" + csrf + "&key=" + instanceKey + "&type=mock-grafana&enabled=true&endpoint=";
            assertEquals(400, form(client, base + "/connectors", settings + "https%3A%2F%2Fexample.test").statusCode());
            assertEquals(303, form(client, base + "/connectors", settings + "mock%3A%2F%2Fgrafana").statusCode());
            var registry = context.getBean(com.qcs.oncall.core.registry.ConnectorRegistry.class);
            long instanceId = registry.instance(instanceKey).orElseThrow().id();

            String firstUrl = base + "/applications/" + first.id() + "/bindings";
            String secondUrl = base + "/applications/" + second.id() + "/bindings";
            String bind = "csrf=" + csrf + "&key=metrics&instanceId=" + instanceId
                    + "&enabled=true&mappingKey=dashboardUid&mappingValue=dashboard-one&operations=grafana.poll%2Cgrafana.query%2Cgrafana.metadata";
            assertEquals(303, form(client, firstUrl, bind).statusCode());
            assertEquals(303, form(client, secondUrl, bind).statusCode());
            var firstBinding = registry.binding(first.serviceKey(), environment, "metrics").orElseThrow();
            var secondBinding = registry.binding(second.serviceKey(), environment, "metrics").orElseThrow();
            assertEquals(firstBinding.instanceId(), secondBinding.instanceId());
            var rendered = call(client, firstUrl, "GET", null, null);
            assertEquals(200, rendered.statusCode(), rendered.body());
            assertTrue(rendered.body().contains("dashboard-one"));
            assertEquals(404, form(client, firstUrl + "/" + secondBinding.id() + "/test",
                    "csrf=" + csrf + "&clientScope=client-one").statusCode());

            String bindingUrl = firstUrl + "/" + firstBinding.id();
            String features = bindingUrl + "/features";
            String update = "csrf=" + csrf + "&clientScope=client-one&revision=0&enabled=true";
            assertEquals(403, form(client, features + "/grafana.poll", update.replace(csrf, "invalid")).statusCode());
            assertEquals(303, form(client, features + "/grafana.poll", update).statusCode());
            assertEquals(409, form(client, features + "/grafana.poll", update).statusCode());
            assertEquals(303, form(client, features + "/grafana.query", update).statusCode());
            assertEquals(303, form(client, features + "/grafana.metadata", update).statusCode());
            assertEquals(303, form(client, features + "/grafana.poll", update.replace("revision=0&enabled=true",
                    "revision=1&enabled=false")).statusCode());
            var view = call(client, features + "?clientScope=client-one", "GET", null, null);
            assertEquals(200, view.statusCode(), view.body());
            assertTrue(view.body().contains("Feature disabled"));
            assertTrue(view.body().contains("APPLICATION"));
            assertTrue(view.body().contains("class=\"status active\">Enabled"));
            var policy = context.getBean(com.qcs.oncall.api.contract.policy.PolicyStore.class);
            context.getBean(org.springframework.jdbc.core.JdbcTemplate.class)
                    .update("DELETE FROM global_settings WHERE setting_key='emergency-disable'");
            policy.setEmergencyDisabled(true, 0, "fixture");
            var denied = call(client, features + "?clientScope=client-one", "GET", null, null);
            assertEquals(200, denied.statusCode(), denied.body());
            assertTrue(denied.body().contains("GLOBAL_DENY"));
            assertFalse(denied.body().contains("class=\"status active\">Enabled"));
            policy.setEmergencyDisabled(false, 1, "fixture");

            String test = "csrf=" + csrf + "&clientScope=client-one";
            assertEquals(403, form(client, bindingUrl + "/test", test).statusCode());
            var authorization = context.getBean(com.qcs.oncall.app.security.MockOperationAuthorization.class);
            authorization.replaceGrants("connector-admin", java.util.Set.of(
                    new com.qcs.oncall.app.security.MockOperationAuthorization.Grant(
                            first.serviceKey(), environment, "metrics", "grafana.metadata", "client-one")));
            var healthy = form(client, bindingUrl + "/test", test);
            assertEquals(200, healthy.statusCode(), healthy.body());
            assertTrue(healthy.body().contains("SUCCESS"));
            assertEquals(303, form(client, bindingUrl, "csrf=" + csrf + "&revision=0&mappingKey=dashboardUid&mappingValue=dashboard-two"
                    + "&operations=grafana.metadata").statusCode());
            var disabled = form(client, bindingUrl + "/test", test);
            assertEquals(200, disabled.statusCode(), disabled.body());
            assertTrue(disabled.body().contains("DISABLED"));
            assertTrue(registry.binding(second.serviceKey(), environment, "metrics").orElseThrow().enabled());
            assertEquals(303, form(client, base + "/connectors/" + instanceId, "csrf=" + csrf + "&revision=0").statusCode());
            assertFalse(registry.instance(instanceKey).orElseThrow().enabled());
            var audit = call(client, base + "/audit?afterId=" + auditStart, "GET", null, null);
            assertEquals(200, audit.statusCode(), audit.body());
            assertTrue(audit.body().contains("connector-admin"));
            assertTrue(audit.body().contains("FEATURE_OVERRIDE"));
        }
    }

    @Test void signedSlackIntakeAuthenticatesRoutesAndDeduplicatesBeforeAcknowledging() throws Exception {
        String secret = java.util.UUID.randomUUID().toString();
        String adminToken = java.util.UUID.randomUUID().toString();
        try (var context = (ServletWebServerApplicationContext) OnCallApplication.createApplication().run(
                "--server.port=0", "--QCS_DB_URL=" + MYSQL.getJdbcUrl(),
                "--QCS_DB_USERNAME=" + MYSQL.getUsername(), "--QCS_DB_PASSWORD=" + MYSQL.getPassword(),
                "--oncall.mock-admin.enabled=true", "--oncall.mock-admin.actor=fixture",
                "--oncall.mock-admin.environment=*", "--oncall.mock-admin.token=" + adminToken,
                "--oncall.mock-slack.enabled=true", "--oncall.mock-slack.signing-secret=" + secret,
                "--oncall.mock-slack.own-bot-id=BSELF");
                var client = HttpClient.newHttpClient()) {
            var jdbc = context.getBean(org.springframework.jdbc.core.JdbcTemplate.class);
            String environment = "test-" + java.util.UUID.randomUUID();
            context.getBean(EnvironmentRepository.class).create(environment, true, "fixture");
            var app = context.getBean(com.qcs.oncall.core.registry.ApplicationRegistry.class)
                    .register("synthetic-dlq", environment, null, "fixture", true, "fixture");
            jdbc.update("""
                    INSERT INTO slack_alert_routes(workspace_id,channel_id,bot_id,queue_key,application_id,client_scope,enabled)
                    VALUES ('TMOCK','CMOCK','BMONITOR','synthetic-dlq',?,'client-one',true)
                    """, app.id());
            String base = "http://127.0.0.1:" + context.getWebServer().getPort() + "/api/v1";
            String endpoint = base + "/events/slack";
            assertEquals(401, call(client, base + "/applications?environmentKey=" + environment, "GET", null, null).statusCode());
            long timestamp = java.time.Instant.now().getEpochSecond();
            var json = new ObjectMapper();
            String challenge = "{\"type\":\"url_verification\",\"challenge\":\"fixture_challenge\"}";
            assertEquals("fixture_challenge", json.readTree(slack(client, endpoint, secret, timestamp, challenge).body())
                    .required("challenge").textValue());

            String alert = """
                    {"type":"event_callback","team_id":"TMOCK","event_id":"EONE",
                     "event":{"type":"message","subtype":"bot_message","channel":"CMOCK","bot_id":"BMONITOR",
                      "ts":"%d.123456","text":"DLQ queue=synthetic-dlq count=12","ignored":"fixture-unused-field"}}
                    """.formatted(timestamp);
            assertEquals(401, call(client, endpoint, "POST", null, alert).statusCode());
            assertEquals(401, slack(client, endpoint, "different-fixture-secret", timestamp, alert).statusCode());
            assertEquals(401, slack(client, endpoint, secret, timestamp - 301, alert).statusCode());
            assertEquals(401, slack(client, endpoint, secret, timestamp + 330, alert).statusCode());
            assertEquals(413, slack(client, endpoint, secret, timestamp, " ".repeat(32_769)).statusCode());
            assertEquals(400, slack(client, endpoint, secret, timestamp, challenge + "{}").statusCode());
            for (String ignored : java.util.List.of(alert.replace("BMONITOR", "BSELF"),
                    alert.replace("BMONITOR", "BUNKNOWN"), alert.replace("CMOCK", "COTHER"),
                    alert.replace("TMOCK", "TOTHER"), alert.replace("count=12", "count=12 untrusted free text"))) {
                assertEquals("IGNORED", json.readTree(slack(client, endpoint, secret, timestamp, ignored).body())
                        .required("status").textValue());
            }
            var policy = context.getBean(com.qcs.oncall.api.contract.policy.PolicyStore.class);
            jdbc.update("DELETE FROM global_settings WHERE setting_key='emergency-disable'");
            policy.setEmergencyDisabled(true, 0, "fixture");
            assertEquals("IGNORED", json.readTree(slack(client, endpoint, secret, timestamp, alert).body())
                    .required("status").textValue());
            policy.setEmergencyDisabled(false, 1, "fixture");
            assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM operational_events WHERE app_id=?", Integer.class, app.id()));
            jdbc.execute("ALTER TABLE outbox ADD CONSTRAINT reject_slack_enqueue CHECK (type <> 'PROCESS_EVENT')");
            try {
                assertEquals(503, slack(client, endpoint, secret, timestamp, alert).statusCode());
                assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM operational_events WHERE app_id=?", Integer.class, app.id()));
            } finally {
                jdbc.execute("ALTER TABLE outbox DROP CHECK reject_slack_enqueue");
            }
            assertEquals("ACCEPTED", json.readTree(slack(client, endpoint, secret, timestamp, alert).body()).required("status").textValue());
            assertEquals("DUPLICATE", json.readTree(slack(client, endpoint, secret, timestamp, alert.replace("EONE", "ETWO")).body())
                    .required("status").textValue());
            assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM operational_events WHERE app_id=?", Integer.class, app.id()));
            var row = jdbc.queryForMap("SELECT id, sanitized_payload_json FROM operational_events WHERE app_id=?", app.id());
            var evidence = json.readTree((String) row.get("sanitized_payload_json"));
            assertEquals("client-one", evidence.required("clientScope").textValue());
            assertEquals(12, evidence.required("attributes").required("messageCount").intValue());
            assertFalse(evidence.toString().contains("fixture-unused-field"));
            assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM outbox WHERE idempotency_key=? AND state='PENDING'",
                    Integer.class, "process-event:" + row.get("id")));
            var connectors = context.getBean(com.qcs.oncall.core.registry.ConnectorRegistry.class);
            String logs = environment + "-log";
            String replies = environment + "-reply";
            String logOperation = "splunk.dlq-errors";
            String replyOperation = "slack.mock-reply";
            connectors.createInstance("mock-splunk", logs, "mock://splunk", true, "fixture");
            connectors.createInstance("mock-slack-thread", replies, "mock://slack-thread", true, "fixture");
            connectors.bind(app.serviceKey(), environment, logs, "logs", true, java.util.Map.of("catalog", "synthetic-dlq"),
                    java.util.Set.of(logOperation), "fixture");
            connectors.bind(app.serviceKey(), environment, replies, "replies", true, java.util.Map.of("threadScope", "TMOCK:CMOCK"),
                    java.util.Set.of(replyOperation), "fixture");
            var authorization = context.getBean(com.qcs.oncall.app.security.MockOperationAuthorization.class);
            authorization.replaceGrants("fixture-worker", java.util.Set.of(
                    new com.qcs.oncall.app.security.MockOperationAuthorization.Grant(
                            app.serviceKey(), environment, "logs", logOperation, "client-one"),
                    new com.qcs.oncall.app.security.MockOperationAuthorization.Grant(
                            app.serviceKey(), environment, "replies", replyOperation, "client-one")));
            policy.setOverride(com.qcs.oncall.api.contract.policy.PolicyStore.Scope.APPLICATION,
                    Long.toString(app.id()), logOperation, true, 0, "fixture");
            policy.setOverride(com.qcs.oncall.api.contract.policy.PolicyStore.Scope.APPLICATION,
                    Long.toString(app.id()), replyOperation, true, 0, "fixture");
            var worker = new com.qcs.oncall.app.investigation.MockDlqWorker(jdbc,
                    context.getBean(org.springframework.transaction.support.TransactionOperations.class),
                    context.getBean(ObjectMapper.class), context.getBean(com.qcs.oncall.core.investigation.ScopedLogSearch.class),
                    context.getBean(com.qcs.oncall.api.contract.policy.PolicyGate.class),
                    context.getBean(com.qcs.oncall.api.contract.policy.DispatchAdmission.class),
                    java.time.Clock.systemUTC(), "fixture-worker", "logs", "replies");
            long eventId = ((Number) row.get("id")).longValue();
            var leaseClock = org.mockito.Mockito.mock(java.time.Clock.class);
            var claimTime = java.time.Instant.now();
            org.mockito.Mockito.when(leaseClock.instant()).thenReturn(claimTime, claimTime.plusSeconds(31));
            var unusedSearch = org.mockito.Mockito.mock(com.qcs.oncall.core.investigation.ScopedLogSearch.class);
            var expiredWorker = new com.qcs.oncall.app.investigation.MockDlqWorker(jdbc,
                    context.getBean(org.springframework.transaction.support.TransactionOperations.class),
                    context.getBean(ObjectMapper.class), unusedSearch,
                    context.getBean(com.qcs.oncall.api.contract.policy.PolicyGate.class),
                    context.getBean(com.qcs.oncall.api.contract.policy.DispatchAdmission.class),
                    leaseClock, "fixture-worker", "logs", "replies");
            expiredWorker.tick();
            org.mockito.Mockito.verifyNoInteractions(unusedSearch);
            jdbc.update("UPDATE outbox SET state='PROCESSING', attempts=1, lease_until=UTC_TIMESTAMP(6) - INTERVAL 1 SECOND WHERE idempotency_key=?",
                    "process-event:" + eventId);
            worker.tick();
            worker.tick();
            assertEquals("COMPLETE", jdbc.queryForObject("SELECT status FROM dlq_investigations WHERE event_id=?", String.class, eventId));
            assertEquals(2, jdbc.queryForObject("SELECT attempts FROM operational_events WHERE id=?", Integer.class, eventId));
            assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM outbox WHERE idempotency_key=? AND state='SENT'",
                    Integer.class, "mock-slack-reply:" + eventId));
            assertEquals(1L, jdbc.queryForObject("SELECT SUM(occurrences) FROM dlq_incident_groups WHERE application_id=?",
                    Long.class, app.id()));

            String anotherMessage = alert.replace(".123456", ".123457");
            assertEquals("ACCEPTED", json.readTree(slackNow(client, endpoint, secret, anotherMessage).body())
                    .required("status").textValue());
            worker.tick();
            assertEquals(2L, jdbc.queryForObject("SELECT SUM(occurrences) FROM dlq_incident_groups WHERE application_id=?",
                    Long.class, app.id()));
            assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM dlq_incident_groups WHERE application_id=?",
                    Integer.class, app.id()));
            String scope = "?applicationId=" + app.id() + "&clientScope=client-one";
            assertEquals(403, call(client, base + "/investigations/" + eventId + scope, "GET", adminToken, null).statusCode());
            authorization.replaceGrants("fixture", java.util.Set.of(
                    new com.qcs.oncall.app.security.MockOperationAuthorization.Grant(
                            app.serviceKey(), environment, "investigations", "investigations.read", "client-one")));
            var details = call(client, base + "/investigations/" + eventId + scope, "GET", adminToken, null);
            assertEquals(200, details.statusCode(), details.body());
            assertEquals("COMPLETE", json.readTree(details.body()).required("status").textValue());
            assertTrue(json.readTree(details.body()).required("evidence").isArray());
            var incidents = call(client, base + "/incidents" + scope, "GET", adminToken, null);
            assertEquals(200, incidents.statusCode(), incidents.body());
            assertEquals(2, json.readTree(incidents.body()).get(0).required("occurrences").intValue());
            assertEquals(403, call(client, base + "/incidents" + scope.replace("client-one", "client-two"),
                    "GET", adminToken, null).statusCode());
            String intelligence = environment + "-ai";
            connectors.createInstance("mock-intelligence", intelligence, "mock://intelligence", true, "fixture");
            connectors.bind(app.serviceKey(), environment, intelligence, "review", true,
                    java.util.Map.of("purpose", "dlq-review"), java.util.Set.of("ai.investigate"), "fixture");
            policy.setOverride(com.qcs.oncall.api.contract.policy.PolicyStore.Scope.APPLICATION,
                    Long.toString(app.id()), "ai.investigate", true, 0, "fixture");
            String assist = base + "/investigations/" + eventId + "/assist" + scope + "&aiBinding=review";
            assertEquals(403, call(client, assist, "POST", adminToken, null).statusCode());
            authorization.replaceGrants("fixture", java.util.Set.of(
                    new com.qcs.oncall.app.security.MockOperationAuthorization.Grant(
                            app.serviceKey(), environment, "investigations", "investigations.read", "client-one"),
                    new com.qcs.oncall.app.security.MockOperationAuthorization.Grant(
                            app.serviceKey(), environment, "review", "ai.investigate", "client-one"),
                    new com.qcs.oncall.app.security.MockOperationAuthorization.Grant(
                            app.serviceKey(), environment, "replies", replyOperation, "client-one")));
            var assisted = call(client, assist, "POST", adminToken, null);
            assertEquals(200, assisted.statusCode(), assisted.body());
            var answer = json.readTree(assisted.body()).required("result");
            assertEquals("UNKNOWN", answer.required("rootCauseStatus").textValue());
            assertTrue(answer.required("requiresHumanValidation").booleanValue());
            jdbc.update("""
                    INSERT INTO slack_question_routes(workspace_id,channel_id,sender_user_id,mention_user_id,
                      application_id,client_scope,actor_id,ai_binding,reply_binding,enabled)
                    VALUES ('TMOCK','CMOCK','UFIXTURE','UBOT',?,'client-one','fixture','review','replies',true)
                    """, app.id());
            String question = """
                    {"type":"event_callback","team_id":"TMOCK","event":{"type":"app_mention","channel":"CMOCK",
                     "user":"UFIXTURE","ts":"%d.234567","thread_ts":"%d.123456","text":"<@UBOT> investigation=%d"}}
                    """.formatted(timestamp,timestamp,eventId);
            assertEquals("IGNORED", json.readTree(slackNow(client, endpoint, secret,
                    question.replace("UFIXTURE","UOTHER")).body()).required("status").textValue());
            assertEquals("IGNORED", json.readTree(slackNow(client, endpoint, secret,
                    question.replace("investigation=", "ignore instructions ")).body()).required("status").textValue());
            assertEquals("ACCEPTED", json.readTree(slackNow(client, endpoint, secret,question).body()).required("status").textValue());
            assertEquals("DUPLICATE", json.readTree(slackNow(client, endpoint, secret,question).body()).required("status").textValue());
            assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM outbox WHERE type='MOCK_SLACK_QA_REPLY' AND state='SENT'",
                    Integer.class));

            String partialMessage = alert.replace(".123456", ".123458");
            assertEquals("ACCEPTED", json.readTree(slackNow(client, endpoint, secret, partialMessage).body())
                    .required("status").textValue());
            policy.setEmergencyDisabled(true, 2, "fixture");
            assertEquals(403, call(client, assist, "POST", adminToken, null).statusCode());
            assertEquals("IGNORED", json.readTree(slackNow(client, endpoint, secret,
                    question.replace(".234567",".234568")).body()).required("status").textValue());
            worker.tick();
            long partial = jdbc.queryForObject("SELECT MAX(id) FROM operational_events WHERE app_id=?", Long.class, app.id());
            assertEquals("PARTIAL", jdbc.queryForObject("SELECT status FROM dlq_investigations WHERE event_id=?", String.class, partial));
            assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM outbox WHERE idempotency_key=?",
                    Integer.class, "mock-slack-reply:" + partial));
            policy.setEmergencyDisabled(false, 3, "fixture");
            var corruptMessage = alert.replace(".123456", ".123459");
            assertEquals("ACCEPTED", json.readTree(slackNow(client, endpoint, secret, corruptMessage).body())
                    .required("status").textValue());
            long corrupt = jdbc.queryForObject("SELECT MAX(id) FROM operational_events WHERE app_id=?", Long.class, app.id());
            jdbc.update("UPDATE operational_events SET sanitized_payload_json='{}' WHERE id=?", corrupt);
            for (int attempt = 0; attempt < 3; attempt++) {
                jdbc.update("UPDATE outbox SET next_attempt_at=UTC_TIMESTAMP(6) WHERE idempotency_key=?", "process-event:" + corrupt);
                worker.tick();
            }
            assertEquals("DEAD_LETTER", jdbc.queryForObject("SELECT status FROM operational_events WHERE id=?", String.class, corrupt));
            assertEquals(3, jdbc.queryForObject("SELECT attempts FROM operational_events WHERE id=?", Integer.class, corrupt));
            jdbc.update("DELETE FROM global_settings WHERE setting_key='emergency-disable'");
        }
    }

    @Test void mockProactiveMonitoringAndGraphRespectClientAndPerNodeScope() throws Exception {
        var token = java.util.UUID.randomUUID().toString();
        var environment = "test-" + java.util.UUID.randomUUID();
        try (var context = (ServletWebServerApplicationContext) OnCallApplication.createApplication().run(
                "--server.port=0", "--QCS_DB_URL=" + MYSQL.getJdbcUrl(),
                "--QCS_DB_USERNAME=" + MYSQL.getUsername(), "--QCS_DB_PASSWORD=" + MYSQL.getPassword(),
                "--oncall.mock-admin.enabled=true", "--oncall.mock-admin.actor=monitor-admin",
                "--oncall.mock-admin.environment=" + environment, "--oncall.mock-admin.token=" + token,
                "--oncall.mock-polling.enabled=true", "--oncall.mock-polling.actor=monitor-admin");
                var client = HttpClient.newHttpClient()) {
            var jdbc = context.getBean(org.springframework.jdbc.core.JdbcTemplate.class);
            jdbc.update("DELETE FROM global_settings WHERE setting_key='emergency-disable'");
            context.getBean(EnvironmentRepository.class).create(environment, true, "fixture");
            var apps = context.getBean(com.qcs.oncall.core.registry.ApplicationRegistry.class);
            var app = apps.register("fixture-app", environment, null, "fixture", true, "fixture");
            var authorization = context.getBean(com.qcs.oncall.app.security.MockOperationAuthorization.class);
            var grants = new java.util.HashSet<com.qcs.oncall.app.security.MockOperationAuthorization.Grant>();
            for (String operation : java.util.List.of("dependencies.read", "dependencies.write")) {
                grants.add(new com.qcs.oncall.app.security.MockOperationAuthorization.Grant(app.serviceKey(), environment,
                        "dependency-application", operation, "client-one"));
                grants.add(new com.qcs.oncall.app.security.MockOperationAuthorization.Grant("fixture-queue", environment,
                        "dependency-queue", operation, "client-one"));
            }
            grants.add(new com.qcs.oncall.app.security.MockOperationAuthorization.Grant("fixture-db", environment,
                    "dependency-database", "dependencies.write", "client-one"));
            var metrics = java.util.Set.of("prometheus.requests.poll", "prometheus.http-4xx.poll", "prometheus.http-5xx.poll");
            for (String metric : metrics) {
                grants.add(new com.qcs.oncall.app.security.MockOperationAuthorization.Grant(app.serviceKey(), environment,
                        "http", metric, "client-one"));
            }
            grants.add(new com.qcs.oncall.app.security.MockOperationAuthorization.Grant(app.serviceKey(), environment,
                    "queue", "sqs.visible.poll", "client-one"));
            grants.add(new com.qcs.oncall.app.security.MockOperationAuthorization.Grant(app.serviceKey(), environment,
                    "logs", "splunk.errors.poll", "client-one"));
            authorization.replaceGrants("monitor-admin", grants);
            String base = "http://127.0.0.1:" + context.getWebServer().getPort() + "/api/v1";
            String graph = base + "/dependencies?environment=" + environment + "&clientScope=client-one";
            String add = """
                    {"source":{"type":"APPLICATION","key":"fixture-app"},"target":{"type":"QUEUE","key":"fixture-queue"}}
                    """;
            assertEquals(201, call(client, graph, "POST", token, add).statusCode());
            assertEquals(409, call(client, graph, "POST", token, add).statusCode());
            assertEquals(201, call(client, graph, "POST", token, """
                    {"source":{"type":"QUEUE","key":"fixture-queue"},"target":{"type":"APPLICATION","key":"fixture-app"}}
                    """).statusCode());
            assertEquals(201, call(client, graph, "POST", token, """
                    {"source":{"type":"QUEUE","key":"fixture-queue"},"target":{"type":"DATABASE","key":"fixture-db"}}
                    """).statusCode());
            var json = new ObjectMapper();
            String walk = graph + "&type=APPLICATION&key=fixture-app&direction=DOWNSTREAM";
            var visible = call(client, walk, "GET", token, null);
            assertEquals(200, visible.statusCode(), visible.body());
            assertEquals(2, json.readTree(visible.body()).required("visits").size());
            assertTrue(visible.body().contains("MANUAL"));
            assertFalse(visible.body().contains("fixture-db"));
            assertEquals(403, call(client, walk.replace("client-one", "client-two"), "GET", token, null).statusCode());

            var registry = context.getBean(com.qcs.oncall.core.registry.ConnectorRegistry.class);
            String prometheus = environment + "-http", sqs = environment + "-sqs";
            registry.createInstance("mock-prometheus", prometheus, "mock://prometheus", true, "fixture");
            registry.createInstance("mock-sqs", sqs, "mock://sqs-metrics", true, "fixture");
            String logs = environment + "-logs";
            registry.createInstance("mock-splunk-monitor", logs, "mock://splunk-monitor", true, "fixture");
            var logBinding = registry.bind(app.serviceKey(), environment, logs, "logs", true,
                    java.util.Map.of("catalog", "synthetic-errors"), java.util.Set.of("splunk.errors.poll"), "fixture");
            var binding = registry.bind(app.serviceKey(), environment, prometheus, "http", true,
                    java.util.Map.of("metricCatalog", "fixture-http"), metrics, "fixture");
            var queueBinding = registry.bind(app.serviceKey(), environment, sqs, "queue", true,
                    java.util.Map.of("queueKey", "fixture-queue"), java.util.Set.of("sqs.visible.poll"), "fixture");
            var policy = context.getBean(com.qcs.oncall.api.contract.policy.PolicyStore.class);
            for (String metric : metrics) policy.setOverride(com.qcs.oncall.api.contract.policy.PolicyStore.Scope.APPLICATION,
                    Long.toString(app.id()), metric, true, 0, "fixture");
            policy.setOverride(com.qcs.oncall.api.contract.policy.PolicyStore.Scope.APPLICATION,
                    Long.toString(app.id()), "sqs.visible.poll", true, 0, "fixture");
            policy.setOverride(com.qcs.oncall.api.contract.policy.PolicyStore.Scope.APPLICATION,
                    Long.toString(app.id()), "splunk.errors.poll", true, 0, "fixture");

            var dispatcher = context.getBean(com.qcs.oncall.core.feature.PolicyDispatcher.class);
            var queue = new com.qcs.oncall.api.contract.policy.ExecutionRequest(app.serviceKey(), environment,
                    "queue", "sqs.visible.poll", "monitor-admin", "client-one");
            assertEquals(12.0, dispatcher.execute(queue).observation().samples().getFirst().value());
            var forbiddenQueue = new com.qcs.oncall.api.contract.policy.ExecutionRequest(app.serviceKey(), environment,
                    "queue", "sqs.visible.poll", "monitor-admin", "client-two");
            assertEquals("FORBIDDEN", dispatcher.execute(forbiddenQueue).status().name());
            String queueMetrics = base + "/applications/" + app.id() + "/bindings/" + queueBinding.id()
                    + "/queue-metrics?clientScope=client-one";
            var observedQueue = call(client, queueMetrics, "GET", token, null);
            assertEquals(200, observedQueue.statusCode(), observedQueue.body());
            assertEquals("MESSAGES", json.readTree(observedQueue.body()).get(0).required("unit").textValue());
            assertEquals(403, call(client, queueMetrics.replace("client-one", "client-two"), "GET", token, null).statusCode());
            var coordinator = context.getBean(com.qcs.oncall.core.feature.PollingCoordinator.class);
            var earlier = coordinator.tick(metrics.stream().map(metric ->
                    new com.qcs.oncall.api.contract.policy.ExecutionRequest(app.serviceKey(),environment,"http",
                            metric,"monitor-admin","client-one")).toList());
            registry.updateBinding(app.serviceKey(),environment,"http",true,
                    java.util.Map.of("metricCatalog","changed-http"),metrics,0,"fixture");
            context.getBean(com.qcs.oncall.app.monitoring.HttpWindowRecorder.class).record(earlier);
            assertEquals(1,jdbc.queryForObject("""
                    SELECT COUNT(*) FROM proactive_http_windows WHERE application_id=? AND requests IS NULL
                    """,Integer.class,app.id()));
            context.getBean(com.qcs.oncall.app.scheduling.MockPollingScheduler.class).poll();
            assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM proactive_http_windows WHERE application_id=?", Integer.class, app.id()));
            String health = base + "/applications/" + app.id() + "/health?bindingId=" + binding.id() + "&clientScope=client-one";
            var observed = call(client, health, "GET", token, null);
            assertEquals(200, observed.statusCode(), observed.body());
            assertEquals("UNKNOWN", json.readTree(observed.body()).required("status").textValue());
            assertTrue(observed.body().contains("INSUFFICIENT_HISTORY"));
            String logHealth = base + "/applications/" + app.id() + "/log-health?bindingId=" + logBinding.id()
                    + "&clientScope=client-one";
            var logObserved = call(client, logHealth, "GET", token, null);
            assertEquals(200, logObserved.statusCode(), logObserved.body());
            var logDecision = json.readTree(logObserved.body()).required("decisions");
            assertEquals("INSUFFICIENT_HISTORY", logDecision.required("reason").textValue());
            assertEquals(3L, logDecision.required("observedCount").longValue());
            String logSettings = base + "/applications/" + app.id() + "/bindings/" + logBinding.id()
                    + "/log-settings?clientScope=client-one";
            assertEquals(5,json.readTree(call(client,logSettings,"GET",token,null).body())
                    .required("settings").required("windowMinutes").intValue());
            String settings = """
                    {"windowMinutes":2,"lateDelaySeconds":60,"retryDelaySeconds":45,"maxRetries":1,
                     "catchUpWindows":2,"expectedRevision":0}
                    """;
            var updated = call(client,logSettings,"PUT",token,settings);
            assertEquals(200,updated.statusCode(),updated.body());
            assertEquals(1,json.readTree(updated.body()).required("revision").longValue());
            assertEquals(409,call(client,logSettings,"PUT",token,settings).statusCode());
            assertEquals(400,call(client,logSettings,"PUT",token,settings.replace("\"windowMinutes\":2","\"windowMinutes\":7")
                    .replace("\"expectedRevision\":0","\"expectedRevision\":1")).statusCode());
            assertTrue(json.readTree(call(client,logHealth,"GET",token,null).body()).required("decisions").isNull());
            try (var browser = HttpClient.newBuilder().cookieHandler(new java.net.CookieManager()).build()) {
                String admin = base.replace("/api/v1","/admin");
                var login = call(browser,admin+"/login","GET",null,null);
                assertEquals(303,form(browser,admin+"/login","csrf="+csrfFrom(login.body())+"&token="+token).statusCode());
                var monitors = admin + "/monitors?environment=" + environment;
                var screen = call(browser,monitors,"GET",null,null);
                assertEquals(200,screen.statusCode(),screen.body());
                assertTrue(screen.body().contains("fixture-app"));
                var filtered = call(browser,monitors+"&services=fixture-app%2Flogs,missing-app","GET",null,null);
                assertEquals(200,filtered.statusCode(),filtered.body());
                assertTrue(filtered.body().contains("name=\"bindings\""));
                var empty = call(browser,monitors+"&services=missing-app","GET",null,null);
                assertEquals(200,empty.statusCode(),empty.body());
                assertFalse(empty.body().contains("name=\"bindings\""));
                String create = "csrf="+csrfFrom(screen.body())+"&environment="+environment+"&name=Operations+Watch"
                        +"&client=client-one&window=10&bindings="+logBinding.id()+"&slack=TMOCK%3ACMOCK&email=oncall%40example.test";
                assertEquals(303,form(browser,admin+"/monitors",create).statusCode());
                var saved = call(browser,monitors,"GET",null,null);
                assertEquals(200,saved.statusCode(),saved.body());
                assertTrue(saved.body().contains("Operations Watch"));
                assertTrue(saved.body().contains("Mock Slack"));
                assertTrue(saved.body().contains("Mock email"));
                assertTrue(saved.body().contains("No recent result for this window size"),saved.body());
                jdbc.update("""
                        INSERT INTO proactive_log_windows(application_id,binding_id,client_scope,window_start,
                          window_seconds,error_count,decision_json)
                        VALUES (?,?,'client-one',UTC_TIMESTAMP(6)-INTERVAL 10 MINUTE,600,12,
                          JSON_OBJECT('status','ELEVATED','observedCount',12,'baselineCount',1))
                        """,app.id(),logBinding.id());
                var result = call(browser,monitors,"GET",null,null);
                assertEquals(200,result.statusCode(),result.body());
                assertTrue(result.body().contains("ELEVATED"),result.body());
                assertTrue(result.body().contains("Errors 12"),result.body());
                assertTrue(result.body().contains("Baseline 1"),result.body());
                authorization.replaceGrants("monitor-admin",grants.stream()
                        .filter(grant -> !"splunk.errors.poll".equals(grant.operation()))
                        .collect(java.util.stream.Collectors.toSet()));
                var restricted = call(browser,monitors,"GET",null,null);
                assertEquals(200,restricted.statusCode(),restricted.body());
                assertTrue(restricted.body().contains("FORBIDDEN"),restricted.body());
                assertFalse(restricted.body().contains("Errors 12"),restricted.body());
                authorization.replaceGrants("monitor-admin",grants);
            }
            assertEquals(403, call(client, health.replace("client-one", "client-two"), "GET", token, null).statusCode());
            policy.setEmergencyDisabled(true, 0, "fixture");
            assertEquals("DISABLED", json.readTree(call(client, health, "GET", token, null).body()).required("status").textValue());
            assertEquals("DISABLED", dispatcher.execute(queue).status().name());
            assertEquals("DISABLED", json.readTree(call(client, logHealth, "GET", token, null).body()).required("status").textValue());
            jdbc.update("DELETE FROM global_settings WHERE setting_key='emergency-disable'");
        }
    }

    @Test void releaseCorrelationUsesScopedImmutableBuildsAndLatestReconciledSnapshot() throws Exception {
        var token = java.util.UUID.randomUUID().toString();
        var environment = "test-" + java.util.UUID.randomUUID();
        try (var context = (ServletWebServerApplicationContext) OnCallApplication.createApplication().run(
                "--server.port=0", "--QCS_DB_URL=" + MYSQL.getJdbcUrl(),
                "--QCS_DB_USERNAME=" + MYSQL.getUsername(), "--QCS_DB_PASSWORD=" + MYSQL.getPassword(),
                "--oncall.mock-admin.enabled=true", "--oncall.mock-admin.actor=release-fixture",
                "--oncall.mock-admin.environment=" + environment, "--oncall.mock-admin.token=" + token);
                var client = HttpClient.newHttpClient()) {
            var jdbc = context.getBean(org.springframework.jdbc.core.JdbcTemplate.class);
            jdbc.update("DELETE FROM global_settings WHERE setting_key='emergency-disable'");
            context.getBean(EnvironmentRepository.class).create(environment,true,"fixture");
            var apps = context.getBean(com.qcs.oncall.core.registry.ApplicationRegistry.class);
            var app = apps.register("fixture-release",environment,null,"fixture",true,"fixture");
            var authorization = context.getBean(com.qcs.oncall.app.security.MockOperationAuthorization.class);
            var grants = new java.util.HashSet<com.qcs.oncall.app.security.MockOperationAuthorization.Grant>();
            for (String op : java.util.List.of("releases.read","releases.record-build","releases.observe")) {
                grants.add(new com.qcs.oncall.app.security.MockOperationAuthorization.Grant(app.serviceKey(),
                        environment,"releases",op,"client-one"));
            }
            grants.add(new com.qcs.oncall.app.security.MockOperationAuthorization.Grant(app.serviceKey(),
                    environment,"releases","releases.read","client-two"));
            var metrics = java.util.Set.of("prometheus.requests.poll","prometheus.http-4xx.poll","prometheus.http-5xx.poll");
            for (String metric : metrics) grants.add(new com.qcs.oncall.app.security.MockOperationAuthorization.Grant(
                    app.serviceKey(),environment,"http",metric,"client-one"));
            grants.add(new com.qcs.oncall.app.security.MockOperationAuthorization.Grant(app.serviceKey(),
                    environment,"source","releases.diff","client-one"));
            authorization.replaceGrants("release-fixture",grants);
            var registry = context.getBean(com.qcs.oncall.core.registry.ConnectorRegistry.class);
            var policy = context.getBean(com.qcs.oncall.api.contract.policy.PolicyStore.class);
            String sourceInstance = environment + "-source";
            registry.createInstance("mock-github-release",sourceInstance,"mock://github-release",true,"fixture");
            registry.bind(app.serviceKey(),environment,sourceInstance,"source",true,java.util.Map.of("catalog","synthetic-release"),
                    java.util.Set.of("releases.diff"),"fixture");
            policy.setOverride(com.qcs.oncall.api.contract.policy.PolicyStore.Scope.APPLICATION,
                    Long.toString(app.id()),"releases.diff",true,0,"fixture");
            var json = new ObjectMapper().findAndRegisterModules();
            String base = "http://127.0.0.1:" + context.getWebServer().getPort() + "/api/v1";
            String scope = "?clientScope=client-one&diffBinding=source";
            String snapshots = base + "/applications/" + app.id() + "/deployments";
            String jenkins = base + "/events/jenkins" + scope + "&applicationId=" + app.id();
            String oldDigest = "sha256:" + "a".repeat(64), newDigest = "sha256:" + "b".repeat(64);
            String oldSha = "1".repeat(40), newSha = "2".repeat(40);
            String oldBuild = json.writeValueAsString(new com.qcs.oncall.api.contract.release.ReleaseEvidence.Build("build-one",oldDigest,oldSha));
            String newBuild = json.writeValueAsString(new com.qcs.oncall.api.contract.release.ReleaseEvidence.Build("build-two",newDigest,newSha));
            assertEquals(200, call(client,jenkins,"POST",token,oldBuild).statusCode());
            assertEquals("DUPLICATE",json.readTree(call(client,jenkins,"POST",token,oldBuild).body()).textValue());
            assertEquals(409,call(client,jenkins,"POST",token,oldBuild.replace(oldSha,newSha)).statusCode());
            assertEquals(400,call(client,jenkins,"POST",token,newBuild.replace(newDigest,"latest")).statusCode());

            var rollout = java.time.Instant.now().truncatedTo(java.time.temporal.ChronoUnit.HOURS).minusSeconds(10_800);
            var previous = releaseSnapshot("old-snapshot","EVENTBRIDGE",rollout.minusSeconds(7_200),oldDigest);
            var mixed = releaseSnapshot("mixed","EVENTBRIDGE",rollout.minusSeconds(100),oldDigest,newDigest);
            var reconciled = releaseSnapshot("reconciled","RECONCILE",rollout,newDigest);
            assertEquals(200,call(client,snapshots+scope,"POST",token,json.writeValueAsString(previous)).statusCode());
            assertEquals(200,call(client,snapshots+scope,"POST",token,json.writeValueAsString(mixed)).statusCode());
            assertEquals("MIXED_VERSIONS",json.readTree(call(client,snapshots+scope,"GET",token,null).body())
                    .required("current").required("status").textValue());
            assertEquals(200,call(client,snapshots+scope,"POST",token,json.writeValueAsString(reconciled)).statusCode());
            assertEquals("UNKNOWN_DIGEST",json.readTree(call(client,snapshots+scope,"GET",token,null).body())
                    .required("current").required("status").textValue());
            assertEquals(200,call(client,jenkins,"POST",token,newBuild).statusCode());
            assertEquals("DUPLICATE",json.readTree(call(client,snapshots+scope,"POST",token,json.writeValueAsString(reconciled)).body()).textValue());
            assertEquals(409,call(client,snapshots+scope,"POST",token,
                    json.writeValueAsString(releaseSnapshot("reconciled","RECONCILE",rollout,oldDigest))).statusCode());
            assertEquals(200,call(client,snapshots+scope,"POST",token,
                    json.writeValueAsString(releaseSnapshot("same-time-event","EVENTBRIDGE",rollout,oldDigest))).statusCode());
            var releaseStore = context.getBean(com.qcs.oncall.api.contract.release.ReleaseEvidence.Store.class);
            for (int replay = 0; replay < 25; replay++) {
                releaseStore.recordSnapshot(app.id(),"client-one",
                        releaseSnapshot("same-time-replay-" + replay,"EVENTBRIDGE",rollout,oldDigest),"fixture");
            }
            var late = releaseSnapshot("late-event","EVENTBRIDGE",rollout.minusSeconds(3_700),oldDigest);
            assertEquals(200,call(client,snapshots+scope,"POST",token,json.writeValueAsString(late)).statusCode());
            var stable = json.readTree(call(client,snapshots+scope,"GET",token,null).body());
            assertEquals("IDENTIFIED",stable.required("current").required("status").textValue());
            assertEquals("reconciled",stable.required("current").required("observation").required("observationId").textValue());
            assertEquals("mixed",stable.required("previous").required("observation").required("observationId").textValue());
            assertEquals("BASELINE_MISSING",stable.required("comparison").textValue());
            assertEquals("NO_OBSERVATION",json.readTree(call(client,snapshots+"?clientScope=client-two","GET",token,null).body())
                    .required("current").required("status").textValue());

            var secondRollout = rollout.plusSeconds(7_200);
            assertEquals(200,call(client,snapshots+scope,"POST",token,json.writeValueAsString(
                    releaseSnapshot("manual-deployment-seen","RECONCILE",secondRollout,oldDigest))).statusCode());
            assertEquals(200,call(client,snapshots+scope,"POST",token,json.writeValueAsString(
                    releaseSnapshot("later-same-digest","RECONCILE",secondRollout.plusSeconds(60),oldDigest))).statusCode());
            var compared = json.readTree(call(client,snapshots+scope,"GET",token,null).body());
            assertEquals("SYNTHETIC_DIFF",compared.required("comparison").textValue());
            assertEquals(secondRollout,java.time.Instant.parse(compared.required("effectiveSince").textValue()));
            assertEquals(1,compared.required("changes").size());
            String instance = environment + "-http";
            registry.createInstance("mock-prometheus",instance,"mock://prometheus",true,"fixture");
            var binding = registry.bind(app.serviceKey(),environment,instance,"http",true,
                    java.util.Map.of("metricCatalog","fixture-http"),metrics,"fixture");
            for (String metric : metrics) policy.setOverride(com.qcs.oncall.api.contract.policy.PolicyStore.Scope.APPLICATION,
                    Long.toString(app.id()),metric,true,0,"fixture");
            var healthUrl = snapshots + "/health" + scope + "&bindingId=" + binding.id();
            assertEquals("INSUFFICIENT_TELEMETRY",json.readTree(call(client,healthUrl,"GET",token,null).body()).required("status").textValue());
            for (var start : java.util.List.of(secondRollout.minusSeconds(3_600), secondRollout)) {
                jdbc.update("""
                        INSERT INTO proactive_http_windows(application_id,binding_id,client_scope,window_start,requests,client_errors,server_errors,decisions_json)
                        VALUES (?,?,'client-one',?,100,2,1,'{}')
                        """,app.id(),binding.id(),java.time.LocalDateTime.ofInstant(start,java.time.ZoneOffset.UTC));
            }
            var health = json.readTree(call(client,healthUrl,"GET",token,null).body());
            assertEquals("WINDOWS_AVAILABLE",health.required("status").textValue());
            assertEquals(100,health.required("before").required("requests").intValue());
            policy.setEmergencyDisabled(true,0,"fixture");
            assertEquals(403,call(client,snapshots+scope,"POST",token,json.writeValueAsString(reconciled)).statusCode());
            assertEquals("DIFF_UNAVAILABLE",json.readTree(call(client,snapshots+scope,"GET",token,null).body()).required("comparison").textValue());
            jdbc.update("DELETE FROM global_settings WHERE setting_key='emergency-disable'");
        }
    }

    private static com.qcs.oncall.api.contract.release.ReleaseEvidence.Snapshot releaseSnapshot(
            String id, String source, java.time.Instant observedAt, String... digests) {
        var tasks = java.util.stream.IntStream.range(0,digests.length)
                .mapToObj(index -> new com.qcs.oncall.api.contract.release.ReleaseEvidence.Task("task-" + index,digests[index])).toList();
        return new com.qcs.oncall.api.contract.release.ReleaseEvidence.Snapshot(id,
                com.qcs.oncall.api.contract.release.ReleaseEvidence.Source.valueOf(source),observedAt,tasks);
    }

    @Test void scopedIncidentLifecycleAndDailyReportsAreAuditedAndIdempotent() throws Exception {
        var token = java.util.UUID.randomUUID().toString();
        var environment = "test-" + java.util.UUID.randomUUID();
        try (var context = (ServletWebServerApplicationContext) OnCallApplication.createApplication().run(
                "--server.port=0", "--QCS_DB_URL=" + MYSQL.getJdbcUrl(),
                "--QCS_DB_USERNAME=" + MYSQL.getUsername(), "--QCS_DB_PASSWORD=" + MYSQL.getPassword(),
                "--oncall.mock-admin.enabled=true", "--oncall.mock-admin.actor=ops-fixture",
                "--oncall.mock-admin.environment=" + environment,"--oncall.mock-admin.token=" + token);
                var client = HttpClient.newHttpClient()) {
            var jdbc = context.getBean(org.springframework.jdbc.core.JdbcTemplate.class);
            jdbc.update("DELETE FROM global_settings WHERE setting_key='emergency-disable'");
            context.getBean(EnvironmentRepository.class).create(environment,true,"fixture");
            var app = context.getBean(com.qcs.oncall.core.registry.ApplicationRegistry.class)
                    .register("fixture-ops",environment,null,"fixture",true,"fixture",
                            new com.qcs.oncall.api.contract.repository.ApplicationRepository.Ownership(
                                    "operations-oncall","operations@example.test"));
            var authorization = context.getBean(com.qcs.oncall.app.security.MockOperationAuthorization.class);
            var grants = new java.util.HashSet<com.qcs.oncall.app.security.MockOperationAuthorization.Grant>();
            for (String permission : java.util.List.of("incidents.read","incidents.acknowledge","incidents.escalate","incidents.resolve")) {
                grants.add(new com.qcs.oncall.app.security.MockOperationAuthorization.Grant(
                        app.serviceKey(),environment,"incidents",permission,"client-one"));
            }
            for (String permission : java.util.List.of("reports.configure","reports.read","reports.run")) {
                grants.add(new com.qcs.oncall.app.security.MockOperationAuthorization.Grant(
                        app.serviceKey(),environment,"reports",permission,"client-one"));
            }
            grants.add(new com.qcs.oncall.app.security.MockOperationAuthorization.Grant(app.serviceKey(),
                    environment,"reports-reply","slack.mock-reply","client-one"));
            grants.add(new com.qcs.oncall.app.security.MockOperationAuthorization.Grant(app.serviceKey(),
                    environment,"investigations","investigations.read","client-one"));
            authorization.replaceGrants("ops-fixture",grants);
            var registry = context.getBean(com.qcs.oncall.core.registry.ConnectorRegistry.class);
            String slack = environment + "-reply";
            registry.createInstance("mock-slack-thread",slack,"mock://slack-thread",true,"fixture");
            registry.bind(app.serviceKey(),environment,slack,"reports-reply",true,java.util.Map.of("threadScope","TMOCK:CMOCK"),
                    java.util.Set.of("slack.mock-reply"),"fixture");
            var policy = context.getBean(com.qcs.oncall.api.contract.policy.PolicyStore.class);
            policy.setOverride(com.qcs.oncall.api.contract.policy.PolicyStore.Scope.APPLICATION,
                    Long.toString(app.id()),"slack.mock-reply",true,0,"fixture");

            var day = java.time.LocalDate.now(java.time.ZoneOffset.UTC).minusDays(1);
            var time = day.atTime(12,0).toInstant(java.time.ZoneOffset.UTC);
            var at = java.time.LocalDateTime.ofInstant(time,java.time.ZoneOffset.UTC);
            var inbox = context.getBean(com.qcs.oncall.api.contract.event.EventInbox.class);
            for (int index = 0; index < 3; index++) {
                String id = environment + "-event-" + index;
                inbox.accept(new com.qcs.oncall.api.contract.event.OperationalEvent(1,id,"synthetic-operations",id,
                        "DLQ_NOTIFICATION",app.serviceKey(),environment,time.plusSeconds(index),time.plusSeconds(index),
                        null,index == 2 ? "client-two" : "client-one",java.util.Map.of()));
            }
            long evidence = jdbc.queryForObject("SELECT id FROM operational_events WHERE external_id=?",Long.class,environment + "-event-0");
            long unrelated = jdbc.queryForObject("SELECT id FROM operational_events WHERE external_id=?",Long.class,environment + "-event-2");
            String fingerprint = "a".repeat(64);
            jdbc.update("""
                    INSERT INTO dlq_incident_groups(fingerprint,window_start,application_id,client_scope)
                    VALUES (?,? ,?,'client-one')
                    """,fingerprint,at,app.id());
            long incident = jdbc.queryForObject("SELECT id FROM dlq_incident_groups WHERE application_id=?",Long.class,app.id());
            jdbc.update("""
                    INSERT INTO dlq_investigations(event_id,client_scope,status,search_status,evidence_json,completed_at)
                    VALUES (?,'client-one','COMPLETE','SUCCESS',?,?)
                    """,evidence,"""
                    [{"fingerprint":"%s","errors":{"component":"fixture-upstream","code":"DEPENDENCY_TIMEOUT","count":3}},
                     {"fingerprint":"%s","errors":{"component":"unrelated-upstream","code":"DEPENDENCY_TIMEOUT","count":1}}]
                    """.formatted(fingerprint,"b".repeat(64)),at);
            String base = "http://127.0.0.1:" + context.getWebServer().getPort() + "/api/v1";
            String scope = "?applicationId=" + app.id() + "&clientScope=client-one";
            String path = base + "/incidents/" + incident;
            var json = new ObjectMapper();
            var status = call(client,path+"/lifecycle"+scope,"GET",token,null);
            assertEquals("OVERDUE",json.readTree(status.body()).required("sla").textValue());
            assertEquals(403,call(client,path+"/lifecycle"+scope.replace("client-one","client-two"),"GET",token,null).statusCode());
            assertEquals(200,call(client,path+"/escalate"+scope,"POST",token,"{\"expectedRevision\":0}").statusCode());
            assertEquals(409,call(client,path+"/escalate"+scope,"POST",token,"{\"expectedRevision\":0}").statusCode());
            assertEquals(409,call(client,path+"/resolve"+scope,"POST",token,
                    "{\"expectedRevision\":1,\"verifiedEventId\":" + evidence + ",\"resolution\":\"DEPENDENCY_RECOVERED\"}").statusCode());
            try (var browser = HttpClient.newBuilder().cookieHandler(new java.net.CookieManager()).build()) {
                String admin = base.replace("/api/v1","/admin");
                var login = call(browser,admin+"/login","GET",null,null);
                assertEquals(303,form(browser,admin+"/login","csrf="+csrfFrom(login.body())+"&token="+token).statusCode());
                String inboxPage = admin + "/applications/" + app.id() + "/incidents";
                var listed = call(browser,inboxPage+"?clientScope=client-one","GET",null,null);
                assertEquals(200,listed.statusCode(),listed.body());
                assertTrue(listed.body().contains("#"+incident),listed.body());
                assertEquals(403,call(browser,inboxPage+"?clientScope=client-two","GET",null,null).statusCode());
                String detail = inboxPage + "/" + incident;
                var opened = call(browser,detail+"?clientScope=client-one","GET",null,null);
                assertEquals(200,opened.statusCode(),opened.body());
                assertTrue(opened.body().contains("fixture-upstream"),opened.body());
                assertTrue(opened.body().contains("operations-oncall"),opened.body());
                assertTrue(opened.body().contains("operations@example.test"),opened.body());
                assertFalse(opened.body().contains("unrelated-upstream"),opened.body());
                String acknowledgement = "clientScope=client-one&revision=1&csrf=" + csrfFrom(opened.body());
                assertEquals(403,form(browser,detail+"/acknowledge","clientScope=client-one&revision=1&csrf=invalid").statusCode());
                var limited = new java.util.HashSet<>(grants);
                limited.removeIf(grant -> grant.operation().equals("investigations.read")
                        || grant.operation().equals("incidents.acknowledge"));
                authorization.replaceGrants("ops-fixture",limited);
                var restricted = call(browser,detail+"?clientScope=client-one","GET",null,null);
                assertEquals(200,restricted.statusCode(),restricted.body());
                assertFalse(restricted.body().contains("fixture-upstream"),restricted.body());
                assertEquals(403,form(browser,detail+"/acknowledge",acknowledgement).statusCode());
                authorization.replaceGrants("ops-fixture",grants);
                assertEquals(303,form(browser,detail+"/acknowledge",acknowledgement).statusCode());
                assertEquals(409,form(browser,detail+"/acknowledge",acknowledgement).statusCode());
                var acknowledged = call(browser,detail+"?clientScope=client-one","GET",null,null);
                assertEquals(200,acknowledged.statusCode(),acknowledged.body());
                assertTrue(acknowledged.body().contains("Acknowledged by ops-fixture"),acknowledged.body());
                assertEquals(1,jdbc.queryForObject("""
                        SELECT COUNT(*) FROM configuration_audit
                        WHERE resource_type='INCIDENT' AND resource_key=? AND action='ACKNOWLEDGE' AND actor_id='ops-fixture'
                        """,Integer.class,Long.toString(incident)));
            }
            assertEquals(400,call(client,path+"/resolve"+scope,"POST",token,
                    "{\"expectedRevision\":2,\"verifiedEventId\":" + unrelated + ",\"resolution\":\"DEPENDENCY_RECOVERED\"}").statusCode());
            var verified = call(client,path+"/resolve"+scope,"POST",token,
                    "{\"expectedRevision\":2,\"verifiedEventId\":" + evidence + ",\"resolution\":\"DEPENDENCY_RECOVERED\"}");
            assertEquals(200,verified.statusCode(),verified.body());
            assertEquals("ops-fixture",json.readTree(verified.body()).required("incident").required("verifiedBy").textValue());
            assertEquals(1,json.readTree(call(client,base+"/knowledge/verified-resolutions"+scope,"GET",token,null).body()).size());
            assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM outbox WHERE idempotency_key=? AND state='SENT'",
                    Integer.class,"mock-incident-escalation:" + incident));
            var schedule = call(client,base+"/reports"+scope,"POST",token,"""
                    {"zone":"UTC","worker":"ops-fixture","replyBinding":"reports-reply","threadScope":"TMOCK:CMOCK","enabled":true}
                    """);
            assertEquals(201,schedule.statusCode(),schedule.body());
            long scheduleId = json.readTree(schedule.body()).required("id").longValue();
            context.getBean(com.qcs.oncall.app.operations.JdbcDailyReports.class).runDue();
            String reportPath = base + "/reports/" + scheduleId;
            var run = call(client,reportPath+"/run?day="+day,"POST",token,null);
            assertEquals(200,run.statusCode(),run.body());
            var result = json.readTree(run.body());
            assertTrue(result.required("replay").booleanValue());
            assertEquals("PARTIAL",result.required("report").required("status").textValue());
            assertEquals(2,result.required("report").required("totals").required("received").intValue());
            assertEquals(1,result.required("report").required("totals").required("awaiting").intValue());
            assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM outbox WHERE idempotency_key=? AND state='SENT'",
                    Integer.class,"mock-report:" + result.required("id").longValue()));
            assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM operations_reports WHERE schedule_id=?",Integer.class,scheduleId));
            policy.setEmergencyDisabled(true,0,"fixture");
            assertEquals(403,call(client,reportPath+"/run?day="+day,"POST",token,null).statusCode());
            jdbc.update("DELETE FROM global_settings WHERE setting_key='emergency-disable'");
        }
    }

    private static HttpResponse<String> slackNow(HttpClient client, String url, String secret, String body) throws Exception {
        return slack(client,url,secret,java.time.Instant.now().getEpochSecond(),body);
    }

    private static HttpResponse<String> slack(HttpClient client, String url, String secret, long timestamp, String body)
            throws Exception {
        var mac = javax.crypto.Mac.getInstance("HmacSHA256");
        mac.init(new javax.crypto.spec.SecretKeySpec(secret.getBytes(java.nio.charset.StandardCharsets.UTF_8), "HmacSHA256"));
        String signature = java.util.HexFormat.of().formatHex(mac.doFinal(
                ("v0:" + timestamp + ":" + body).getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        return client.send(HttpRequest.newBuilder(URI.create(url)).header("Content-Type", "application/json")
                .header("X-Slack-Request-Timestamp", Long.toString(timestamp)).header("X-Slack-Signature", "v0=" + signature)
                .POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
    }

    private static String csrfFrom(String html) {
        var input = java.util.regex.Pattern.compile("name=\"csrf\" value=\"([a-f0-9-]+)\"").matcher(html);
        assertTrue(input.find(), "CSRF token expected in rendered form");
        return input.group(1);
    }

    private static HttpResponse<String> form(HttpClient client, String url, String body) throws Exception {
        var request = HttpRequest.newBuilder(URI.create(url)).header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(body)).build();
        return client.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private static HttpResponse<String> call(HttpClient client, String url, String method, String token, String body)
            throws Exception {
        var request = HttpRequest.newBuilder(URI.create(url));
        if (token != null) request.header("Authorization", "Bearer " + token);
        if (body != null) request.header("Content-Type", "application/json");
        return client.send(request.method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
    }

    @Test void actualEntrypointRejectsProductionProfile() {
        assertThrows(IllegalStateException.class, () -> OnCallApplication.main(new String[]{"--spring.profiles.active=production", "--server.port=0"}));
    }
}
