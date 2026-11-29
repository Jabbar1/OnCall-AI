package com.qcs.oncall.app;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.WebApplicationType;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DatabaseStartupGuardTest {
    @ParameterizedTest
    @ValueSource(strings = {"QCS_DB_URL", "spring.datasource.hikari.jdbc-url", "spring.liquibase.url"})
    void applicationRejectsRemoteDatabaseBeforeContextRefresh(String property) {
        var app = OnCallApplication.createApplication();
        app.setWebApplicationType(WebApplicationType.NONE);
        var args = new ArrayList<>(List.of(
                "--spring.profiles.active=local",
                "--spring.config.location=classpath:/application.yml,classpath:/application-local.yml",
                "--QCS_DB_PASSWORD=synthetic-test",
                "--" + property + "=jdbc:mysql://database.example.invalid/qcs_test"));
        if (!property.equals("QCS_DB_URL")) {
            args.add("--QCS_DB_URL=jdbc:mysql://127.0.0.1/qcs_test");
        }

        var failure = assertThrows(IllegalStateException.class, () -> app.run(args.toArray(String[]::new)));
        assertTrue(failure.getMessage().startsWith("Only a loopback MySQL URL"));
    }
}
