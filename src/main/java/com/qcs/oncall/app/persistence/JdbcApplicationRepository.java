package com.qcs.oncall.app.persistence;

import com.qcs.oncall.api.contract.repository.ApplicationRepository;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.Map;
import java.util.List;
import java.util.TreeMap;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionOperations;

public final class JdbcApplicationRepository implements ApplicationRepository {
    private final JdbcTemplate jdbc;
    private final TransactionOperations tx;
    private final Clock clock;
    private final ObjectMapper json;
    private static final String SELECT = """
        SELECT a.id, a.service_key, e.environment_key, p.profile_key, a.owner_team, a.enabled, a.mode, a.revision
        FROM applications a JOIN environments e ON e.id=a.environment_id
        LEFT JOIN application_profiles p ON p.id=a.profile_id
        """;
    public JdbcApplicationRepository(JdbcTemplate jdbc, TransactionOperations tx, Clock clock, ObjectMapper json) {
        this.jdbc=jdbc; this.tx=tx; this.clock=clock; this.json=json;
    }
    @Override public Profile createProfile(String key, String actor) {
        return createProfile(key, Map.of(), actor);
    }
    @Override public Profile createProfile(String key, Map<String, Boolean> defaults, String actor) {
        var snapshot = Map.copyOf(defaults);
        try {
            return tx.execute(status -> {
                validateFeatures(snapshot);
                jdbc.update("INSERT INTO application_profiles(profile_key, defaults_json) VALUES (?, ?)",key,metadata(snapshot));
                var result=findProfile(key).orElseThrow();
                audit(actor,"PROFILE",Long.toString(result.id()),"CREATE",null,result);
                return result;
            });
        } catch (DuplicateKeyException duplicate) { throw new AlreadyRegistered(); }
    }
    @Override public Optional<Profile> findProfile(String key) {
        return jdbc.query("SELECT id, profile_key, defaults_json, revision FROM application_profiles WHERE profile_key=?",
                (rs,row) -> new Profile(rs.getLong(1),rs.getString(2),readDefaults(rs.getString(3)),rs.getLong(4)),key)
                .stream().findFirst();
    }
    @Override public Profile updateProfile(String key, Map<String, Boolean> defaults, long revision, String actor) {
        var snapshot = Map.copyOf(defaults);
        return tx.execute(status -> {
            var before=findProfile(key).orElseThrow(MissingReference::new);
            if (before.revision()!=revision) throw new RevisionConflict();
            validateFeatures(snapshot);
            int changed=jdbc.update("UPDATE application_profiles SET defaults_json=?,revision=revision+1 WHERE id=? AND revision=?",
                    metadata(snapshot),before.id(),revision);
            if (changed!=1) throw new RevisionConflict();
            var after=new Profile(before.id(),key,snapshot,revision+1);
            audit(actor,"PROFILE",Long.toString(after.id()),"UPDATE",before,after);
            return after;
        });
    }
    private void validateFeatures(Map<String, Boolean> defaults) {
        // Stable lock order; prevent definition removal between validation and commit.
        for (String feature : new TreeMap<>(defaults).keySet()) {
            if (jdbc.query("SELECT feature_key FROM feature_definitions WHERE feature_key=? FOR SHARE",
                    (rs,row)->rs.getString(1),feature).isEmpty())
                throw new IllegalArgumentException("Unregistered feature key");
        }
    }
    private Map<String, Boolean> readDefaults(String value) {
        try {
            var tree=json.readTree(value);
            if (!tree.isObject()) throw new IllegalStateException("Invalid stored profile defaults");
            Map<String, Boolean> result=new TreeMap<>();
            var fields=tree.fields();
            while (fields.hasNext()) {
                var field=fields.next();
                if (!field.getValue().isBoolean()) throw new IllegalStateException("Invalid stored profile defaults");
                result.put(field.getKey(),field.getValue().booleanValue());
            }
            return Map.copyOf(result);
        } catch (JsonProcessingException failure) { throw new IllegalStateException("Invalid stored profile defaults",failure); }
    }
    private String metadata(Object value) {
        try { return json.writeValueAsString(value); }
        catch (JsonProcessingException failure) { throw new IllegalStateException("Cannot serialize safe registry metadata",failure); }
    }
    private static void page(long afterId, int limit) {
        if(afterId<0 || limit<1 || limit>200) throw new IllegalArgumentException("Invalid page bounds");
    }
    @Override public List<Profile> profiles(long afterId, int limit) {
        page(afterId,limit);
        return List.copyOf(jdbc.query("SELECT id,profile_key,defaults_json,revision FROM application_profiles WHERE id>? ORDER BY id LIMIT ?",
                (rs,row)->new Profile(rs.getLong(1),rs.getString(2),readDefaults(rs.getString(3)),rs.getLong(4)),afterId,limit));
    }
    @Override public List<Application> applications(String environment, long afterId, int limit) {
        page(afterId,limit);
        return List.copyOf(jdbc.query(SELECT+" WHERE e.environment_key=? AND a.id>? ORDER BY a.id LIMIT ?",
                this::readApplication,environment,afterId,limit));
    }
    private long environmentId(String key) {
        return jdbc.query("SELECT id FROM environments WHERE environment_key=?",(rs,row)->rs.getLong(1),key)
                .stream().findFirst().orElseThrow(MissingReference::new);
    }
    private Long profileId(String key) {
        return key == null ? null : findProfile(key).orElseThrow(MissingReference::new).id();
    }
    @Override public Application create(String service, String environment, String profile, String owner, boolean enabled, String actor, Ownership contacts) {
        try {
            return tx.execute(status -> {
                long environmentId=environmentId(environment);
                Long profileId=profileId(profile);
                var savedContacts = contacts == null ? new Ownership(null,null) : contacts;
                jdbc.update("""
                        INSERT INTO applications(service_key,environment_id,profile_id,owner_team,enabled,mode,primary_contact,team_email)
                        VALUES (?,?,?,?,?,'MOCK',?,?)
                        """,service,environmentId,profileId,owner,enabled,savedContacts.primaryContact(),savedContacts.teamEmail());
                var result=find(service,environment).orElseThrow();
                audit(actor,"APPLICATION",Long.toString(result.id()),"CREATE",null,applicationAudit(result,savedContacts));
                return result;
            });
        } catch (DuplicateKeyException duplicate) { throw new AlreadyRegistered(); }
    }
    @Override public Optional<Application> findById(long id) {
        return jdbc.query(SELECT+" WHERE a.id=?",this::readApplication,id).stream().findFirst();
    }
    @Override public Ownership ownership(long applicationId) {
        return jdbc.query("""
                SELECT primary_contact,team_email FROM applications WHERE id=?
                """,(rs,row) -> new Ownership(rs.getString(1),rs.getString(2)),applicationId)
                .stream().findFirst().orElseThrow(MissingReference::new);
    }
    private Application readApplication(java.sql.ResultSet rs,int row) throws java.sql.SQLException {
        return new Application(rs.getLong(1),rs.getString(2),rs.getString(3),rs.getString(4),
                rs.getString(5),rs.getBoolean(6),rs.getString(7),rs.getLong(8));
    }
    @Override public Optional<Application> find(String service, String environment) {
        return jdbc.query(SELECT+" WHERE a.service_key=? AND e.environment_key=?",this::readApplication,service,environment).stream().findFirst();
    }
    @Override public Application update(String service, String environment, String profile, String owner, boolean enabled, long revision, String actor, Ownership contacts) {
        return tx.execute(status -> {
            var before=find(service,environment).orElseThrow(MissingReference::new);
            if (before.revision()!=revision) throw new RevisionConflict();
            Long profileId=profileId(profile);
            var previousContacts = ownership(before.id());
            var savedContacts = contacts == null ? previousContacts : contacts;
            int changed=jdbc.update("""
                    UPDATE applications SET profile_id=?,owner_team=?,enabled=?,primary_contact=?,team_email=?,revision=revision+1
                    WHERE id=? AND revision=?
                    """,profileId,owner,enabled,savedContacts.primaryContact(),savedContacts.teamEmail(),before.id(),revision);
            if(changed!=1) throw new RevisionConflict();
            var after=new Application(before.id(),service,environment,profile,owner,enabled,before.mode(),revision+1);
            audit(actor,"APPLICATION",Long.toString(after.id()),"UPDATE",
                    applicationAudit(before,previousContacts),applicationAudit(after,savedContacts));
            return after;
        });
    }
    private com.fasterxml.jackson.databind.JsonNode applicationAudit(Application application, Ownership contacts) {
        var snapshot = json.<com.fasterxml.jackson.databind.node.ObjectNode>valueToTree(application);
        snapshot.put("primaryContactConfigured",contacts.primaryContact() != null);
        snapshot.put("teamEmailConfigured",contacts.teamEmail() != null);
        return snapshot;
    }
    private void audit(String actor,String type,String key,String action,Object before,Object after) {
        try {
            jdbc.update("INSERT INTO configuration_audit(actor_id,resource_type,resource_key,action,safe_before_json,safe_after_json,occurred_at) VALUES (?,?,?,?,?,?,?)",
                    actor,type,key,action,before==null?null:json.writeValueAsString(before),json.writeValueAsString(after),
                    LocalDateTime.ofInstant(clock.instant(),ZoneOffset.UTC));
        } catch (JsonProcessingException failure) { throw new IllegalStateException("Cannot serialize safe registry metadata",failure); }
    }
}
