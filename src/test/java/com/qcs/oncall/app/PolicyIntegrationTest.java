package com.qcs.oncall.app;

import com.qcs.oncall.api.contract.policy.*;
import com.qcs.oncall.api.contract.connector.ObservationProvider;
import com.qcs.oncall.api.contract.repository.*;
import com.qcs.oncall.app.security.MockOperationAuthorization;
import com.qcs.oncall.app.scheduling.MockPollingScheduler;
import com.qcs.oncall.app.security.MockDispatchAdmission;
import com.qcs.oncall.connectors.mock.MockGrafanaObserver;
import com.qcs.oncall.core.feature.*;
import com.qcs.oncall.core.registry.*;
import java.time.Clock;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.*;
import org.springframework.boot.WebApplicationType;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.*;
import static org.junit.jupiter.api.Assertions.*;
import static com.qcs.oncall.api.contract.policy.PolicyStore.Scope.*;

@Tag("integration") @Testcontainers @TestInstance(TestInstance.Lifecycle.PER_CLASS)
class PolicyIntegrationTest {
    @Container static final MySQLContainer<?> MYSQL=new MySQLContainer<>("mysql:8.4.7")
            .withDatabaseName("policy_test").withUsername("policy_test").withPassword(UUID.randomUUID().toString());
    private ConfigurableApplicationContext context;
    private JdbcTemplate jdbc;
    private PolicyStore store;
    private PolicyGate gate;
    private MockOperationAuthorization authorization;
    private ApplicationRegistry apps;
    private ConnectorRegistry connectors;
    private EnvironmentRepository environments;
    private String environment,profile,serviceA,serviceB,instance;
    private long appA,appB;
    private ExecutionRequest pollA,pollB,queryA;
    private CountingObserver observer;
    private PolicyDispatcher dispatcher;
    private void start() {
        var application=OnCallApplication.createApplication(); application.setWebApplicationType(WebApplicationType.NONE);
        context=application.run("--QCS_DB_URL="+MYSQL.getJdbcUrl(),"--QCS_DB_USERNAME="+MYSQL.getUsername(),"--QCS_DB_PASSWORD="+MYSQL.getPassword());
        jdbc=context.getBean(JdbcTemplate.class); store=context.getBean(PolicyStore.class); gate=context.getBean(PolicyGate.class);
        authorization=context.getBean(MockOperationAuthorization.class); apps=context.getBean(ApplicationRegistry.class);
        connectors=context.getBean(ConnectorRegistry.class); environments=context.getBean(EnvironmentRepository.class);
    }
    @BeforeAll void initialize() { start(); }
    @AfterAll void close() { if(context!=null) context.close(); }
    private String key() { return "test-"+UUID.randomUUID(); }
    private ExecutionRequest request(String service,String operation) { return new ExecutionRequest(service,environment,"metrics",operation,"test-actor","client-one"); }
    @BeforeEach void fixture() {
        jdbc.update("DELETE FROM feature_overrides"); jdbc.update("DELETE FROM global_settings");
        environment=key(); profile=key(); serviceA=key(); serviceB=key(); instance=key();
        environments.create(environment,true,"test-actor"); apps.createProfile(profile,"test-actor");
        appA=apps.register(serviceA,environment,profile,"team",true,"test-actor").id();
        appB=apps.register(serviceB,environment,null,"team",true,"test-actor").id();
        connectors.createInstance("mock-grafana",instance,"mock://grafana",true,"test-actor");
        var mapping=Map.of("dashboardUid","synthetic-dashboard"); var operations=Set.of("grafana.poll","grafana.query");
        connectors.bind(serviceA,environment,instance,"metrics",true,mapping,operations,"test-actor");
        connectors.bind(serviceB,environment,instance,"metrics",true,mapping,operations,"test-actor");
        pollA=request(serviceA,"grafana.poll"); pollB=request(serviceB,"grafana.poll"); queryA=request(serviceA,"grafana.query");
        grant(); observer=new CountingObserver(); dispatcher=new PolicyDispatcher(gate,context.getBean(MockDispatchAdmission.class),List.of(observer),4);
    }
    private void grant() {
        Set<MockOperationAuthorization.Grant> grants=new HashSet<>();
        for(var request:List.of(pollA,pollB,queryA)) grants.add(new MockOperationAuthorization.Grant(request.service(),request.environment(),request.binding(),request.operation(),request.clientScope()));
        authorization.replaceGrants("test-actor",grants);
    }
    private long override(long app,String operation,boolean enabled,long revision) {
        return store.setOverride(APPLICATION,Long.toString(app),operation,enabled,revision,"test-actor");
    }
    private void enable() {
        override(appA,"grafana.poll",true,0); override(appA,"grafana.query",true,0); override(appB,"grafana.poll",true,0);
    }
    private static class CountingObserver implements ObservationProvider {
        final Map<ExecutionRequest,AtomicInteger> calls=new ConcurrentHashMap<>();
        Runnable during=()->{};
        ExecutionRequest failing;
        boolean empty;
        @Override public String typeKey() { return "mock-grafana"; }
        @Override public int schemaVersion() { return 1; }
        @Override public Observation observe(ExecutionRequest request,PolicyStore.Snapshot snapshot) {
            calls.computeIfAbsent(request,key->new AtomicInteger()).incrementAndGet(); during.run();
            if(request.equals(failing)) throw new IllegalStateException("Synthetic outage");
            return empty?new Observation(List.of()):new MockGrafanaObserver(Clock.systemUTC()).observe(request,snapshot);
        }
        int count(ExecutionRequest request) { return calls.getOrDefault(request,new AtomicInteger()).get(); }
    }
    @Test void syntheticLogSearchHonorsBoundedTemplateClientGrantAndStableFingerprint() {
        var template = com.qcs.oncall.api.contract.log.LogSearchProvider.Template.DLQ_ERRORS;
        String operation = template.operation();
        String logInstance = key();
        connectors.createInstance("mock-splunk", logInstance, "mock://splunk", true, "test-actor");
        for (String service : List.of(serviceA, serviceB)) {
            connectors.bind(service, environment, logInstance, "logs", true,
                    Map.of("catalog", "synthetic-dlq"), Set.of(operation), "test-actor");
        }
        var logSearch = context.getBean(com.qcs.oncall.core.investigation.ScopedLogSearch.class);
        var from = java.time.Instant.parse("2026-11-29T12:00:00Z");
        var first = new ExecutionRequest(serviceA, environment, "logs", operation, "test-actor", "client-one");
        var second = new ExecutionRequest(serviceB, environment, "logs", operation, "test-actor", "client-one");
        var forbidden = new ExecutionRequest(serviceA, environment, "logs", operation, "test-actor", "client-two");
        authorization.replaceGrants("test-actor", Set.of(
                new MockOperationAuthorization.Grant(serviceA, environment, "logs", operation, "client-one"),
                new MockOperationAuthorization.Grant(serviceB, environment, "logs", operation, "client-one")));
        var window = from.plusSeconds(300);
        var query = new com.qcs.oncall.api.contract.log.LogSearchProvider.Search(first, template, from, window, 10);
        assertThrows(IllegalArgumentException.class, () ->
                new com.qcs.oncall.api.contract.log.LogSearchProvider.Search(first, template, from, from.plusSeconds(901), 10));
        assertThrows(IllegalArgumentException.class, () ->
                new com.qcs.oncall.api.contract.log.LogSearchProvider.Search(first, template, from, window, 51));
        assertThrows(IllegalArgumentException.class, () ->
                new com.qcs.oncall.api.contract.log.LogSearchProvider.Search(pollA, template, from, window, 10));
        assertEquals("DISABLED", logSearch.search(query).status().name());
        override(appA, operation, true, 0);
        override(appB, operation, true, 0);
        var findings = logSearch.search(query);
        assertEquals("SUCCESS", findings.status().name());
        assertEquals(findings, logSearch.search(query));
        var otherApp = logSearch.search(new com.qcs.oncall.api.contract.log.LogSearchProvider.Search(second, template, from, window, 10));
        assertNotEquals(findings.findings().getFirst().fingerprint(), otherApp.findings().getFirst().fingerprint());
        var otherClient = logSearch.search(new com.qcs.oncall.api.contract.log.LogSearchProvider.Search(forbidden, template, from, window, 10));
        assertEquals("FORBIDDEN", otherClient.status().name());
        assertTrue(otherClient.findings().isEmpty());
        store.setEmergencyDisabled(true, 0, "test-actor");
        assertEquals("DISABLED", logSearch.search(query).status().name());
        assertTrue(logSearch.search(query).findings().isEmpty());
    }

    @Test void logCheckpointSurvivesRecorderRestartAndLimitsRetryAndCatchUp() {
        var template = com.qcs.oncall.api.contract.log.LogSearchProvider.Template.PERIODIC_ERRORS;
        var instance = key();
        connectors.createInstance("mock-splunk-monitor",instance,"mock://splunk-monitor",true,"test-actor");
        var binding = connectors.bind(serviceA,environment,instance,"log-monitor",true,
                Map.of("catalog","synthetic-errors"),Set.of(template.operation()),"test-actor");
        var execution = new ExecutionRequest(serviceA,environment,binding.key(),template.operation(),"test-actor","client-one");
        var checkpoints = context.getBean(com.qcs.oncall.app.monitoring.LogCheckpoints.class);
        var scope = new com.qcs.oncall.app.monitoring.LogCheckpoints.Scope(appA,binding.id(),"client-one");
        checkpoints.configure(scope,new com.qcs.oncall.core.monitoring.LogSchedule(2,60,45,1,2),0,"test-actor");

        var clock = org.mockito.Mockito.mock(Clock.class);
        var search = org.mockito.Mockito.mock(com.qcs.oncall.core.investigation.ScopedLogSearch.class);
        var failed = new com.qcs.oncall.core.investigation.ScopedLogSearch.Result(
                com.qcs.oncall.core.investigation.ScopedLogSearch.Status.UNAVAILABLE,List.of());
        var empty = new com.qcs.oncall.core.investigation.ScopedLogSearch.Result(
                com.qcs.oncall.core.investigation.ScopedLogSearch.Status.NO_DATA,List.of());
        org.mockito.Mockito.when(search.search(org.mockito.ArgumentMatchers.any())).thenReturn(failed,empty,empty,failed,failed);
        var json = context.getBean(com.fasterxml.jackson.databind.ObjectMapper.class);
        var tx = context.getBean(org.springframework.transaction.support.TransactionOperations.class);
        var admission = context.getBean(com.qcs.oncall.api.contract.policy.DispatchAdmission.class);
        var recorder = new com.qcs.oncall.app.monitoring.LogWindowRecorder(jdbc,json,tx,admission,search,clock,checkpoints,
                context.getBean(com.qcs.oncall.app.monitoring.MonitorSections.class));
        org.mockito.Mockito.when(clock.instant()).thenReturn(java.time.Instant.parse("2026-11-29T12:07:30Z"));
        recorder.poll(execution);
        recorder.poll(execution);
        org.mockito.Mockito.verify(search).search(org.mockito.ArgumentMatchers.any());
        assertEquals(java.time.Instant.parse("2026-11-29T12:04:00Z"),checkpoints.read(scope).nextWindow());
        assertEquals(java.time.Instant.parse("2026-11-29T12:08:15Z"),checkpoints.read(scope).retryAfter());

        org.mockito.Mockito.when(clock.instant()).thenReturn(java.time.Instant.parse("2026-11-29T12:08:16Z"));
        var restarted = new com.qcs.oncall.app.monitoring.LogWindowRecorder(jdbc,json,tx,admission,search,clock,checkpoints,
                context.getBean(com.qcs.oncall.app.monitoring.MonitorSections.class));
        restarted.poll(execution);
        restarted.poll(execution);
        org.mockito.Mockito.verify(search,org.mockito.Mockito.times(2)).search(org.mockito.ArgumentMatchers.any());
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM proactive_log_windows WHERE binding_id=? AND error_count=0",
                Integer.class,binding.id()));

        org.mockito.Mockito.when(clock.instant()).thenReturn(java.time.Instant.parse("2026-11-29T12:30:00Z"));
        restarted.poll(execution);
        assertEquals(java.time.Instant.parse("2026-11-29T12:26:00Z"),checkpoints.read(scope).nextWindow());
        restarted.poll(execution);
        org.mockito.Mockito.when(clock.instant()).thenReturn(java.time.Instant.parse("2026-11-29T12:30:45Z"));
        restarted.poll(execution);
        assertEquals(java.time.Instant.parse("2026-11-29T12:28:00Z"),checkpoints.read(scope).nextWindow());
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM proactive_log_windows WHERE binding_id=? AND error_count IS NULL",
                Integer.class,binding.id()));
    }

    @Test void monitorSchedulerChecksSelectedServicesAndOnlyPublishesAuthorizedMockAlerts() {
        var template = com.qcs.oncall.api.contract.log.LogSearchProvider.Template.PERIODIC_ERRORS;
        String logInstance = key();
        connectors.createInstance("mock-splunk-monitor",logInstance,"mock://splunk-monitor",true,"test-actor");
        var a = connectors.bind(serviceA,environment,logInstance,"logs",true,
                Map.of("catalog","synthetic-errors"),Set.of(template.operation()),"test-actor");
        var b = connectors.bind(serviceB,environment,logInstance,"logs",true,
                Map.of("catalog","synthetic-errors"),Set.of(template.operation()),"test-actor");
        jdbc.batchUpdate("""
                INSERT INTO application_connectors(application_id,instance_id,binding_key,mapping_json)
                SELECT application_id,instance_id,?,mapping_json FROM application_connectors WHERE id=?
                """,java.util.stream.IntStream.range(0,201)
                .mapToObj(i -> new Object[]{"fixture-binding-" + i,a.id()}).toList());
        String serviceC = key();
        long appC = apps.register(serviceC,environment,null,"team",true,"test-actor").id();
        var c = connectors.bind(serviceC,environment,logInstance,"logs",true,
                Map.of("catalog","synthetic-errors"),Set.of(template.operation()),"test-actor");
        var monitors = context.getBean(com.qcs.oncall.app.monitoring.MonitorSections.class);
        assertEquals(201,monitors.available(environment,"").size());
        assertEquals(List.of(b.id(),c.id()),monitors.available(environment,serviceB + "," + serviceC + "/logs")
                .stream().map(com.qcs.oncall.app.monitoring.MonitorSections.Target::binding).toList());
        monitors.create(environment,"Service Watch","client-one",5,List.of(a.id(),b.id()),
                "TMOCK:CMOCK","oncall@example.test","test-actor");
        var section = monitors.list(environment,0).getFirst();
        assertEquals(2,monitors.targets(section.id()).size());
        store.setOverride(GLOBAL,"*",template.operation(),true,0,"test-actor");
        authorization.replaceGrants("test-actor",Set.of(
                new MockOperationAuthorization.Grant(serviceA,environment,"logs",template.operation(),"client-one"),
                new MockOperationAuthorization.Grant(serviceB,environment,"logs",template.operation(),"client-one"),
                new MockOperationAuthorization.Grant(serviceC,environment,"logs",template.operation(),"client-one"),
                new MockOperationAuthorization.Grant(serviceB,environment,"logs","monitors.alert-slack","client-one"),
                new MockOperationAuthorization.Grant(serviceC,environment,"logs","monitors.alert-slack","client-one"),
                new MockOperationAuthorization.Grant(serviceA,environment,"logs","monitors.alert-slack","client-one"),
                new MockOperationAuthorization.Grant(serviceA,environment,"logs","monitors.alert-email","client-one")));
        var now = java.time.Instant.parse("2026-11-30T12:05:01Z");
        var at = java.time.LocalDateTime.ofInstant(now.minusSeconds(301),java.time.ZoneOffset.UTC);
        for (var target : Map.of(appA,a.id(),appB,b.id(),appC,c.id()).entrySet()) {
            for (int week=1;week<=4;week++) {
                jdbc.update("""
                        INSERT INTO proactive_log_windows(application_id,binding_id,client_scope,window_start,window_seconds,error_count,decision_json)
                        VALUES (?,?,'client-one',?,300,1,'{}')
                        """,target.getKey(),target.getValue(),at.minusWeeks(week));
            }
        }
        var search = org.mockito.Mockito.mock(com.qcs.oncall.core.investigation.ScopedLogSearch.class);
        var group = new com.qcs.oncall.api.contract.log.LogSearchProvider.ErrorGroup("fixture",
                com.qcs.oncall.api.contract.log.LogSearchProvider.ErrorCode.DEPENDENCY_TIMEOUT,12,now.minusSeconds(301));
        org.mockito.Mockito.when(search.search(org.mockito.ArgumentMatchers.any())).thenReturn(
                new com.qcs.oncall.core.investigation.ScopedLogSearch.Result(
                        com.qcs.oncall.core.investigation.ScopedLogSearch.Status.SUCCESS,
                        List.of(new com.qcs.oncall.core.investigation.ScopedLogSearch.Finding("fixture",group))));
        var checkpoints = context.getBean(com.qcs.oncall.app.monitoring.LogCheckpoints.class);
        var recorder = new com.qcs.oncall.app.monitoring.LogWindowRecorder(jdbc,
                context.getBean(com.fasterxml.jackson.databind.ObjectMapper.class),
                context.getBean(org.springframework.transaction.support.TransactionOperations.class),
                context.getBean(DispatchAdmission.class),search,Clock.fixed(now,java.time.ZoneOffset.UTC),checkpoints,monitors);
        var execution = new ExecutionRequest(serviceA,environment,"logs",template.operation(),"test-actor","client-one");
        var scheduler = new MockPollingScheduler(new PollingCoordinator(gate,dispatcher),authorization,"test-actor",
                org.mockito.Mockito.mock(com.qcs.oncall.app.monitoring.HttpWindowRecorder.class),recorder);
        scheduler.poll();
        scheduler.poll();
        org.mockito.Mockito.verify(search,org.mockito.Mockito.times(3)).search(org.mockito.ArgumentMatchers.any());
        assertEquals(3,jdbc.queryForObject("""
                SELECT COUNT(*) FROM proactive_log_windows
                WHERE binding_id IN (?,?,?) AND window_start=? AND error_count=12
                """,Integer.class,a.id(),b.id(),c.id(),at));
        assertEquals(Map.of(serviceA,2L,serviceB,1L),jdbc.query("""
                SELECT JSON_UNQUOTE(JSON_EXTRACT(sanitized_payload_json,'$.service')), COUNT(*)
                FROM outbox WHERE idempotency_key LIKE ? AND state='SENT' GROUP BY 1
                """,rs -> {
                    var counts = new java.util.HashMap<String,Long>();
                    while (rs.next()) counts.put(rs.getString(1),rs.getLong(2));
                    return counts;
                },"mock-monitor:" + section.id() + ":%"));
        assertEquals(1,jdbc.queryForObject("""
                SELECT COUNT(*) FROM outbox WHERE idempotency_key LIKE ? AND type='MOCK_MONITOR_EMAIL'
                """,Integer.class,"mock-monitor:" + section.id() + ":%"));

        var scope = new com.qcs.oncall.app.monitoring.LogCheckpoints.Scope(appA,a.id(),"client-one");
        var prior = checkpoints.read(scope);
        var next = new com.qcs.oncall.core.monitoring.LogSchedule(5,0,45,2,6);
        assertEquals(45,checkpoints.configure(scope,next,prior.revision(),"test-actor").settings().retryDelaySeconds());
        assertThrows(com.qcs.oncall.app.monitoring.LogCheckpoints.Conflict.class,() -> checkpoints.configure(
                scope,new com.qcs.oncall.core.monitoring.LogSchedule(10,0,45,2,6),prior.revision()+1,"test-actor"));

        var later = new com.qcs.oncall.app.monitoring.LogWindowRecorder(jdbc,
                context.getBean(com.fasterxml.jackson.databind.ObjectMapper.class),
                context.getBean(org.springframework.transaction.support.TransactionOperations.class),
                context.getBean(DispatchAdmission.class),search,
                Clock.fixed(now.plusSeconds(300),java.time.ZoneOffset.UTC),checkpoints,monitors);
        org.mockito.Mockito.doAnswer(call -> {
            monitors.resize(environment,section.id(),10,0,"test-actor");
            return new com.qcs.oncall.core.investigation.ScopedLogSearch.Result(
                    com.qcs.oncall.core.investigation.ScopedLogSearch.Status.NO_DATA,List.of());
        }).when(search).search(org.mockito.ArgumentMatchers.any());
        later.poll(execution);
        assertNull(checkpoints.read(scope).nextWindow());
        assertEquals(45,checkpoints.read(scope).settings().retryDelaySeconds());
        assertEquals(0,jdbc.queryForObject("""
                SELECT COUNT(*) FROM proactive_log_windows WHERE binding_id=? AND window_start=? AND window_seconds=300
                """,Integer.class,a.id(),at.plusMinutes(5)));
        assertEquals(10,checkpoints.read(new com.qcs.oncall.app.monitoring.LogCheckpoints.Scope(appA,a.id(),"client-one"))
                .settings().windowMinutes());
        assertEquals(10,checkpoints.read(new com.qcs.oncall.app.monitoring.LogCheckpoints.Scope(appB,b.id(),"client-one"))
                .settings().windowMinutes());
    }

    @Test void pollingDisableDoesNotDisableQueriesOrOtherApplicationAndFullBindingDisableBlocksBoth() {
        enable();
        var scheduler = new MockPollingScheduler(new PollingCoordinator(gate, dispatcher), authorization, "test-actor",
                org.mockito.Mockito.mock(com.qcs.oncall.app.monitoring.HttpWindowRecorder.class),
                org.mockito.Mockito.mock(com.qcs.oncall.app.monitoring.LogWindowRecorder.class));
        scheduler.poll();
        assertEquals(1,observer.count(pollA));
        assertEquals(1,observer.count(pollB));
        override(appA,"grafana.poll",false,1);
        scheduler.poll();
        assertEquals(1,observer.count(pollA)); assertEquals(2,observer.count(pollB));
        assertEquals(PolicyDispatcher.Status.SUCCESS,dispatcher.execute(queryA).status());
        connectors.updateBinding(serviceA,environment,"metrics",false,Map.of("dashboardUid","synthetic-dashboard"),Set.of("grafana.poll","grafana.query"),0,"test-actor");
        assertEquals(PolicyDispatcher.Status.DISABLED,dispatcher.execute(queryA).status());
        assertEquals(PolicyDispatcher.Status.DISABLED,dispatcher.execute(pollA).status());
        assertEquals(1,observer.count(queryA));
        assertEquals(PolicyDispatcher.Status.SUCCESS,dispatcher.execute(pollB).status());
        connectors.setInstanceEnabled(instance,false,0,"test-actor");
        assertEquals(PolicyDispatcher.Status.DISABLED,dispatcher.execute(pollB).status());
    }
    @Test void inheritanceProvenanceAndExplicitDeniesBeatAuthorizedClientPreferences() {
        assertEquals(PolicyGate.Status.DISABLED,gate.authorize(pollA).status());
        store.setOverride(GLOBAL,"*","grafana.poll",true,0,"test-actor");
        assertEquals("GLOBAL",gate.authorize(pollA).provenance());
        store.setOverride(ENVIRONMENT,environment,"grafana.poll",false,0,"test-actor");
        assertEquals(PolicyGate.Status.DISABLED,gate.authorize(pollA).status());
        apps.updateProfile(profile,Map.of("grafana.poll",true),0,"test-actor");
        assertEquals("PROFILE_DEFAULT",gate.authorize(pollA).provenance());
        store.setOverride(PROFILE,profile,"grafana.poll",false,0,"test-actor");
        override(appA,"grafana.poll",true,0);
        assertEquals("APPLICATION",gate.authorize(pollA).provenance());
        store.setOverride(CLIENT,appA+"/client-one","grafana.poll",false,0,"test-actor");
        assertEquals(PolicyGate.Status.DISABLED,gate.authorize(pollA).status());
        store.setOverride(CLIENT,appA+"/client-one","grafana.poll",true,1,"test-actor");
        assertEquals("CLIENT",gate.authorize(pollA).provenance());
        store.setEmergencyDisabled(true,0,"test-actor");
        assertEquals("GLOBAL_DENY",gate.authorize(pollA).provenance());
        store.setEmergencyDisabled(false,1,"test-actor");
        environments.setEnabled(environment,false,0,"test-actor");
        assertEquals("ENVIRONMENT_DENY",gate.authorize(pollA).provenance());
        assertEquals(0,observer.count(pollA));
    }
    @Test void clientOverrideNeverGrantsCallerScopeAndMissingScopeIsNotAggregate() {
        enable(); store.setOverride(CLIENT,appA+"/client-two","grafana.poll",true,0,"test-actor");
        var other=new ExecutionRequest(serviceA,environment,"metrics","grafana.poll","test-actor","client-two");
        assertEquals(PolicyDispatcher.Status.FORBIDDEN,dispatcher.execute(other).status());
        authorization.replaceGrants("test-actor",Set.of());
        assertEquals(PolicyDispatcher.Status.FORBIDDEN,dispatcher.execute(pollA).status());
        assertEquals(0,observer.count(pollA));
    }
    @Test void staleSchedulerPlanIsRecheckedAtExecutionAndReenableNeedsNoRestart() {
        enable(); var scheduler=new PollingCoordinator(gate,dispatcher);
        var plan=scheduler.reconcile(List.of(pollA,pollB)); assertEquals(2,plan.size());
        override(appA,"grafana.poll",false,1);
        assertEquals(PolicyDispatcher.Status.DISABLED,dispatcher.execute(plan.getFirst()).status());
        assertEquals(0,observer.count(pollA));
        assertEquals(Set.of(pollB),scheduler.tick(List.of(pollA,pollB)).keySet());
        override(appA,"grafana.poll",true,2);
        assertEquals(2,scheduler.tick(List.of(pollA,pollB)).size()); assertEquals(1,observer.count(pollA));
    }
    @Test void inFlightRevocationDiscardsResultsAndStopsSubsequentCalls() {
        enable(); observer.during=()->override(appA,"grafana.poll",false,1);
        var result=dispatcher.execute(pollA);
        assertEquals(PolicyDispatcher.Status.REVOKED,result.status()); assertNull(result.observation());
        assertEquals(PolicyDispatcher.Status.DISABLED,dispatcher.execute(pollA).status());
        assertEquals(1,observer.count(pollA));
        observer.during=()->{};
        assertEquals(PolicyDispatcher.Status.SUCCESS,dispatcher.execute(pollB).status());
    }
    @Test void bindingMappingChangeDiscardsOtherwiseAllowedInFlightResult() {
        enable(); observer.during=()->connectors.updateBinding(serviceA,environment,"metrics",true,Map.of("dashboardUid","changed-dashboard"),Set.of("grafana.poll","grafana.query"),0,"test-actor");
        assertEquals(PolicyDispatcher.Status.REVOKED,dispatcher.execute(pollA).status());
        observer.during=()->{}; assertEquals(PolicyDispatcher.Status.SUCCESS,dispatcher.execute(pollA).status());
    }
    @Test void providerFailureAndNoDataAreNotHealthyAndDoNotStopOtherApplications() {
        enable(); observer.failing=pollA;
        var scheduler=new PollingCoordinator(gate,dispatcher);
        var results=scheduler.tick(List.of(pollA,pollB));
        assertEquals(PolicyDispatcher.Status.UNAVAILABLE,results.get(pollA).status());
        assertEquals(PolicyDispatcher.Status.SUCCESS,results.get(pollB).status());
        observer.failing=null; observer.empty=true;
        assertEquals(PolicyDispatcher.Status.NO_DATA,dispatcher.execute(pollA).status());
    }
    @Test void freshPolicyReadEscapesAnOlderAmbientTransactionSnapshot() throws Exception {
        enable(); var transaction=new TransactionTemplate(context.getBean(PlatformTransactionManager.class));
        transaction.execute(status->{
            jdbc.queryForList("SELECT * FROM feature_overrides");
            try(var executor=Executors.newSingleThreadExecutor()) {
                executor.submit(()->override(appA,"grafana.poll",false,1)).get(5,TimeUnit.SECONDS);
            } catch(Exception failure) { throw new RuntimeException(failure); }
            assertEquals(PolicyGate.Status.DISABLED,gate.authorize(pollA).status());
            assertEquals(PolicyDispatcher.Status.UNAVAILABLE,dispatcher.execute(pollA).status());
            return null;
        });
        assertEquals(0,observer.count(pollA));
    }
    @Test void persistedEmergencyDisableSurvivesRestartAndMockGrantsDefaultToDeny() {
        enable(); store.setEmergencyDisabled(true,0,"test-actor");
        context.close(); start(); dispatcher=new PolicyDispatcher(gate,context.getBean(MockDispatchAdmission.class),List.of(observer),4);
        assertEquals(PolicyDispatcher.Status.FORBIDDEN,dispatcher.execute(pollA).status());
        grant(); assertEquals(PolicyDispatcher.Status.DISABLED,dispatcher.execute(pollA).status());
        assertEquals("GLOBAL_DENY",gate.authorize(pollA).provenance());
        assertEquals(0,observer.count(pollA));
    }
    @Test void policyUpdatesValidateScopeAndRevisionAndRollbackWithAuditFailure() {
        enable();
        assertThrows(IllegalArgumentException.class,()->store.setOverride(ENVIRONMENT,"missing","grafana.poll",true,0,"test-actor"));
        assertThrows(IllegalArgumentException.class,()->store.setOverride(APPLICATION,Long.toString(appA),"unknown.feature",true,0,"test-actor"));
        assertThrows(PolicyStore.Conflict.class,()->override(appA,"grafana.poll",false,0));
        long id=jdbc.queryForObject("SELECT id FROM feature_overrides WHERE scope_type='APPLICATION' AND scope_key=? AND feature_key='grafana.poll'",Long.class,Long.toString(appA));
        jdbc.execute("ALTER TABLE configuration_audit ADD CONSTRAINT reject_policy_audit CHECK (resource_type <> 'FEATURE_OVERRIDE' OR resource_key <> '"+id+"' OR JSON_EXTRACT(safe_after_json,'$.revision') <> 2)");
        try {
            assertThrows(RuntimeException.class,()->override(appA,"grafana.poll",false,1));
            assertTrue(gate.authorize(pollA).allowed());
        } finally { jdbc.execute("ALTER TABLE configuration_audit DROP CHECK reject_policy_audit"); }
        assertEquals(2,override(appA,"grafana.poll",false,1));
    }
    @Test void concurrentMysqlDisableWaitsForAdmittedObservationAndSubsequentTicksSkipIt() throws Exception {
        enable();
        var observing = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        observer.during = () -> {
            observing.countDown();
            try {
                if (!release.await(3, TimeUnit.SECONDS)) throw new IllegalStateException("Observation timed out");
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(interrupted);
            }
        };
        try (var executor = Executors.newFixedThreadPool(2)) {
            var dispatch = executor.submit(() -> dispatcher.execute(pollA));
            try {
                assertTrue(observing.await(3, TimeUnit.SECONDS));
                var disableStarted = new CountDownLatch(1);
                var disable = executor.submit(() -> {
                    disableStarted.countDown();
                    return override(appA,"grafana.poll",false,1);
                });
                assertTrue(disableStarted.await(3, TimeUnit.SECONDS));
                assertThrows(TimeoutException.class, () -> disable.get(100, TimeUnit.MILLISECONDS));
                release.countDown();
                assertEquals(PolicyDispatcher.Status.SUCCESS, dispatch.get(3, TimeUnit.SECONDS).status());
                assertEquals(2L, disable.get(3, TimeUnit.SECONDS));
            } finally {
                release.countDown();
            }
        }
        var scheduler = new MockPollingScheduler(new PollingCoordinator(gate, dispatcher), authorization, "test-actor",
                org.mockito.Mockito.mock(com.qcs.oncall.app.monitoring.HttpWindowRecorder.class),
                org.mockito.Mockito.mock(com.qcs.oncall.app.monitoring.LogWindowRecorder.class));
        scheduler.poll();
        store.setEmergencyDisabled(true,0,"test-actor");
        scheduler.poll();
        assertEquals(1, observer.count(pollA));
        assertEquals(1, observer.count(pollB));
    }
    @Test void malformedPolicyFailsClosedInsteadOfEnablingCalls() {
        enable(); jdbc.update("INSERT INTO global_settings(setting_key,value_json) VALUES ('emergency-disable','{}')");
        assertEquals(PolicyDispatcher.Status.INVALID_CONFIG,dispatcher.execute(pollA).status());
        assertEquals(0,observer.count(pollA));
    }
}
