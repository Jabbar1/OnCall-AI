package com.qcs.oncall.connectors.mock;

import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class MockGrafanaTypeTest {
    @Test void rejectsLiveEndpointsAndUnapprovedMappings() {
        var type=new MockGrafanaType();
        assertThrows(IllegalArgumentException.class,()->type.validateEndpoint("https://grafana.example.com"));
        assertThrows(IllegalArgumentException.class,()->type.validateMapping(Map.of("dashboardUid","../other")));
        assertThrows(IllegalArgumentException.class,()->type.validateMapping(Map.of("dashboardUid","safe","query","arbitrary")));
        assertDoesNotThrow(()->type.validateEndpoint("mock://grafana"));
        assertDoesNotThrow(()->type.validateMapping(Map.of("dashboardUid","synthetic-dashboard")));
    }
}
