package com.example.elderly.service.notice;

import jakarta.annotation.PreDestroy;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.*;

@Service
public class GatewayDispatcher {
    private final List<NotificationGateway> adapters;
    private final Duration timeout;
    private final ExecutorService workers = new ThreadPoolExecutor(0,4,30,TimeUnit.SECONDS,
            new SynchronousQueue<>(), task -> {
                var thread = new Thread(task, "notice-gateway");
                thread.setDaemon(true);
                return thread;
            });
    public GatewayDispatcher(List<NotificationGateway> adapters,
                             @Value("${app.notice.timeout-ms:5000}") long timeoutMs) {
        this.adapters = adapters;
        this.timeout = Duration.ofMillis(Math.max(1, Math.min(30000, timeoutMs)));
    }
    @PreDestroy public void stop() { workers.shutdownNow(); }
    public record Outcome(String status, String reason, String requestId) {}
    public boolean available(String channel) {
        return adapters.stream().anyMatch(g -> g.supports(channel));
    }
    public Outcome send(String channel, String recipient, String body, String key) {
        var provider = adapters.stream().filter(g -> g.supports(channel)).findFirst();
        if (provider.isEmpty()) return new Outcome("SIMULATED", "未配置服务商、凭据及审核模板，未向外部发送", null);
        if (recipient == null || recipient.isBlank() || body == null || body.isBlank())
            return new Outcome("FAILED", "收件人或消息快照缺失", null);
        Future<NotificationGateway.Receipt> task = null;
        try {
            var request = new NotificationGateway.Request(channel, recipient, body, key, timeout);
            task = workers.submit(() -> provider.get().send(request));
            var receipt = task.get(timeout.toMillis(),TimeUnit.MILLISECONDS);
            String id = receipt.requestId();
            if (id != null && !id.matches("[a-zA-Z0-9_.:-]{1,128}")) id = null;
            return receipt.accepted() ? new Outcome("SUCCESS", "服务商已受理", id)
                    : new Outcome("FAILED", "服务商拒绝请求", id);
        } catch (TimeoutException e) {
            return new Outcome("FAILED", "网关超时，受理结果未知", null);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new Outcome("FAILED", "网关调用中断", null);
        } catch (Exception e) {
            return new Outcome("FAILED", "网关调用失败", null);
        } finally {
            if (task != null && !task.isDone()) task.cancel(true);
        }
    }
}
