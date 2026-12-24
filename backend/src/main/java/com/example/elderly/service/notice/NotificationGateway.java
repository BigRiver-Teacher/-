package com.example.elderly.service.notice;

import java.time.Duration;

/** Implement as a Spring bean with provider credentials supplied by deployment.
 * Implementations must set HTTP timeouts, forward idempotencyKey and never log payloads.
 * The request id is a provider reference, never a response body or credentials. */
public interface NotificationGateway {
    record Request(String channel, String recipient, String content, String idempotencyKey, Duration timeout) {}
    record Receipt(boolean accepted, String requestId) {}
    boolean supports(String channel);
    Receipt send(Request request) throws Exception;
}
