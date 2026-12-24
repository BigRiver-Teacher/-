package com.example.elderly.service.notice;

import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import java.util.concurrent.ConcurrentHashMap;

/** Isolated integration fixture, excluded from the application jar. No network I/O. */
@Component
@Profile("fixture-gateway")
public class FixtureGateway implements NotificationGateway {
    private final ConcurrentHashMap<String, Request> requests = new ConcurrentHashMap<>();
    @Override public boolean supports(String channel) { return "SMS".equals(channel); }
    @Override public Receipt send(Request request) throws InterruptedException {
        if (!request.recipient().equals("13999910001")) return new Receipt(false, "unexpected-destination");
        if (request.content().equals("timeout")) Thread.sleep(5000);
        if (request.content().equals("accept")) return new Receipt(true, "test-accepted");
        var original = requests.putIfAbsent(request.idempotencyKey(), request);
        if (original == null) return new Receipt(false, "fixture-rejected");
        if (!original.equals(request)) return new Receipt(false, "changed-snapshot");
        return new Receipt(true, "fixture-accepted");
    }
}
