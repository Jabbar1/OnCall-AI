package com.qcs.oncall.app;

import com.qcs.oncall.api.contract.repository.EnvironmentRepository;
import com.qcs.oncall.app.persistence.JdbcEnvironmentRepository;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.springframework.boot.WebApplicationType;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import static org.junit.jupiter.api.Assertions.*;

@Tag("integration")
@Testcontainers
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class DatabaseIntegrationTest {
    @Container static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:8.4.7")
            .withDatabaseName("qcs_test").withUsername("qcs_test").withPassword(UUID.randomUUID().toString());
    private ConfigurableApplicationContext context;
    private JdbcTemplate jdbc;
    private EnvironmentRepository repository;

    private ConfigurableApplicationContext start() {
        var app = OnCallApplication.createApplication();
        app.setWebApplicationType(WebApplicationType.NONE);
        return app.run("--QCS_DB_URL=" + MYSQL.getJdbcUrl(),
                "--QCS_DB_USERNAME=" + MYSQL.getUsername(), "--QCS_DB_PASSWORD=" + MYSQL.getPassword());
    }
    @BeforeAll void initialize() {
        context = start();
        jdbc = context.getBean(JdbcTemplate.class);
        repository = context.getBean(EnvironmentRepository.class);
    }
    @AfterAll void close() { if (context != null) context.close(); }
    private String key() { return "test-" + UUID.randomUUID(); }

    @Test void cleanMigrationCreatesTwentySevenInnoDbTablesAndRestartDoesNotReapply() {
        assertEquals(28, jdbc.queryForObject("SELECT COUNT(*) FROM DATABASECHANGELOG", Integer.class));
        assertEquals(27, jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = DATABASE() AND table_name NOT IN ('DATABASECHANGELOG','DATABASECHANGELOGLOCK') AND engine = 'InnoDB'", Integer.class));
        String key = key();
        repository.create(key, true, "test-actor");
        repository.setEnabled(key, false, 0, "test-actor");
        context.close();
        initialize();
        var stored = repository.find(key).orElseThrow();
        assertFalse(stored.enabled());
        assertEquals(1, stored.revision());
        assertEquals(28, jdbc.queryForObject("SELECT COUNT(*) FROM DATABASECHANGELOG", Integer.class));
    }

    private void assertCheckViolation(org.junit.jupiter.api.function.Executable action) {
        var exception = assertThrows(org.springframework.dao.DataAccessException.class, action);
        var sql = assertInstanceOf(java.sql.SQLException.class, exception.getMostSpecificCause());
        assertEquals(3819, sql.getErrorCode());
    }

    @Test void uniqueForeignKeyJsonAndScopeConstraintsAreEnforced() {
        String key = key();
        var env = repository.create(key, true, "test-actor");
        assertThrows(DataIntegrityViolationException.class, () -> repository.create(key, true, "test-actor"));
        jdbc.update("INSERT INTO applications(service_key,environment_id,owner_team) VALUES ('service',?,'synthetic-team')", env.id());
        assertThrows(DataIntegrityViolationException.class, () -> jdbc.update("INSERT INTO applications(service_key,environment_id,owner_team) VALUES ('service',?,'synthetic-team')",env.id()));
        assertThrows(DataIntegrityViolationException.class, () -> jdbc.update("INSERT INTO applications(service_key,environment_id,owner_team) VALUES ('service',-1,'synthetic-team')"));
        assertThrows(DataIntegrityViolationException.class, () -> jdbc.update("DELETE FROM environments WHERE id=?",env.id()));
        assertThrows(DataIntegrityViolationException.class, () -> jdbc.update("INSERT INTO application_profiles(profile_key,defaults_json) VALUES ('invalid-json','not-json')"));
        jdbc.update("INSERT INTO feature_definitions VALUES ('mock.query',false,1,'Synthetic')");
        assertCheckViolation(() -> jdbc.update("INSERT INTO feature_overrides(scope_type,scope_key,feature_key,config_json) VALUES ('GLOBAL','wrong','mock.query','{}')"));
        assertCheckViolation(() -> jdbc.update("UPDATE environments SET revision=-1 WHERE id=?", env.id()));
    }

    @Test void concurrentEditorsCannotBothCommitTheSameRevision() throws Exception {
        String key = key(); repository.create(key,true,"test-actor");
        var ready = new CountDownLatch(2); var go = new CountDownLatch(1);
        Callable<Boolean> edit = () -> {
            ready.countDown(); assertTrue(go.await(10,TimeUnit.SECONDS));
            try { repository.setEnabled(key,false,0,"test-actor"); return true; }
            catch (EnvironmentRepository.RevisionConflict expected) { return false; }
        };
        try (var executor = Executors.newFixedThreadPool(2)) {
            var a = executor.submit(edit); var b = executor.submit(edit);
            assertTrue(ready.await(10,TimeUnit.SECONDS)); go.countDown();
            assertNotEquals(a.get(15,TimeUnit.SECONDS),b.get(15,TimeUnit.SECONDS));
        }
        assertEquals(1,repository.find(key).orElseThrow().revision());
        assertEquals(2,jdbc.queryForObject("SELECT COUNT(*) FROM configuration_audit WHERE resource_key=?",Integer.class,key));
        assertThrows(EnvironmentRepository.RevisionConflict.class, () -> repository.setEnabled(key,true,0,"test-actor"));
    }

    @Test void auditFailureRollsBackMutation() {
        String key = key(); repository.create(key,true,"test-actor");
        jdbc.execute("ALTER TABLE configuration_audit ADD CONSTRAINT reject_test_audit CHECK (resource_key <> '" + key + "' OR action <> 'UPDATE')");
        try {
            assertThrows(RuntimeException.class, () -> repository.setEnabled(key,false,0,"test-actor"));
            var state = repository.find(key).orElseThrow();
            assertTrue(state.enabled()); assertEquals(0,state.revision());
            assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM configuration_audit WHERE resource_key=?",Integer.class,key));
        } finally { jdbc.execute("ALTER TABLE configuration_audit DROP CHECK reject_test_audit"); }
    }

    @Test void auditTimestampsAreUtcWithMicrosecondsUnderNonUtcJvm() {
        assertEquals("Pacific/Honolulu",TimeZone.getDefault().getID());
        Instant timestamp = Instant.parse("2026-11-25T12:34:56.123456Z");
        var timed = new JdbcEnvironmentRepository(jdbc,
                new TransactionTemplate(context.getBean(PlatformTransactionManager.class)),Clock.fixed(timestamp,ZoneOffset.UTC));
        String key = key(); timed.create(key,true,"test-actor");
        assertEquals(LocalDateTime.ofInstant(timestamp,ZoneOffset.UTC),jdbc.queryForObject(
                "SELECT occurred_at FROM configuration_audit WHERE resource_key=?",LocalDateTime.class,key));
        assertEquals("+00:00",jdbc.queryForObject("SELECT @@session.time_zone",String.class));
    }

    @Test void eventInboxDeduplicatesAndRollsBackWhenProcessingEnqueueFails() {
        var inbox = context.getBean(com.qcs.oncall.api.contract.event.EventInbox.class);
        String environment = key(), service = key(), source = key();
        repository.create(environment, true, "test-actor");
        context.getBean(com.qcs.oncall.core.registry.ApplicationRegistry.class)
                .register(service, environment, null, "test-team", true, "test-actor");
        var now = Instant.parse("2026-11-29T12:00:00Z");
        var event = new com.qcs.oncall.api.contract.event.OperationalEvent(
                1, key(), source, key(), "TEST", service, environment, now, now, null, "client-one", Map.of("count", 1));
        jdbc.execute("ALTER TABLE outbox ADD CONSTRAINT reject_processing CHECK (type <> 'PROCESS_EVENT')");
        try {
            assertCheckViolation(() -> inbox.accept(event));
            assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM operational_events WHERE source_instance=?", Integer.class, source));
        } finally {
            jdbc.execute("ALTER TABLE outbox DROP CHECK reject_processing");
        }

        assertEquals(com.qcs.oncall.api.contract.event.EventInbox.Acceptance.ACCEPTED, inbox.accept(event));
        assertEquals(com.qcs.oncall.api.contract.event.EventInbox.Acceptance.DUPLICATE, inbox.accept(event));
        long storedId = jdbc.queryForObject("SELECT id FROM operational_events WHERE source_instance=?", Long.class, source);
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM outbox WHERE idempotency_key=? AND state='PENDING'",
                Integer.class, "process-event:" + storedId));
    }

    @Test void eventAndOutboxIdempotencyAndAtomicRollback() {
        String id = UUID.randomUUID().toString();
        String eventSql = "INSERT INTO operational_events(source_instance,external_id,event_type,occurred_at,received_at,sanitized_payload_json) VALUES ('synthetic',?,'TEST',UTC_TIMESTAMP(6),UTC_TIMESTAMP(6),'{}')";
        String outboxSql = "INSERT INTO outbox(idempotency_key,type,sanitized_payload_json,next_attempt_at,created_at) VALUES (?,'TEST','{}',UTC_TIMESTAMP(6),UTC_TIMESTAMP(6))";
        jdbc.update(eventSql,id); jdbc.update(outboxSql,id);
        assertThrows(DataIntegrityViolationException.class, () -> jdbc.update(eventSql,id));
        assertThrows(DataIntegrityViolationException.class, () -> jdbc.update(outboxSql,id));
        var tx = new TransactionTemplate(context.getBean(PlatformTransactionManager.class));
        String newId = UUID.randomUUID().toString();
        assertThrows(DataIntegrityViolationException.class, () -> tx.execute(status -> {
            jdbc.update(eventSql,newId); jdbc.update(outboxSql,id); return null;
        }));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM operational_events WHERE external_id=?",Integer.class,newId));
    }

    @Test void changedMigrationChecksumFailsStartup() {
        String checksum = jdbc.queryForObject("SELECT MD5SUM FROM DATABASECHANGELOG WHERE ID='m1-01-environments'",String.class);
        jdbc.update("UPDATE DATABASECHANGELOG SET MD5SUM='9:00000000000000000000000000000000' WHERE ID='m1-01-environments'");
        try { assertThrows(RuntimeException.class, () -> { try (var ignored = start()) { } }); }
        finally { jdbc.update("UPDATE DATABASECHANGELOG SET MD5SUM=? WHERE ID='m1-01-environments'",checksum); }
    }
    private com.qcs.oncall.core.registry.ApplicationRegistry registry() {
        return context.getBean(com.qcs.oncall.core.registry.ApplicationRegistry.class);
    }

    @Test void applicationRegistrationIsScopedAndSurvivesRestart() {
        String envA=key(), envB=key(), service=key(), profile=key();
        repository.create(envA,true,"test-actor"); repository.create(envB,true,"test-actor");
        registry().createProfile(profile,"test-actor");
        var a=registry().register(service,envA,profile,"team",true,"test-actor");
        var b=registry().register(service,envB,null,"other-team",false,"test-actor");
        assertNotEquals(a.id(),b.id()); assertEquals("MOCK",a.mode());
        assertThrows(com.qcs.oncall.api.contract.repository.ApplicationRepository.AlreadyRegistered.class,
                ()->registry().register(service,envA,null,"team",true,"test-actor"));
        assertThrows(com.qcs.oncall.api.contract.repository.ApplicationRepository.AlreadyRegistered.class,
                ()->registry().createProfile(profile,"test-actor"));
        registry().update(service,envA,null,"new-team",false,0,"test-actor");
        context.close(); initialize();
        var stored=registry().find(service,envA).orElseThrow();
        assertFalse(stored.enabled()); assertEquals(1,stored.revision());
        assertNull(stored.profileKey()); assertEquals("new-team",stored.ownerTeam());
        assertEquals(0,registry().find(service,envB).orElseThrow().revision());
        assertTrue(registry().find(service,key()).isEmpty());
        assertEquals(2,jdbc.queryForObject("SELECT COUNT(*) FROM configuration_audit WHERE resource_type='APPLICATION' AND resource_key=?",Integer.class,Long.toString(a.id())));
    }

    @Test void missingReferencesCannotCreateApplicationOrAudit() {
        String service=key(),env=key(); repository.create(env,true,"test-actor");
        int count=jdbc.queryForObject("SELECT COUNT(*) FROM configuration_audit",Integer.class);
        assertThrows(com.qcs.oncall.api.contract.repository.ApplicationRepository.MissingReference.class,
                ()->registry().register(service,key(),null,"team",true,"test-actor"));
        assertThrows(com.qcs.oncall.api.contract.repository.ApplicationRepository.MissingReference.class,
                ()->registry().register(service,env,key(),"team",true,"test-actor"));
        assertTrue(registry().find(service,env).isEmpty());
        assertEquals(count,jdbc.queryForObject("SELECT COUNT(*) FROM configuration_audit",Integer.class));
    }

    @Test void applicationAuditFailureRollsBackUpdate() {
        String env=key(),service=key(); repository.create(env,true,"test-actor");
        var app=registry().register(service,env,null,"team",true,"test-actor");
        jdbc.execute("ALTER TABLE configuration_audit ADD CONSTRAINT reject_app_audit CHECK (resource_type <> 'APPLICATION' OR resource_key <> '"+app.id()+"' OR action <> 'UPDATE')");
        try {
            assertCheckViolation(()->registry().update(service,env,null,"changed-team",false,0,"test-actor"));
            assertEquals(app,registry().find(service,env).orElseThrow());
        } finally { jdbc.execute("ALTER TABLE configuration_audit DROP CHECK reject_app_audit"); }
    }

    @Test void concurrentApplicationEditsCommitExactlyOnce() throws Exception {
        String env=key(),service=key(); repository.create(env,true,"test-actor");
        var app=registry().register(service,env,null,"team",true,"test-actor");
        var ready=new CountDownLatch(2); var go=new CountDownLatch(1);
        var serviceRegistry=registry();
        Callable<Boolean> edit=()-> {
            ready.countDown(); assertTrue(go.await(10,TimeUnit.SECONDS));
            try { serviceRegistry.update(service,env,null,"team",false,0,"test-actor"); return true; }
            catch(com.qcs.oncall.api.contract.repository.ApplicationRepository.RevisionConflict conflict) { return false; }
        };
        try(var executor=Executors.newFixedThreadPool(2)) {
            var a=executor.submit(edit); var b=executor.submit(edit);
            assertTrue(ready.await(10,TimeUnit.SECONDS)); go.countDown();
            assertNotEquals(a.get(15,TimeUnit.SECONDS),b.get(15,TimeUnit.SECONDS));
        }
        assertEquals(1,registry().find(service,env).orElseThrow().revision());
        assertEquals(2,jdbc.queryForObject("SELECT COUNT(*) FROM configuration_audit WHERE resource_type='APPLICATION' AND resource_key=?",Integer.class,Long.toString(app.id())));
    }

    @Test void profileDefaultsRequireRegisteredFeaturesAndPersistOnRestart() {
        String profile=key(), feature=key()+".poll";
        jdbc.update("INSERT INTO feature_definitions VALUES (?,false,1,'Synthetic test feature')",feature);
        var created=registry().createProfile(profile,Map.of(feature,true),"test-actor");
        assertTrue(created.defaults().get(feature));
        registry().updateProfile(profile,Map.of(feature,false),0,"test-actor");
        assertThrows(com.qcs.oncall.api.contract.repository.ApplicationRepository.RevisionConflict.class,
                ()->registry().updateProfile(profile,Map.of(),0,"test-actor"));
        assertThrows(IllegalArgumentException.class,
                ()->registry().updateProfile(profile,Map.of("unregistered.feature",true),1,"test-actor"));
        String rejected=key();
        assertThrows(IllegalArgumentException.class,
                ()->registry().createProfile(rejected,Map.of("unregistered.feature",true),"test-actor"));
        assertTrue(registry().profile(rejected).isEmpty());
        context.close(); initialize();
        var stored=registry().profile(profile).orElseThrow();
        assertFalse(stored.defaults().get(feature)); assertEquals(1,stored.revision());
        assertEquals(2,jdbc.queryForObject("SELECT COUNT(*) FROM configuration_audit WHERE resource_type='PROFILE' AND resource_key=?",Integer.class,Long.toString(created.id())));
    }

    @Test void cursorListsAreBoundedOrderedAndEnvironmentScoped() {
        long envCursor=jdbc.queryForObject("SELECT COALESCE(MAX(id),0) FROM environments",Long.class);
        long profileCursor=jdbc.queryForObject("SELECT COALESCE(MAX(id),0) FROM application_profiles",Long.class);
        String envA=key(),envB=key();
        var a=repository.create(envA,true,"test-actor"); var b=repository.create(envB,true,"test-actor");
        assertEquals(List.of(a),repository.list(envCursor,1));
        assertEquals(List.of(b),repository.list(a.id(),1));
        var p1=registry().createProfile(key(),"test-actor"); var p2=registry().createProfile(key(),"test-actor");
        assertEquals(List.of(p1),registry().profiles(profileCursor,1));
        assertEquals(List.of(p2),registry().profiles(p1.id(),1));
        var app1=registry().register(key(),envA,null,"team",true,"test-actor");
        registry().register(key(),envB,null,"team",true,"test-actor");
        var app2=registry().register(key(),envA,null,"team",true,"test-actor");
        assertEquals(List.of(app1),registry().applications(envA,0,1));
        assertEquals(List.of(app2),registry().applications(envA,app1.id(),1));
        assertTrue(registry().applications(envA,app2.id(),1).isEmpty());
        assertThrows(IllegalArgumentException.class,()->repository.list(0,201));
    }

    @Test void profileAuditFailureRollsBackDefaultsAndRevision() {
        String profile=key(),feature=key()+".query";
        jdbc.update("INSERT INTO feature_definitions VALUES (?,false,1,'Synthetic test feature')",feature);
        var before=registry().createProfile(profile,"test-actor");
        jdbc.execute("ALTER TABLE configuration_audit ADD CONSTRAINT reject_profile_audit CHECK (resource_type <> 'PROFILE' OR resource_key <> '"+before.id()+"' OR action <> 'UPDATE')");
        try {
            assertCheckViolation(()->registry().updateProfile(profile,Map.of(feature,true),0,"test-actor"));
            assertEquals(before,registry().profile(profile).orElseThrow());
        } finally { jdbc.execute("ALTER TABLE configuration_audit DROP CHECK reject_profile_audit"); }
    }

    @Test void concurrentProfileEditorsCannotOverwriteCommittedDefaults() throws Exception {
        String profile=key(),feature=key()+".poll";
        jdbc.update("INSERT INTO feature_definitions VALUES (?,false,1,'Synthetic test feature')",feature);
        var before=registry().createProfile(profile,"test-actor");
        var service=registry(); var ready=new CountDownLatch(2); var go=new CountDownLatch(1);
        Callable<Boolean> edit=()-> {
            ready.countDown(); assertTrue(go.await(10,TimeUnit.SECONDS));
            try { service.updateProfile(profile,Map.of(feature,true),0,"test-actor"); return true; }
            catch(com.qcs.oncall.api.contract.repository.ApplicationRepository.RevisionConflict conflict) { return false; }
        };
        try(var executor=Executors.newFixedThreadPool(2)) {
            var a=executor.submit(edit); var b=executor.submit(edit);
            assertTrue(ready.await(10,TimeUnit.SECONDS)); go.countDown();
            assertNotEquals(a.get(15,TimeUnit.SECONDS),b.get(15,TimeUnit.SECONDS));
        }
        assertEquals(1,registry().profile(profile).orElseThrow().revision());
        assertEquals(2,jdbc.queryForObject("SELECT COUNT(*) FROM configuration_audit WHERE resource_type='PROFILE' AND resource_key=?",Integer.class,Long.toString(before.id())));
    }

    private com.qcs.oncall.core.registry.ConnectorRegistry connectors() {
        return context.getBean(com.qcs.oncall.core.registry.ConnectorRegistry.class);
    }
    @Test void twoApplicationsShareMockInstanceWithIndependentBindings() {
        String env=key(),a=key(),b=key(),instance=key();
        repository.create(env,true,"test-actor");
        registry().register(a,env,null,"team",true,"test-actor"); registry().register(b,env,null,"team",true,"test-actor");
        var shared=connectors().createInstance("mock-grafana",instance,"mock://grafana",true,"test-actor");
        var mapping=Map.of("dashboardUid","synthetic-dashboard");
        var operations=Set.of("grafana.poll","grafana.query");
        var bindingA=connectors().bind(a,env,instance,"metrics",true,mapping,operations,"test-actor");
        var bindingB=connectors().bind(b,env,instance,"metrics",true,mapping,operations,"test-actor");
        assertEquals(shared.id(),bindingA.instanceId()); assertEquals(shared.id(),bindingB.instanceId());
        connectors().updateBinding(a,env,"metrics",false,mapping,operations,0,"test-actor");
        assertTrue(connectors().binding(b,env,"metrics").orElseThrow().enabled());
        assertThrows(com.qcs.oncall.api.contract.repository.ConnectorRepository.Conflict.class,
                ()->connectors().updateBinding(a,env,"metrics",true,mapping,operations,0,"test-actor"));
        assertThrows(com.qcs.oncall.api.contract.repository.ConnectorRepository.Duplicate.class,
                ()->connectors().bind(a,env,instance,"metrics",true,mapping,operations,"test-actor"));
        registry().createProfile(key(),Map.of("grafana.poll",false),"test-actor");
        context.close(); initialize();
        assertFalse(connectors().binding(a,env,"metrics").orElseThrow().enabled());
        assertEquals(bindingB,connectors().binding(b,env,"metrics").orElseThrow());
        assertEquals(shared,connectors().instance(instance).orElseThrow());
    }
    @Test void connectorValidationAndScopePreventUnexpectedWrites() {
        String env=key(),a=key(),b=key(),instance=key();
        repository.create(env,true,"test-actor");
        registry().register(a,env,null,"team",true,"test-actor"); registry().register(b,env,null,"team",true,"test-actor");
        assertThrows(IllegalArgumentException.class,()->connectors().createInstance("mock-grafana",instance,"https://example.com",true,"test-actor"));
        connectors().createInstance("mock-grafana",instance,"mock://grafana",true,"test-actor");
        assertThrows(com.qcs.oncall.api.contract.repository.ConnectorRepository.Duplicate.class,
                ()->connectors().createInstance("mock-grafana",instance,"mock://grafana",true,"test-actor"));
        assertThrows(IllegalArgumentException.class,()->connectors().bind(a,env,instance,"bad",true,Map.of("dashboardUid","../bad"),Set.of("grafana.query"),"test-actor"));
        assertThrows(IllegalArgumentException.class,()->connectors().bind(a,env,instance,"bad",true,Map.of("dashboardUid","valid"),Set.of("shell.run"),"test-actor"));
        connectors().bind(a,env,instance,"metrics",true,Map.of("dashboardUid","valid"),Set.of("grafana.query"),"test-actor");
        assertTrue(connectors().binding(b,env,"metrics").isEmpty());
        assertThrows(com.qcs.oncall.api.contract.repository.ConnectorRepository.Missing.class,
                ()->connectors().updateBinding(b,env,"metrics",false,Map.of("dashboardUid","valid"),Set.of("grafana.query"),0,"test-actor"));
        assertTrue(connectors().binding(a,env,"metrics").orElseThrow().enabled());
    }
    @Test void creatingAnotherInstanceDoesNotAuditAnotherTypeRegistration() {
        var first = connectors().createInstance("mock-grafana", key(), "mock://grafana", true, "test-actor");
        var second = connectors().createInstance("mock-grafana", key(), "mock://grafana", true, "test-actor");
        long typeId = jdbc.queryForObject("SELECT id FROM connector_types WHERE type_key='mock-grafana'", Long.class);
        assertEquals(1, jdbc.queryForObject("""
                SELECT COUNT(*) FROM configuration_audit
                WHERE resource_type='CONNECTOR_TYPE' AND action='REGISTER' AND resource_key=?
                """, Integer.class, Long.toString(typeId)));
        assertEquals(2, jdbc.queryForObject("""
                SELECT COUNT(*) FROM configuration_audit WHERE resource_type='CONNECTOR_INSTANCE'
                AND action='CREATE' AND resource_key IN (?,?)
                """, Integer.class, Long.toString(first.id()), Long.toString(second.id())));
    }

    @Test void connectorAuditFailureRollsBackAndInstanceRevisionIsChecked() {
        String instance=key();
        var before=connectors().createInstance("mock-grafana",instance,"mock://grafana",true,"test-actor");
        jdbc.execute("ALTER TABLE configuration_audit ADD CONSTRAINT reject_connector_audit CHECK (resource_type <> 'CONNECTOR_INSTANCE' OR resource_key <> '"+before.id()+"' OR action <> 'UPDATE')");
        try {
            assertCheckViolation(()->connectors().setInstanceEnabled(instance,false,0,"test-actor"));
            assertEquals(before,connectors().instance(instance).orElseThrow());
        } finally { jdbc.execute("ALTER TABLE configuration_audit DROP CHECK reject_connector_audit"); }
        assertFalse(connectors().setInstanceEnabled(instance,false,0,"test-actor").enabled());
        assertThrows(com.qcs.oncall.api.contract.repository.ConnectorRepository.Conflict.class,
                ()->connectors().setInstanceEnabled(instance,true,0,"test-actor"));
    }
    @Test void incompatiblePersistedConnectorSchemaRejectsStartup() {
        connectors().createInstance("mock-grafana",key(),"mock://grafana",true,"test-actor");
        jdbc.update("UPDATE connector_types SET schema_version=2 WHERE type_key='mock-grafana'");
        try { assertThrows(RuntimeException.class,()->{ try(var ignored=start()) {} }); }
        finally { jdbc.update("UPDATE connector_types SET schema_version=1 WHERE type_key='mock-grafana'"); }
    }

}
