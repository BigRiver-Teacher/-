package com.example.elderly.service.notice;

import org.junit.jupiter.api.Test;
import java.util.List;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class GatewayDispatcherTest {
    @Test void missingProviderIsNeverSuccess() {
        var dispatcher = new GatewayDispatcher(List.of(),100);
        try {
            assertThat(dispatcher.send("SMS","account","content","key").status()).isEqualTo("SIMULATED");
        } finally { dispatcher.stop(); }
    }
    @Test void handlesProviderReceiptsAndFailureWithoutReturningSensitiveDetails() throws Exception {
        var gateway = mock(NotificationGateway.class);
        when(gateway.supports("SMS")).thenReturn(true);
        var dispatcher = new GatewayDispatcher(List.of(gateway),2000);
        var request = new NotificationGateway.Request("SMS","account","snapshot","same-key",java.time.Duration.ofSeconds(2));
        when(gateway.send(request)).thenReturn(new NotificationGateway.Receipt(true,"ok-1"))
                .thenReturn(new NotificationGateway.Receipt(false,"reject-2"))
                .thenThrow(new IllegalStateException("private response"));
        try {
            var first = dispatcher.send("SMS","account","snapshot","same-key");
            assertThat(first.status()).isEqualTo("SUCCESS");
            assertThat(first.requestId()).isEqualTo("ok-1");
            var second = dispatcher.send("SMS","account","snapshot","same-key");
            assertThat(second.status()).isEqualTo("FAILED");
            assertThat(second.requestId()).isEqualTo("reject-2");
            var last = dispatcher.send("SMS","account","snapshot","same-key");
            assertThat(last.status()).isEqualTo("FAILED");
            assertThat(last.reason()).doesNotContain("private");
        } finally { dispatcher.stop(); }
    }
    @Test void timeoutIsNotAcknowledgement() throws Exception {
        var gateway = mock(NotificationGateway.class);
        when(gateway.supports("SMS")).thenReturn(true);
        when(gateway.send(any())).thenAnswer(call->{Thread.sleep(5000);return null;});
        var dispatcher = new GatewayDispatcher(List.of(gateway),100);
        try {
            var outcome = dispatcher.send("SMS","account","content","key");
            assertThat(outcome.status()).isEqualTo("FAILED");
            assertThat(outcome.reason()).contains("超时");
        } finally { dispatcher.stop(); }
    }
}
