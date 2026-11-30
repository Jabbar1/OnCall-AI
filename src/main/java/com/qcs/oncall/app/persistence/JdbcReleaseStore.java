package com.qcs.oncall.app.persistence;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.qcs.oncall.api.contract.release.ReleaseEvidence.*;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionOperations;

public final class JdbcReleaseStore implements Store {
    private final JdbcTemplate jdbc;
    private final TransactionOperations transactions;
    private final ObjectMapper json;
    private final Clock clock;

    public JdbcReleaseStore(JdbcTemplate jdbc, TransactionOperations transactions, ObjectMapper json, Clock clock) {
        this.jdbc = jdbc;
        this.transactions = transactions;
        this.json = json;
        this.clock = clock;
    }

    @Override
    public Recorded recordBuild(long application, String client, Build build, String actor) {
        return transactions.execute(status -> {
            try {
                jdbc.update("INSERT INTO release_builds(application_id,client_scope,image_digest,commit_sha,build_id) VALUES (?,?,?,?,?)",
                        application,client,build.digest(),build.commitSha(),build.buildId());
            } catch (DuplicateKeyException duplicate) {
                if (build(application, client, build.digest()).filter(build::equals).isPresent()) return Recorded.DUPLICATE;
                throw new Conflict();
            }
            audit(actor,"RELEASE_BUILD",application + ":" + build.buildId(),java.util.Map.of("clientScope",client,"build",build));
            return Recorded.ACCEPTED;
        });
    }

    @Override
    public Recorded recordSnapshot(long application, String client, Snapshot snapshot, String actor) {
        if (snapshot.observedAt().isAfter(clock.instant().plusSeconds(300))
                || snapshot.observedAt().isBefore(java.time.Instant.parse("2000-01-01T00:00:00Z"))) {
            throw new IllegalArgumentException("Invalid release observation time");
        }
        String tasks = encode(snapshot.runningTasks());
        return transactions.execute(status -> {
            try {
                jdbc.update("""
                        INSERT INTO release_snapshots(application_id,client_scope,observation_id,source,observed_at,running_tasks)
                        VALUES (?,?,?,?,?,?)
                        """, application,client,snapshot.observationId(),snapshot.source().name(),
                        LocalDateTime.ofInstant(snapshot.observedAt(),ZoneOffset.UTC),tasks);
            } catch (DuplicateKeyException duplicate) {
                var stored = jdbc.query("""
                        SELECT observation_id,source,observed_at,running_tasks FROM release_snapshots
                        WHERE application_id=? AND client_scope=? AND observation_id=?
                        """, this::snapshot,application,client,snapshot.observationId()).stream().findFirst();
                if (stored.filter(snapshot::equals).isPresent()) return Recorded.DUPLICATE;
                throw new Conflict();
            }
            audit(actor,"RELEASE_SNAPSHOT",application + ":" + snapshot.observationId(),java.util.Map.of(
                    "applicationId",application,"clientScope",client,"source",snapshot.source(),"observedAt",snapshot.observedAt(),
                    "taskCount", snapshot.runningTasks().size()));
            return Recorded.ACCEPTED;
        });
    }

    @Override
    public List<Snapshot> snapshots(long application, String client, int limit) {
        if (limit < 1 || limit > 25) throw new IllegalArgumentException("Release history limit exceeded");
        return jdbc.query("""
                SELECT r.observation_id,r.source,r.observed_at,r.running_tasks FROM release_snapshots r
                WHERE r.application_id=? AND r.client_scope=?
                  AND NOT EXISTS (
                    SELECT 1 FROM release_snapshots same_time
                    WHERE same_time.application_id=r.application_id AND same_time.client_scope=r.client_scope
                      AND same_time.observed_at=r.observed_at
                      AND ((same_time.source='RECONCILE' AND r.source<>'RECONCILE')
                           OR (same_time.source=r.source AND same_time.id>r.id)))
                ORDER BY r.observed_at DESC LIMIT ?
                """, this::snapshot,application,client,limit);
    }

    @Override
    public Optional<Build> build(long application, String client, String digest) {
        return jdbc.query("SELECT build_id,image_digest,commit_sha FROM release_builds WHERE application_id=? AND client_scope=? AND image_digest=?",
                (rs,row) -> new Build(rs.getString(1),rs.getString(2),rs.getString(3)),application,client,digest)
                .stream().findFirst();
    }

    private Snapshot snapshot(java.sql.ResultSet rs, int row) throws java.sql.SQLException {
        try {
            return new Snapshot(rs.getString(1),Source.valueOf(rs.getString(2)),
                    rs.getObject(3,LocalDateTime.class).toInstant(ZoneOffset.UTC),
                    json.readerForListOf(Task.class).readValue(rs.getString(4)));
        } catch (JsonProcessingException invalid) {
            throw new IllegalStateException("Invalid stored release snapshot");
        }
    }

    private void audit(String actor, String type, String key, Object evidence) {
        jdbc.update("""
                INSERT INTO configuration_audit(actor_id,resource_type,resource_key,action,safe_after_json,occurred_at)
                VALUES (?,?,?,'CREATE',?,?)
                """, actor,type,key,encode(evidence),LocalDateTime.ofInstant(clock.instant(),ZoneOffset.UTC));
    }

    private String encode(Object value) {
        try {
            return json.writeValueAsString(value);
        } catch (JsonProcessingException invalid) {
            throw new IllegalStateException("Cannot encode release evidence");
        }
    }
}
