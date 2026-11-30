package com.qcs.oncall.app.security;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.env.MockEnvironment;
import static org.junit.jupiter.api.Assertions.*;

class MockRuntimeGuardTest {
    private MockEnvironment local() {
        var env = new MockEnvironment().withProperty("oncall.mode", "MOCK")
                .withProperty("server.address", "127.0.0.1")
                .withProperty("management.endpoints.web.exposure.include", "health,info")
                .withProperty("management.endpoint.health.show-details", "never");
        env.setDefaultProfiles("local");
        return env;
    }
    @Test void acceptsLocalDefault() { assertDoesNotThrow(() -> MockRuntimeGuard.verify(local())); }
    @ParameterizedTest @ValueSource(strings = {"prod", "production", "shadow", "unknown"})
    void rejectsUnsupportedProfiles(String profile) {
        var env = local(); env.setActiveProfiles("local", profile);
        assertThrows(IllegalStateException.class, () -> MockRuntimeGuard.verify(env));
    }
    @ParameterizedTest @ValueSource(strings = {"ACTIVE", "SHADOW", "MANUAL", ""})
    void rejectsNonMockModes(String mode) {
        assertThrows(IllegalStateException.class, () -> MockRuntimeGuard.verify(local().withProperty("oncall.mode", mode)));
    }
    @Test void rejectsPublicBinding() {
        assertThrows(IllegalStateException.class, () -> MockRuntimeGuard.verify(local().withProperty("server.address", "0.0.0.0")));
    }
    @Test void rejectsMissingMode() {
        var env = local(); env.getPropertySources().remove("mockProperties");
        assertThrows(IllegalStateException.class, () -> MockRuntimeGuard.verify(env));
    }
    @Test void rejectsManagementPort() {
        assertThrows(IllegalStateException.class, () -> MockRuntimeGuard.verify(local().withProperty("management.server.port", "9090")));
    }
    @Test void rejectsManagementExpansion() {
        assertThrows(IllegalStateException.class, () -> MockRuntimeGuard.verify(local().withProperty("management.endpoints.web.exposure.include", "*")));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "jdbc:mysql://127.0.0.1:3306/qcs_oncall?connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true&preserveInstants=true&sslMode=DISABLED&allowPublicKeyRetrieval=true",
            "jdbc:mysql://localhost:3307/qcs_test?useSSL=false",
            "jdbc:mysql://[::1]:3306/qcs_test"
    })
    void acceptsLocalMysqlTargets(String url) {
        var env = local().withProperty("spring.datasource.url", url)
                .withProperty("spring.datasource.hikari.jdbc-url", url)
                .withProperty("spring.liquibase.url", url);
        assertDoesNotThrow(() -> MockRuntimeGuard.verify(env));
    }

    @ParameterizedTest
    @ValueSource(strings = {"spring.datasource.url", "spring.datasource.hikari.jdbc-url", "spring.liquibase.url"})
    void rejectsRemoteTargetsWithoutEchoingUrl(String property) {
        var env = local().withProperty("spring.datasource.url", "jdbc:mysql://127.0.0.1/qcs_test")
                .withProperty(property, "jdbc:mysql://database.example.invalid/qcs_test");
        var failure = assertThrows(IllegalStateException.class, () -> MockRuntimeGuard.verify(env));
        assertTrue(failure.getMessage().contains(property));
        assertFalse(failure.getMessage().contains("database.example.invalid"));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "jdbc:mysql://localhost,other.example.invalid/qcs_test",
            "jdbc:mysql:loadbalance://localhost/qcs_test",
            "jdbc:mysql://localhost/qcs_test?socketFactory=example.Factory",
            "jdbc:mysql://localhost/qcs_test?useSSL=false&host=other.example.invalid"
    })
    void rejectsUnsupportedMysqlRouting(String url) {
        var env = local().withProperty("spring.datasource.url", url);
        assertThrows(IllegalStateException.class, () -> MockRuntimeGuard.verify(env));
    }

    @Test void rejectsHikariDatasourceProperties() {
        var env = local().withProperty("spring.datasource.hikari.data-source-properties.serverName", "database.example.invalid");
        assertThrows(IllegalStateException.class, () -> MockRuntimeGuard.verify(env));
    }

    @ParameterizedTest
    @ValueSource(strings = {"spring.datasource.jndi-name", "spring.datasource.hikari.data-source-jndi",
            "spring.datasource.hikari.data-source-class-name", "spring.datasource.type"})
    void rejectsAlternateDatasourceConfiguration(String property) {
        assertThrows(IllegalStateException.class, () -> MockRuntimeGuard.verify(local().withProperty(property, "alternate")));
    }

    @ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({
            "spring.liquibase.drop-first,true",
            "spring.liquibase.change-log,classpath:alternate.sql",
            "spring.sql.init.mode,always",
            "spring.datasource.hikari.connection-init-sql,SELECT 1",
            "spring.datasource.hikari.connection-test-query,SELECT 1"
    })
    void rejectsOverridesOfManagedDatabaseInitialization(String property, String value) {
        var failure = assertThrows(IllegalStateException.class,
                () -> MockRuntimeGuard.verify(local().withProperty(property,value)));
        assertTrue(failure.getMessage().contains(property));
    }
}
