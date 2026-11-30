package com.qcs.oncall.core.monitoring;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;

/** Compares error ratios against matching UTC weekday and hour samples. */
public final class SeasonalBaseline {
    public enum ErrorClass { HTTP_4XX, HTTP_5XX }
    public enum Status { NORMAL, ELEVATED, UNKNOWN }
    public enum Reason { EXPECTED, ABOVE_BASELINE, MISSING_TELEMETRY, LOW_TRAFFIC, INSUFFICIENT_HISTORY }

    public record Window(Instant start, long requests, long clientErrors, long serverErrors) {
        public Window {
            Objects.requireNonNull(start);
            if (requests < 0 || clientErrors < 0 || serverErrors < 0 || clientErrors > requests
                    || serverErrors > requests - clientErrors) throw new IllegalArgumentException("Invalid metric counts");
        }

        double ratio(ErrorClass metric) {
            return (double) (metric == ErrorClass.HTTP_4XX ? clientErrors : serverErrors) / requests;
        }
    }

    public record LogWindow(Instant start, long errors) {
        public LogWindow {
            Objects.requireNonNull(start);
            if (errors < 0) throw new IllegalArgumentException("Invalid log count");
        }
    }

    public record LogDecision(Status status, Reason reason, int comparableSamples, Long observedCount, Double baselineCount) {}

    public record Decision(Status status, Reason reason, int comparableSamples, Double observedRatio, Double baselineRatio) {}

    private static final long MIN_REQUESTS = 50;
    private static final int MIN_SAMPLES = 4;
    private static final int MAX_HISTORY = 200;
    private static final Duration LOOKBACK = Duration.ofDays(56);

    public Decision evaluate(ErrorClass metric, Window current, List<Window> history) {
        Objects.requireNonNull(metric);
        if (history.size() > MAX_HISTORY) throw new IllegalArgumentException("Baseline history exceeds limit");
        if (current == null) return unknown(Reason.MISSING_TELEMETRY, 0);
        if (current.requests() < MIN_REQUESTS) return unknown(Reason.LOW_TRAFFIC, 0);
        var season = current.start().atOffset(ZoneOffset.UTC);
        var earliest = current.start().minus(LOOKBACK);
        var hours = new HashSet<Instant>();
        var ratios = new ArrayList<Double>();
        for (var sample : history) {
            var date = sample.start().atOffset(ZoneOffset.UTC);
            if (sample.requests() >= MIN_REQUESTS && !sample.start().isBefore(earliest)
                    && date.truncatedTo(java.time.temporal.ChronoUnit.HOURS)
                           .isBefore(season.truncatedTo(java.time.temporal.ChronoUnit.HOURS))
                    && date.getDayOfWeek() == season.getDayOfWeek() && date.getHour() == season.getHour()
                    && hours.add(date.truncatedTo(java.time.temporal.ChronoUnit.HOURS).toInstant())) {
                ratios.add(sample.ratio(metric));
            }
        }
        if (ratios.size() < MIN_SAMPLES) return unknown(Reason.INSUFFICIENT_HISTORY, ratios.size());
        ratios.sort(Double::compare);
        int middle = ratios.size() / 2;
        double baseline = ratios.size() % 2 == 0 ? (ratios.get(middle - 1) + ratios.get(middle)) / 2 : ratios.get(middle);
        double actual = current.ratio(metric);
        boolean elevated = actual > Math.max(baseline * 2, baseline + 0.02);
        return new Decision(elevated ? Status.ELEVATED : Status.NORMAL,
                elevated ? Reason.ABOVE_BASELINE : Reason.EXPECTED, ratios.size(), actual, baseline);
    }

    public LogDecision evaluateLogs(LogWindow current, List<LogWindow> history) {
        if (history.size() > MAX_HISTORY) throw new IllegalArgumentException("Baseline history exceeds limit");
        if (current == null) return new LogDecision(Status.UNKNOWN, Reason.MISSING_TELEMETRY, 0, null, null);
        var season = current.start().atOffset(ZoneOffset.UTC);
        var earliest = current.start().minus(LOOKBACK);
        var slots = new HashSet<Instant>();
        var counts = new ArrayList<Long>();
        for (var sample : history) {
            var date = sample.start().atOffset(ZoneOffset.UTC);
            if (!sample.start().isBefore(earliest) && sample.start().isBefore(current.start())
                    && date.getDayOfWeek() == season.getDayOfWeek() && date.getHour() == season.getHour()
                    && date.getMinute() == season.getMinute() && slots.add(sample.start().truncatedTo(java.time.temporal.ChronoUnit.MINUTES))) {
                counts.add(sample.errors());
            }
        }
        if (counts.size() < MIN_SAMPLES) {
            return new LogDecision(Status.UNKNOWN, Reason.INSUFFICIENT_HISTORY, counts.size(), current.errors(), null);
        }
        counts.sort(Long::compare);
        int middle = counts.size() / 2;
        double baseline = counts.size() % 2 == 0 ? (counts.get(middle - 1) / 2.0 + counts.get(middle) / 2.0) : counts.get(middle);
        boolean elevated = current.errors() > Math.max(baseline * 2, baseline + 3);
        return new LogDecision(elevated ? Status.ELEVATED : Status.NORMAL, elevated ? Reason.ABOVE_BASELINE : Reason.EXPECTED,
                counts.size(), current.errors(), baseline);
    }

    private static Decision unknown(Reason reason, int samples) {
        return new Decision(Status.UNKNOWN, reason, samples, null, null);
    }
}
