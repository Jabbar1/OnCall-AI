package com.qcs.oncall.app.security;

import java.util.Arrays;
import java.util.Set;
import java.util.regex.Pattern;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.core.env.Environment;

/** Fail closed before the web server starts; live modes are not implemented. */
public final class MockRuntimeGuard {
    private static final Pattern LOCAL_MYSQL = Pattern.compile(
            "jdbc:mysql://(?:127\\.0\\.0\\.1|localhost|\\[::1\\])(?::[0-9]{1,5})?/[A-Za-z0-9_-]+(?:\\?([^#]+))?");
    private static final Set<String> MYSQL_OPTIONS = Set.of("connectionTimeZone", "forceConnectionTimeZoneToSession",
            "preserveInstants", "sslMode", "useSSL", "allowPublicKeyRetrieval");
    private static final String CHANGE_LOG = "classpath:db/changelog/db.changelog-master.xml";
    private static final String UTC_SESSION = "SET time_zone = '+00:00'";

    private MockRuntimeGuard() {}

    public static void verify(Environment environment) {
        String[] active = environment.getActiveProfiles();
        String[] profiles = active.length == 0 ? environment.getDefaultProfiles() : active;
        if (profiles.length == 0 || Arrays.stream(profiles).anyMatch(p -> !Set.of("local", "test").contains(p))) {
            throw new IllegalStateException("Only local and test profiles are supported by this foundation");
        }
        if (!"MOCK".equals(environment.getProperty("oncall.mode"))) {
            throw new IllegalStateException("Only MOCK mode is supported by this foundation");
        }
        if (!"127.0.0.1".equals(environment.getProperty("server.address"))) {
            throw new IllegalStateException("The mock service must bind to 127.0.0.1");
        }
        if (!"health,info".equals(environment.getProperty("management.endpoints.web.exposure.include"))
                || !"never".equals(environment.getProperty("management.endpoint.health.show-details"))
                || environment.getProperty("management.server.port") != null
                || environment.getProperty("management.server.address") != null) {
            throw new IllegalStateException("Custom management exposure is unsupported in the mock foundation");
        }
        verifyDatabase(Binder.get(environment));
    }

    private static void verifyDatabase(Binder binder) {
        verifyLocalMysql(binder, "spring.datasource.url");
        verifyLocalMysql(binder, "spring.datasource.hikari.jdbc-url");
        verifyLocalMysql(binder, "spring.liquibase.url");
        requireSetting(binder, "spring.liquibase.change-log", CHANGE_LOG);
        requireSetting(binder, "spring.sql.init.mode", "never");
        requireSetting(binder, "spring.datasource.hikari.connection-init-sql", UTC_SESSION);
        if (binder.bind("spring.liquibase.drop-first", Boolean.class).orElse(false)) {
            throw new IllegalStateException("Dropping tables on startup is unsupported in MOCK mode: spring.liquibase.drop-first");
        }
        for (String property : Set.of("spring.datasource.jndi-name", "spring.datasource.hikari.data-source-jndi",
                "spring.datasource.hikari.data-source-class-name", "spring.datasource.type",
                "spring.datasource.hikari.connection-test-query")) {
            if (binder.bind(property, String.class).isBound()) {
                throw new IllegalStateException("Custom datasource configuration is unsupported in MOCK mode: " + property);
            }
        }
        if (binder.bind("spring.datasource.hikari.data-source-properties", Bindable.mapOf(String.class, String.class))
                .isBound()) {
            throw new IllegalStateException("Custom Hikari datasource properties are unsupported in MOCK mode");
        }
        for (String property : Set.of("spring.datasource.driver-class-name", "spring.datasource.hikari.driver-class-name",
                "spring.liquibase.driver-class-name")) {
            if (!"com.mysql.cj.jdbc.Driver".equals(binder.bind(property, String.class).orElse("com.mysql.cj.jdbc.Driver"))) {
                throw new IllegalStateException("Only the MySQL driver is supported in MOCK mode: " + property);
            }
        }
    }

    private static void requireSetting(Binder binder, String property, String required) {
        if (!required.equals(binder.bind(property, String.class).orElse(required))) {
            throw new IllegalStateException("Custom database initialization is unsupported in MOCK mode: " + property);
        }
    }

    private static void verifyLocalMysql(Binder binder, String property) {
        var configured = binder.bind(property, String.class);
        if (!configured.isBound()) {
            return;
        }
        var url = LOCAL_MYSQL.matcher(configured.get());
        if (url.matches() && validOptions(url.group(1))) {
            return;
        }
        throw new IllegalStateException("Only a loopback MySQL URL with supported options is allowed in MOCK mode: " + property);
    }

    private static boolean validOptions(String query) {
        return query == null || Arrays.stream(query.split("&", -1)).allMatch(option -> {
            String[] fields = option.split("=", -1);
            return fields.length == 2 && MYSQL_OPTIONS.contains(fields[0]) && fields[1].matches("[A-Za-z0-9_+:/.-]+");
        });
    }
}
