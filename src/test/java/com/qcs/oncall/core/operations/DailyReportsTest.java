package com.qcs.oncall.core.operations;

import java.time.Duration;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class DailyReportsTest {
    @Test void usesCalendarBoundariesAndRepresentsPartialInput() {
        var reports = new DailyReports();
        var day = reports.window(LocalDate.of(2026,11,1),"America/New_York");
        assertEquals(Duration.ofHours(25),Duration.between(day.start(),day.end()));
        var spring = reports.window(LocalDate.of(2026,3,8),"America/New_York");
        assertEquals(Duration.ofHours(23),Duration.between(spring.start(),spring.end()));
        assertEquals("NO_INPUT",reports.summarize(day,0,0,0,0).status());
        var partial = reports.summarize(day,7,3,1,1);
        assertEquals(2,partial.totals().awaiting());
        assertEquals("PARTIAL",partial.status());
        assertThrows(IllegalArgumentException.class,() -> reports.summarize(day,1,2,0,0));
    }
}
