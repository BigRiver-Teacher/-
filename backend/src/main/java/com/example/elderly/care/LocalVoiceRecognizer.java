package com.example.elderly.care;

import com.example.elderly.common.exception.BusinessException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.Semaphore;

import static com.example.elderly.care.CareAccess.check;

@Component
class LocalVoiceRecognizer {
    private final int port;
    private final ObjectMapper json;
    private final Semaphore available = new Semaphore(2);
    private final HttpClient http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(Duration.ofSeconds(2)).build();

    LocalVoiceRecognizer(@Value("${care.voice-port:0}") int port,ObjectMapper json) {
        this.port = port;
        this.json = json;
    }

    boolean ready() {
        if (port < 1 || port > 65535) return false;
        try {
            return http.send(request("/health").GET().build(),HttpResponse.BodyHandlers.discarding()).statusCode() == 200;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        } catch (java.io.IOException e) {
            return false;
        }
    }

    private HttpRequest.Builder request(String endpoint) {
        return HttpRequest.newBuilder(URI.create("http://127.0.0.1:"+port+endpoint)).timeout(Duration.ofSeconds(6));
    }

    Map<String,Object> recognize(String mode,byte[] audio) {
        check(mode.equals("wake") || mode.equals("speech"),"语音模式无效");
        check(audio.length >= 3200 && audio.length <= 256000 && audio.length % 2 == 0,"录音时长或格式无效");
        if (port < 1 || port > 65535 || !available.tryAcquire())
            throw new BusinessException(503,"本地语音识别暂不可用，请使用手动求助");
        try {
            var response = http.send(request("/"+mode).header("Content-Type","application/octet-stream")
                    .POST(HttpRequest.BodyPublishers.ofByteArray(audio)).build(),HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() == 200)
                return json.readValue(response.body(),new TypeReference<Map<String,Object>>() {});
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (java.io.IOException ignored) {
            // The browser receives a retryable error without network or model internals.
        } finally {
            available.release();
        }
        throw new BusinessException(503,"本地语音识别未返回，请重试或使用手动求助");
    }
}
