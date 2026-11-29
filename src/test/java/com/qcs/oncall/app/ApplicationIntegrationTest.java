package com.qcs.oncall.app;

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
    @Test void actualEntrypointRejectsProductionProfile() {
        assertThrows(IllegalStateException.class, () -> OnCallApplication.main(new String[]{"--spring.profiles.active=production", "--server.port=0"}));
    }
}
