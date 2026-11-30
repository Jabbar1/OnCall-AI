package com.qcs.oncall.core.operations;

import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;

public final class DailyReports {
    public record Window(LocalDate day, String zone, Instant start, Instant end) {}
    public record Totals(long received, long complete, long partial, long awaiting, long deadLetter) {}
    public record Report(Window window, String status, Totals totals) {}

    public Window window(LocalDate day, String zoneId) {
        if (day == null || zoneId == null || !ZoneId.getAvailableZoneIds().contains(zoneId)) {
            throw new IllegalArgumentException("A calendar day and IANA time zone are required");
        }
        try {
            var zone = ZoneId.of(zoneId);
            var start = day.atStartOfDay(zone).toInstant();
            var end = day.plusDays(1).atStartOfDay(zone).toInstant();
            if (!start.isBefore(end)) throw new IllegalArgumentException("Calendar day contains no report window");
            return new Window(day,zoneId,start,end);
        } catch (DateTimeException invalid) {
            throw new IllegalArgumentException("Invalid report window");
        }
    }

    public Report summarize(Window window, long received, long complete, long partial, long dead) {
        if (received < 0 || complete < 0 || partial < 0 || dead < 0 || complete > received
                || partial > received-complete || dead > received-complete-partial) {
            throw new IllegalArgumentException("Invalid deterministic report counts");
        }
        var totals = new Totals(received,complete,partial,received-complete-partial-dead,dead);
        return new Report(window,received == 0 ? "NO_INPUT" : partial + totals.awaiting() + dead > 0 ? "PARTIAL" : "COMPLETE",totals);
    }
}
