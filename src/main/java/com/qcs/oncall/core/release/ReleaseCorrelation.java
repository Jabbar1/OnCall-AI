package com.qcs.oncall.core.release;

import com.qcs.oncall.api.contract.release.ReleaseEvidence.*;
import java.util.List;

public final class ReleaseCorrelation {
    public enum Status { NO_OBSERVATION, NO_RUNNING_TASKS, UNKNOWN_DIGEST, MIXED_VERSIONS, IDENTIFIED }
    public enum Delta { BASELINE_MISSING, CURRENT_UNVERIFIED, SAME_COMMIT, SYNTHETIC_DIFF, DIFF_UNAVAILABLE }
    public record Version(String digest, String commitSha, long taskCount) {}
    public record Deployment(Snapshot observation, Status status, List<Version> versions) {}
    public record Result(Deployment current, Deployment previous, java.time.Instant effectiveSince, Delta comparison, List<Change> changes) {}

    private static final int MAX_HISTORY = 25;
    private static final int MAX_CHANGES = 30;
    private final Store store;
    private final CodeDiff diffs;

    public ReleaseCorrelation(Store store, CodeDiff diffs) {
        this.store = store;
        this.diffs = diffs;
    }

    public Result current(long app, String client, boolean includeDiff) {
        var history = store.snapshots(app, client, MAX_HISTORY);
        if (history.isEmpty()) return new Result(new Deployment(null, Status.NO_OBSERVATION, List.of()), null, null,
                Delta.CURRENT_UNVERIFIED, List.of());
        var current = deployment(app, client, history.getFirst());
        var digests = digests(current.observation());
        int start = 0;
        while (start + 1 < history.size() && digests(history.get(start + 1)).equals(digests)) start++;
        var previous = start + 1 < history.size() ? deployment(app, client, history.get(start + 1)) : null;
        var since = previous == null && history.size() == MAX_HISTORY ? null : history.get(start).observedAt();
        if (current.status() != Status.IDENTIFIED) return new Result(current, previous, since, Delta.CURRENT_UNVERIFIED, List.of());
        if (previous == null || previous.status() != Status.IDENTIFIED) {
            return new Result(current, previous, since, Delta.BASELINE_MISSING, List.of());
        }
        String from = previous.versions().getFirst().commitSha();
        String to = current.versions().getFirst().commitSha();
        if (from.equals(to)) return new Result(current, previous, since, Delta.SAME_COMMIT, List.of());
        if (!includeDiff) return new Result(current, previous, since, Delta.DIFF_UNAVAILABLE, List.of());
        try {
            var changes = diffs.compare(from, to);
            if (changes == null || changes.size() > MAX_CHANGES) {
                return new Result(current, previous, since, Delta.DIFF_UNAVAILABLE, List.of());
            }
            return new Result(current, previous, since, Delta.SYNTHETIC_DIFF, List.copyOf(changes));
        } catch (RuntimeException unavailable) {
            return new Result(current, previous, since, Delta.DIFF_UNAVAILABLE, List.of());
        }
    }

    private Deployment deployment(long app, String client, Snapshot observation) {
        var versions = digests(observation).stream().sorted().map(digest -> new Version(digest,
                store.build(app, client, digest).map(Build::commitSha).orElse(null),
                observation.runningTasks().stream().filter(task -> task.digest().equals(digest)).count())).toList();
        Status status = versions.isEmpty() ? Status.NO_RUNNING_TASKS : versions.size() > 1 ? Status.MIXED_VERSIONS
                : versions.getFirst().commitSha() == null ? Status.UNKNOWN_DIGEST : Status.IDENTIFIED;
        return new Deployment(observation, status, versions);
    }

    private static java.util.Set<String> digests(Snapshot observation) {
        return observation.runningTasks().stream().map(Task::digest).collect(java.util.stream.Collectors.toUnmodifiableSet());
    }
}
