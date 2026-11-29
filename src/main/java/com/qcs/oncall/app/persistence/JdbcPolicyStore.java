package com.qcs.oncall.app.persistence;

import com.qcs.oncall.api.contract.policy.*;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.support.TransactionOperations;

public final class JdbcPolicyStore implements PolicyStore {
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final Clock clock;
    private final TransactionTemplate read;
    private final TransactionOperations write;
    public JdbcPolicyStore(JdbcTemplate jdbc,PlatformTransactionManager manager,ObjectMapper json,Clock clock,TransactionOperations write) {
        this.jdbc=jdbc; this.json=json; this.clock=clock;
        read=new TransactionTemplate(manager);
        read.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        read.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        read.setReadOnly(true); read.setTimeout(5);
        this.write=write;
    }
    @Override public Optional<Snapshot> read(ExecutionRequest request) {
        return read.execute(status->snapshot(request));
    }
    private Optional<Snapshot> snapshot(ExecutionRequest request) {
        var rows=jdbc.queryForList("""
            SELECT a.id app_id,a.enabled app_enabled,a.revision app_revision,a.mode,
                e.environment_key,e.enabled env_enabled,e.revision env_revision,
                p.profile_key,p.defaults_json,p.revision profile_revision,
                i.enabled instance_enabled,i.revision instance_revision,i.endpoint_ref,
                b.enabled binding_enabled,b.revision binding_revision,b.mapping_json,
                t.type_key,t.schema_version,t.operations_json,
                f.default_enabled,f.schema_version feature_schema
            FROM applications a JOIN environments e ON a.environment_id=e.id
            LEFT JOIN application_profiles p ON a.profile_id=p.id
            JOIN application_connectors b ON b.application_id=a.id AND b.binding_key=?
            JOIN connector_instances i ON b.instance_id=i.id
            JOIN connector_types t ON i.type_id=t.id
            JOIN feature_definitions f ON f.feature_key=?
            WHERE a.service_key=? AND e.environment_key=?
            """,request.binding(),request.operation(),request.service(),request.environment());
        if(rows.isEmpty()) return Optional.empty();
        var base=rows.getFirst();
        if(number(base,"feature_schema")!=1) throw new InvalidConfiguration();
        Map<String,Long> revisions=new TreeMap<>();
        for(String key:List.of("app_revision","env_revision","instance_revision","binding_revision"))
            revisions.put(key,number(base,key));
        revisions.put("profile_revision",base.get("profile_revision")==null?0:number(base,"profile_revision"));
        boolean emergency=false;
        var global=jdbc.queryForList("SELECT value_json,revision FROM global_settings WHERE setting_key='emergency-disable'");
        revisions.put("emergency",0L);
        if(!global.isEmpty()) {
            var value=tree((String)global.getFirst().get("value_json"));
            if(!value.isBoolean()) throw new InvalidConfiguration();
            emergency=value.booleanValue(); revisions.put("emergency",number(global.getFirst(),"revision"));
        }
        List<Preference> preferences=new ArrayList<>();
        preferences.add(new Preference("DEFAULT",bool(base,"default_enabled"),0));
        override(preferences,Scope.GLOBAL,"*",request.operation());
        override(preferences,Scope.ENVIRONMENT,request.environment(),request.operation());
        if(base.get("profile_key")!=null) {
            var defaults=tree((String)base.get("defaults_json"));
            if(!defaults.isObject()) throw new InvalidConfiguration();
            var feature=defaults.get(request.operation());
            if(feature!=null) {
                if(!feature.isBoolean()) throw new InvalidConfiguration();
                preferences.add(new Preference("PROFILE_DEFAULT",feature.booleanValue(),revisions.get("profile_revision")));
            }
            override(preferences,Scope.PROFILE,(String)base.get("profile_key"),request.operation());
        }
        String appId=Long.toString(number(base,"app_id"));
        override(preferences,Scope.APPLICATION,appId,request.operation());
        override(preferences,Scope.CLIENT,appId+"/"+request.clientScope(),request.operation());
        var binding=tree((String)base.get("mapping_json"));
        if(!binding.isObject() || !binding.path("resources").isObject()) throw new InvalidConfiguration();
        Map<String,String> mapping=new TreeMap<>();
        for(var entry:binding.path("resources").properties()) {
            if(!entry.getValue().isTextual()) throw new InvalidConfiguration();
            mapping.put(entry.getKey(),entry.getValue().textValue());
        }
        return Optional.of(new Snapshot(emergency,bool(base,"env_enabled"),bool(base,"app_enabled"),
                bool(base,"instance_enabled"),bool(base,"binding_enabled"),(String)base.get("mode"),
                (String)base.get("type_key"),(int)number(base,"schema_version"),(String)base.get("endpoint_ref"),mapping,
                strings(tree((String)base.get("operations_json"))),strings(binding.path("operations")),preferences,revisions));
    }
    private void override(List<Preference> target,Scope scope,String key,String feature) {
        var rows=jdbc.queryForList("SELECT enabled,revision FROM feature_overrides WHERE scope_type=? AND scope_key=? AND feature_key=?",
                scope.name(),key,feature);
        if(!rows.isEmpty()) target.add(new Preference(scope.name(),bool(rows.getFirst(),"enabled"),number(rows.getFirst(),"revision")));
    }
    private static long number(Map<String,Object> row,String key) { return ((Number)row.get(key)).longValue(); }
    private static boolean bool(Map<String,Object> row,String key) {
        Object value=row.get(key);
        if(value instanceof Boolean b) return b;
        if(value instanceof Number n && (n.intValue()==0 || n.intValue()==1)) return n.intValue()==1;
        throw new InvalidConfiguration();
    }
    private JsonNode tree(String value) {
        try { return json.readTree(value); }
        catch(JsonProcessingException failure) { throw new InvalidConfiguration(); }
    }
    private Set<String> strings(JsonNode value) {
        if(!value.isArray() || value.size()>200) throw new InvalidConfiguration();
        Set<String> result=new TreeSet<>();
        for(var item:value) { if(!item.isTextual()) throw new InvalidConfiguration(); result.add(item.textValue()); }
        return Set.copyOf(result);
    }
    private static void actor(String actor,long revision) {
        if(actor==null || !actor.matches("[A-Za-z0-9@._:-]{1,128}") || revision<0)
            throw new IllegalArgumentException("Invalid policy actor/revision");
    }
    private void validateScope(Scope scope,String key) {
        if(scope==null || key==null) throw new IllegalArgumentException("Scope is required");
        switch(scope) {
            case GLOBAL -> { if(!"*".equals(key)) throw new IllegalArgumentException("Invalid global scope"); }
            case ENVIRONMENT, PROFILE -> {
                if(!key.matches("[a-z][a-z0-9_-]{0,63}")) throw new IllegalArgumentException("Invalid scope key");
                String query=scope==Scope.ENVIRONMENT?"SELECT id FROM environments WHERE environment_key=? FOR SHARE":
                        "SELECT id FROM application_profiles WHERE profile_key=? FOR SHARE";
                if(jdbc.queryForList(query,key).isEmpty()) throw new IllegalArgumentException("Missing scope reference");
            }
            case APPLICATION, CLIENT -> {
                String id=key;
                if(scope==Scope.CLIENT) {
                    if(!key.matches("[1-9][0-9]{0,18}/[a-z][a-z0-9_-]{0,63}")) throw new IllegalArgumentException("Invalid client scope");
                    id=key.substring(0,key.indexOf('/'));
                }
                if(!id.matches("[1-9][0-9]{0,18}")) throw new IllegalArgumentException("Invalid application scope");
                long appId;
                try { appId=Long.parseLong(id); } catch(NumberFormatException invalid) { throw new IllegalArgumentException("Invalid application scope"); }
                if(jdbc.queryForList("SELECT id FROM applications WHERE id=? FOR SHARE",appId).isEmpty())
                    throw new IllegalArgumentException("Missing scope reference");
            }
        }
    }
    @Override public long setOverride(Scope scope,String key,String feature,boolean enabled,long expected,String actor) {
        actor(actor,expected);
        if(feature==null || feature.length()>128 || !feature.matches("[a-z][a-z0-9_-]*(\\.[a-z][a-z0-9_-]*)+")) throw new IllegalArgumentException("Invalid feature key");
        return write.execute(status->{
            validateScope(scope,key);
            if(jdbc.queryForList("SELECT feature_key FROM feature_definitions WHERE feature_key=? AND schema_version=1 FOR SHARE",feature).isEmpty())
                throw new IllegalArgumentException("Unregistered feature key");
            jdbc.update("INSERT INTO feature_overrides(scope_type,scope_key,feature_key,enabled,config_json) VALUES (?,?,?,false,'{}') ON DUPLICATE KEY UPDATE id=id",
                    scope.name(),key,feature);
            var before=jdbc.queryForMap("SELECT id,enabled,revision FROM feature_overrides WHERE scope_type=? AND scope_key=? AND feature_key=? FOR UPDATE",scope.name(),key,feature);
            if(number(before,"revision")!=expected) throw new Conflict();
            jdbc.update("UPDATE feature_overrides SET enabled=?,revision=revision+1 WHERE id=?",enabled,number(before,"id"));
            var previous=Map.of("enabled",bool(before,"enabled"),"revision",expected);
            var next=Map.of("scope",scope.name(),"scopeKey",key,"feature",feature,"enabled",enabled,"revision",expected+1);
            audit(actor,"FEATURE_OVERRIDE",Long.toString(number(before,"id")),expected==0?null:previous,next);
            return expected+1;
        });
    }
    @Override public long setEmergencyDisabled(boolean disabled,long expected,String actor) {
        actor(actor,expected);
        return write.execute(status->{
            jdbc.update("INSERT INTO global_settings(setting_key,value_json) VALUES ('emergency-disable','false') ON DUPLICATE KEY UPDATE setting_key=setting_key");
            var before=jdbc.queryForMap("SELECT value_json,revision FROM global_settings WHERE setting_key='emergency-disable' FOR UPDATE");
            if(number(before,"revision")!=expected) throw new Conflict();
            var old=tree((String)before.get("value_json"));
            if(!old.isBoolean()) throw new InvalidConfiguration();
            jdbc.update("UPDATE global_settings SET value_json=?,revision=revision+1 WHERE setting_key='emergency-disable'",Boolean.toString(disabled));
            audit(actor,"GLOBAL_SETTING","emergency-disable",Map.of("disabled",old.booleanValue(),"revision",expected),Map.of("disabled",disabled,"revision",expected+1));
            return expected+1;
        });
    }
    private void audit(String actor,String type,String key,Object before,Object after) {
        try {
            jdbc.update("INSERT INTO configuration_audit(actor_id,resource_type,resource_key,action,safe_before_json,safe_after_json,occurred_at) VALUES (?,?,?,'UPDATE',?,?,?)",
                    actor,type,key,before==null?null:json.writeValueAsString(before),json.writeValueAsString(after),LocalDateTime.ofInstant(clock.instant(),ZoneOffset.UTC));
        } catch(JsonProcessingException failure) { throw new InvalidConfiguration(); }
    }
}
