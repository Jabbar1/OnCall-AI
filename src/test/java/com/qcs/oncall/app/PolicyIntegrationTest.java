package com.qcs.oncall.app;

import com.qcs.oncall.api.contract.policy.*;
import com.qcs.oncall.api.contract.connector.ObservationProvider;
import com.qcs.oncall.api.contract.repository.*;
import com.qcs.oncall.app.security.MockOperationAuthorization;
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
    @Test void pollingDisableDoesNotDisableQueriesOrOtherApplicationAndFullBindingDisableBlocksBoth() {
        enable(); var scheduler=new PollingCoordinator(gate,dispatcher); scheduler.configure(List.of(pollA,pollB));
        assertEquals(2,scheduler.tick().size()); assertEquals(1,observer.count(pollA));
        override(appA,"grafana.poll",false,1);
        assertEquals(Set.of(pollB),scheduler.tick().keySet());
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
        enable(); var scheduler=new PollingCoordinator(gate,dispatcher); scheduler.configure(List.of(pollA,pollB));
        var plan=scheduler.reconcile(); assertEquals(2,plan.size());
        override(appA,"grafana.poll",false,1);
        assertEquals(PolicyDispatcher.Status.DISABLED,dispatcher.execute(plan.getFirst()).status());
        assertEquals(0,observer.count(pollA));
        assertEquals(Set.of(pollB),scheduler.tick().keySet());
        override(appA,"grafana.poll",true,2);
        assertEquals(2,scheduler.tick().size()); assertEquals(1,observer.count(pollA));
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
        var scheduler=new PollingCoordinator(gate,dispatcher); scheduler.configure(List.of(pollA,pollB));
        var results=scheduler.tick();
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
        jdbc.execute("ALTER TABLE configuration_audit ADD CONSTRAINT reject_policy_audit CHECK (resource_type <> 'FEATURE_OVERRIDE' OR resource_key <> '"+id+"')");
        try {
            assertThrows(RuntimeException.class,()->override(appA,"grafana.poll",false,1));
            assertTrue(gate.authorize(pollA).allowed());
        } finally { jdbc.execute("ALTER TABLE configuration_audit DROP CHECK reject_policy_audit"); }
        assertEquals(2,override(appA,"grafana.poll",false,1));
    }
    @Test void malformedPolicyFailsClosedInsteadOfEnablingCalls() {
        enable(); jdbc.update("INSERT INTO global_settings(setting_key,value_json) VALUES ('emergency-disable','{}')");
        assertEquals(PolicyDispatcher.Status.INVALID_CONFIG,dispatcher.execute(pollA).status());
        assertEquals(0,observer.count(pollA));
    }
}
