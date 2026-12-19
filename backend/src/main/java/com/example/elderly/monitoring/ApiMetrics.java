package com.example.elderly.monitoring;

import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.LongAdder;

/** In-memory request aggregates. Labels use controller route templates, never raw URLs. */
@Component
public class ApiMetrics {
    private final Map<String, Aggregate> aggregates = new ConcurrentHashMap<>();

    public void record(String method, String route, int status, long durationNanos, long resultCount) {
        String key = method + " " + route + " " + status;
        aggregates.computeIfAbsent(key, ignored -> new Aggregate()).record(durationNanos, resultCount, status);
    }

    public Map<String, Object> snapshot() {
        Map<String, Object> result = new java.util.TreeMap<>();
        aggregates.forEach((key, value) -> result.put(key, value.snapshot()));
        return Map.of("requests", result);
    }

    private static final class Aggregate {
        private final LongAdder count = new LongAdder();
        private final LongAdder durationNanos = new LongAdder();
        private final LongAdder resultCount = new LongAdder();
        private final LongAdder errors = new LongAdder();

        void record(long nanos, long rows, int status) {
            count.increment();
            durationNanos.add(Math.max(0, nanos));
            resultCount.add(Math.max(0, rows));
            if (status >= 400) errors.increment();
        }

        Map<String, Long> snapshot() {
            long requests = count.sum();
            return Map.of(
                    "requests", requests,
                    "errors", errors.sum(),
                    "durationTotalMs", durationNanos.sum() / 1_000_000,
                    "durationAverageMs", requests == 0 ? 0 : durationNanos.sum() / requests / 1_000_000,
                    "resultCount", resultCount.sum());
        }
    }
}
