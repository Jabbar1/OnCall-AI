package com.qcs.oncall.app.persistence;

import com.qcs.oncall.api.contract.connector.ConnectorType.Descriptor;
import com.qcs.oncall.api.contract.repository.ConnectorRepository;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.*;
import java.util.*;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.transaction.support.TransactionOperations;

public final class JdbcConnectorRepository implements ConnectorRepository {
    private final JdbcTemplate jdbc;
    private final TransactionOperations tx;
    private final ObjectMapper json;
    private final Clock clock;
    private static final String INSTANCES="""
        SELECT i.id,i.instance_key,t.type_key,i.endpoint_ref,i.enabled,i.revision
        FROM connector_instances i JOIN connector_types t ON t.id=i.type_id
        """;
    private static final String BINDINGS="SELECT id,application_id,binding_key,instance_id,enabled,mapping_json,revision FROM application_connectors";
    private final RowMapper<Instance> instanceMapper=(rs,row)->new Instance(rs.getLong(1),rs.getString(2),rs.getString(3),rs.getString(4),rs.getBoolean(5),rs.getLong(6));
    public JdbcConnectorRepository(JdbcTemplate jdbc,TransactionOperations tx,ObjectMapper json,Clock clock) {
        this.jdbc=jdbc; this.tx=tx; this.json=json; this.clock=clock;
    }
    private String encode(Object value) {
        try { return json.writeValueAsString(value); }
        catch(JsonProcessingException failure) { throw new IllegalStateException("Cannot encode connector metadata",failure); }
    }
    private Set<String> operations(String value) {
        try { return Set.copyOf(json.readValue(value,new TypeReference<Set<String>>(){})); }
        catch(JsonProcessingException failure) { throw new IllegalStateException("Invalid persisted operation keys",failure); }
    }
    private long register(Descriptor descriptor,String actor) {
        boolean registered;
        try {
            jdbc.update("INSERT INTO connector_types(type_key,schema_version,operations_json) VALUES (?,?,?)",
                    descriptor.key(),descriptor.schemaVersion(),encode(new TreeSet<>(descriptor.operations())));
            registered = true;
        } catch (DuplicateKeyException existingType) {
            registered = false;
        }
        long id=jdbc.queryForObject("SELECT id FROM connector_types WHERE type_key=? FOR UPDATE",Long.class,descriptor.key());
        var stored=jdbc.queryForObject("SELECT schema_version,operations_json FROM connector_types WHERE id=? FOR UPDATE",
                (rs,row)->new Descriptor(descriptor.key(),rs.getInt(1),operations(rs.getString(2))),id);
        if (!descriptor.equals(stored)) throw new IllegalStateException("Persisted connector schema does not match registered code");
        for(String operation:new TreeSet<>(descriptor.operations())) {
            jdbc.update("INSERT INTO feature_definitions(feature_key,default_enabled,schema_version,description) VALUES (?,false,1,?) ON DUPLICATE KEY UPDATE feature_key=feature_key",
                    operation,"Connector operation: "+operation);
            var valid=jdbc.queryForObject("SELECT schema_version=1 AND default_enabled=false FROM feature_definitions WHERE feature_key=?",Boolean.class,operation);
            if (!Boolean.TRUE.equals(valid)) throw new IllegalStateException("Incompatible operation definition");
        }
        if (registered) audit(actor,"CONNECTOR_TYPE",Long.toString(id),"REGISTER",null,descriptor);
        return id;
    }
    @Override public List<Descriptor> descriptors() {
        var rows=jdbc.query("SELECT type_key,schema_version,operations_json FROM connector_types ORDER BY id LIMIT 201",
                (rs,row)->new Descriptor(rs.getString(1),rs.getInt(2),operations(rs.getString(3))));
        if(rows.size()>200) throw new IllegalStateException("Connector catalog exceeds supported size");
        return List.copyOf(rows);
    }
    @Override public Instance createInstance(Descriptor descriptor,String key,String endpoint,boolean enabled,String actor) {
        try {
            return tx.execute(status->{
                long typeId=register(descriptor,actor);
                jdbc.update("INSERT INTO connector_instances(type_id,instance_key,endpoint_ref,enabled,config_json) VALUES (?,?,?,?,'{}')",typeId,key,endpoint,enabled);
                var created=instance(key).orElseThrow();
                audit(actor,"CONNECTOR_INSTANCE",Long.toString(created.id()),"CREATE",null,created);
                return created;
            });
        } catch(DuplicateKeyException duplicate) { throw new Duplicate(); }
    }
    @Override public Optional<Instance> instance(String key) {
        return jdbc.query(INSTANCES+" WHERE i.instance_key=?",instanceMapper,key).stream().findFirst();
    }
    @Override public List<Instance> instances(long afterId, int limit) {
        page(afterId, limit);
        return List.copyOf(jdbc.query(INSTANCES+" WHERE i.id>? ORDER BY i.id LIMIT ?",instanceMapper,afterId,limit));
    }
    private static void page(long afterId, int limit) {
        if (afterId < 0 || limit < 1 || limit > 200) throw new IllegalArgumentException("Invalid page bounds");
    }
    @Override public Optional<Instance> instanceById(long id) {
        return jdbc.query(INSTANCES+" WHERE i.id=?",instanceMapper,id).stream().findFirst();
    }
    @Override public Instance setInstanceEnabled(String key,boolean enabled,long revision,String actor) {
        return tx.execute(status->{
            var before=instance(key).orElseThrow(Missing::new);
            if(before.revision()!=revision) throw new Conflict();
            if(jdbc.update("UPDATE connector_instances SET enabled=?,revision=revision+1 WHERE id=? AND revision=?",enabled,before.id(),revision)!=1)
                throw new Conflict();
            var after=new Instance(before.id(),key,before.typeKey(),before.endpointRef(),enabled,revision+1);
            audit(actor,"CONNECTOR_INSTANCE",Long.toString(after.id()),"UPDATE",before,after);
            return after;
        });
    }
    private String mapping(Map<String,String> mapping,Set<String> operations) {
        return encode(Map.of("resources",mapping,"operations",new TreeSet<>(operations)));
    }
    private Binding readBinding(java.sql.ResultSet rs,int row) throws java.sql.SQLException {
        try {
            var tree=json.readTree(rs.getString(6));
            var resources=json.convertValue(tree.required("resources"),new TypeReference<Map<String,String>>(){});
            var operations=operations(tree.required("operations").toString());
            return new Binding(rs.getLong(1),rs.getLong(2),rs.getString(3),rs.getLong(4),rs.getBoolean(5),resources,operations,rs.getLong(7));
        } catch(JsonProcessingException failure) { throw new IllegalStateException("Invalid persisted binding",failure); }
    }
    @Override public List<Binding> bindings(long appId, long afterId, int limit) {
        page(afterId, limit);
        return List.copyOf(jdbc.query(BINDINGS+" WHERE application_id=? AND id>? ORDER BY id LIMIT ?",
                this::readBinding,appId,afterId,limit));
    }
    @Override public Optional<Binding> bindingById(long appId, long bindingId) {
        return jdbc.query(BINDINGS+" WHERE application_id=? AND id=?",this::readBinding,appId,bindingId).stream().findFirst();
    }
    @Override public Optional<Binding> binding(long appId,String key) {
        return jdbc.query(BINDINGS+" WHERE application_id=? AND binding_key=?",this::readBinding,appId,key).stream().findFirst();
    }
    @Override public Binding createBinding(long appId,long instanceId,String key,boolean enabled,Map<String,String> mapping,Set<String> operations,String actor) {
        try {
            return tx.execute(status->{
                jdbc.update("INSERT INTO application_connectors(application_id,instance_id,binding_key,enabled,mapping_json) VALUES (?,?,?,?,?)",
                        appId,instanceId,key,enabled,mapping(mapping,operations));
                var created=binding(appId,key).orElseThrow();
                audit(actor,"CONNECTOR_BINDING",Long.toString(created.id()),"CREATE",null,created);
                return created;
            });
        } catch(DuplicateKeyException duplicate) { throw new Duplicate(); }
    }
    @Override public Binding updateBinding(long appId,String key,boolean enabled,Map<String,String> mapping,Set<String> operations,long revision,String actor) {
        return tx.execute(status->{
            var before=binding(appId,key).orElseThrow(Missing::new);
            if(before.revision()!=revision) throw new Conflict();
            if(jdbc.update("UPDATE application_connectors SET enabled=?,mapping_json=?,revision=revision+1 WHERE id=? AND application_id=? AND revision=?",
                    enabled,mapping(mapping,operations),before.id(),appId,revision)!=1) throw new Conflict();
            var after=new Binding(before.id(),appId,key,before.instanceId(),enabled,mapping,operations,revision+1);
            audit(actor,"CONNECTOR_BINDING",Long.toString(after.id()),"UPDATE",before,after);
            return after;
        });
    }
    private void audit(String actor,String resource,String key,String action,Object before,Object after) {
        jdbc.update("INSERT INTO configuration_audit(actor_id,resource_type,resource_key,action,safe_before_json,safe_after_json,occurred_at) VALUES (?,?,?,?,?,?,?)",
                actor,resource,key,action,before==null?null:encode(before),encode(after),LocalDateTime.ofInstant(clock.instant(),ZoneOffset.UTC));
    }
}
