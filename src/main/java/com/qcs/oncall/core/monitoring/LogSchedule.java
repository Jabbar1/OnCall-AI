package com.qcs.oncall.core.monitoring;

import java.time.Instant;
import java.util.Set;

public record LogSchedule(int windowMinutes, int lateDelaySeconds, int retryDelaySeconds,
                          int maxRetries, int catchUpWindows) {
    private static final Set<Integer> SUPPORTED_WINDOWS = Set.of(1,2,3,4,5,6,10,12,15);
    public static final LogSchedule DEFAULT = new LogSchedule(5, 0, 30, 2, 6);

    public LogSchedule {
        if (!SUPPORTED_WINDOWS.contains(windowMinutes) || lateDelaySeconds < 0 || lateDelaySeconds > 900
                || retryDelaySeconds < 30 || retryDelaySeconds > 900 || maxRetries < 0 || maxRetries > 5
                || catchUpWindows < 1 || catchUpWindows > 24) {
            throw new IllegalArgumentException("Invalid log checkpoint settings");
        }
    }

    public int windowSeconds() {
        return windowMinutes * 60;
    }

    public Instant due(Instant now, Instant nextWindow) {
        long seconds = windowSeconds();
        var latest = Instant.ofEpochSecond(Math.floorDiv(now.getEpochSecond() - lateDelaySeconds,seconds) * seconds - seconds);
        if (nextWindow == null) return latest;
        if (nextWindow.isAfter(latest)) return null;
        var oldest = latest.minusSeconds(seconds * (catchUpWindows - 1));
        return nextWindow.isBefore(oldest) ? oldest : nextWindow;
    }
}
