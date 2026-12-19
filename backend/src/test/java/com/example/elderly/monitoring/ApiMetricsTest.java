package com.example.elderly.monitoring;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ApiMetricsTest {
    @Test
    void aggregatesCountsErrorsLatencyAndRowsByRouteAndStatus() {
        ApiMetrics metrics = new ApiMetrics();
        metrics.record("GET", "/api/alert/list", 200, 4_000_000, 3);
        metrics.record("GET", "/api/alert/list", 403, 8_000_000, 0);

        var requests = (java.util.Map<String, ?>) metrics.snapshot().get("requests");
        assertEquals(2, requests.size());
        assertTrue(requests.containsKey("GET /api/alert/list 200"));
        assertFalse(metrics.snapshot().toString().contains("token"));
        assertFalse(metrics.snapshot().toString().contains("?"));
    }
}
