package com.example.elderly.monitoring;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.HandlerMapping;

@Component
@RequiredArgsConstructor
public class ApiMetricsInterceptor implements HandlerInterceptor {
    private static final String START_NANOS = ApiMetricsInterceptor.class.getName() + ".start";
    private final ApiMetrics metrics;

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        request.setAttribute(START_NANOS, System.nanoTime());
        return true;
    }

    @Override
    public void afterCompletion(HttpServletRequest request, HttpServletResponse response, Object handler, Exception ex) {
        Object pattern = request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE);
        Object start = request.getAttribute(START_NANOS);
        if (!(pattern instanceof String route) || !(start instanceof Long started)) return;
        Object resultCount = request.getAttribute(ApiMetricsResponseAdvice.RESULT_COUNT_ATTRIBUTE);
        long rows = resultCount instanceof Number number ? number.longValue() : 0;
        metrics.record(request.getMethod(), route, response.getStatus(), System.nanoTime() - started, rows);
    }
}
