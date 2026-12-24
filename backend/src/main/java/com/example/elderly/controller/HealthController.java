package com.example.elderly.controller;

import com.example.elderly.common.Result;
import com.example.elderly.monitoring.ApiMetrics;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/health")
public class HealthController {
    private final ApiMetrics metrics;

    @GetMapping
    public Result<Map<String, String>> health() {
        return Result.success(Map.of("status", "UP"));
    }

    @GetMapping("/metrics")
    public Result<Map<String, Object>> metrics() {
        return Result.success(metrics.snapshot());
    }
}
