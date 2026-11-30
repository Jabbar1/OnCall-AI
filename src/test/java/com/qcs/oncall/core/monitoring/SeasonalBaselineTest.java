package com.qcs.oncall.core.monitoring;

import com.qcs.oncall.core.monitoring.SeasonalBaseline.Window;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import static com.qcs.oncall.core.monitoring.SeasonalBaseline.ErrorClass.*;
import static com.qcs.oncall.core.monitoring.SeasonalBaseline.Reason.*;
import static com.qcs.oncall.core.monitoring.SeasonalBaseline.Status.*;
import static org.junit.jupiter.api.Assertions.*;

class SeasonalBaselineTest {
    private final Instant now = Instant.parse("2026-11-29T08:00:00Z");
    private final SeasonalBaseline baseline = new SeasonalBaseline();

    @Test void distinguishesMissingAndLowTrafficFromAComparableSeason() {
        var history = IntStream.rangeClosed(1, 4).mapToObj(week -> new Window(
                now.minus(7L * week, ChronoUnit.DAYS), 100, 4, 1)).toList();
        assertEquals(MISSING_TELEMETRY, baseline.evaluate(HTTP_5XX, null, history).reason());
        assertEquals(LOW_TRAFFIC, baseline.evaluate(HTTP_5XX, new Window(now, 4, 0, 1), history).reason());
        assertEquals(INSUFFICIENT_HISTORY, baseline.evaluate(HTTP_5XX,
                new Window(now.plus(1, ChronoUnit.HOURS), 100, 4, 10), history).reason());
        assertEquals(INSUFFICIENT_HISTORY, baseline.evaluate(HTTP_5XX,new Window(now,100,4,10),
                List.of(history.getFirst(), history.getFirst(), history.getFirst(), history.getFirst())).reason());
        assertEquals(NORMAL, baseline.evaluate(HTTP_4XX, new Window(now,100,4,10), history).status());
        assertEquals(ELEVATED, baseline.evaluate(HTTP_5XX, new Window(now,100,4,10), history).status());
    }

    @Test void comparesOnlyMatchingLogWindows() {
        var history = IntStream.rangeClosed(1, 4).mapToObj(week ->
                new SeasonalBaseline.LogWindow(now.minus(7L * week, ChronoUnit.DAYS), 2)).toList();
        assertEquals(MISSING_TELEMETRY, baseline.evaluateLogs(null, history).reason());
        assertEquals(INSUFFICIENT_HISTORY, baseline.evaluateLogs(
                new SeasonalBaseline.LogWindow(now.plusSeconds(300), 20), history).reason());
        assertEquals(NORMAL, baseline.evaluateLogs(new SeasonalBaseline.LogWindow(now, 3), history).status());
        assertEquals(ELEVATED, baseline.evaluateLogs(new SeasonalBaseline.LogWindow(now, 8), history).status());
    }
}
