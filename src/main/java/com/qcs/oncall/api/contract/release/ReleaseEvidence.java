package com.qcs.oncall.api.contract.release;

import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;

public final class ReleaseEvidence {
    public enum Source { EVENTBRIDGE, RECONCILE }

    public record Build(String buildId, String digest, String commitSha) {
        public Build {
            key(buildId);
            requireDigest(digest);
            if (commitSha == null || !commitSha.matches("[a-f0-9]{40}")) {
                throw new IllegalArgumentException("Full immutable commit SHA required");
            }
        }
    }

    public record Task(String taskId, String digest) {
        public Task {
            key(taskId);
            requireDigest(digest);
        }
    }

    public record Snapshot(String observationId, Source source, Instant observedAt, List<Task> runningTasks) {
        public Snapshot {
            key(observationId);
            Objects.requireNonNull(source);
            Objects.requireNonNull(observedAt);
            observedAt = observedAt.truncatedTo(java.time.temporal.ChronoUnit.MICROS);
            if (runningTasks == null || runningTasks.size() > 100) throw new IllegalArgumentException("Task limit exceeded");
            var ids = new HashSet<String>();
            for (var task : runningTasks) {
                if (task == null || !ids.add(task.taskId())) throw new IllegalArgumentException("Duplicate running task");
            }
            runningTasks = runningTasks.stream().sorted(java.util.Comparator.comparing(Task::taskId)).toList();
        }
    }

    public interface Store {
        enum Recorded { ACCEPTED, DUPLICATE }
        Recorded recordBuild(long application, String client, Build build, String actor);
        Recorded recordSnapshot(long application, String client, Snapshot snapshot, String actor);
        /** At most one authoritative snapshot per observed instant, newest first. */
        List<Snapshot> snapshots(long application, String client, int limit);
        java.util.Optional<Build> build(long application, String client, String digest);
        final class Conflict extends RuntimeException {
            public Conflict() { super("Immutable release identity already recorded"); }
        }
    }

    public interface CodeDiff {
        List<Change> compare(String previousSha, String currentSha);
    }

    public record Change(String path, int additions, int deletions) {
        public Change {
            if (path == null || path.length() > 160 || !path.matches("[a-zA-Z0-9_/-]+\\.[a-zA-Z0-9]{1,12}")
                    || path.startsWith("/") || additions < 0 || deletions < 0 || additions > 10_000 || deletions > 10_000) {
                throw new IllegalArgumentException("Invalid source change metadata");
            }
        }
    }

    private static void key(String key) {
        if (key == null || !key.matches("[A-Za-z0-9][A-Za-z0-9._-]{0,127}")) {
            throw new IllegalArgumentException("Invalid release identifier");
        }
    }

    private static void requireDigest(String digest) {
        if (digest == null || !digest.matches("sha256:[a-f0-9]{64}")) {
            throw new IllegalArgumentException("Immutable image digest required");
        }
    }

    private ReleaseEvidence() {}
}
