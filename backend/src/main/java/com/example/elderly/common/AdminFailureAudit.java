package com.example.elderly.common;

import com.example.elderly.service.AdminAudit;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.MethodParameter;
import org.springframework.http.MediaType;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.http.server.ServletServerHttpRequest;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.HandlerMapping;
import org.springframework.web.servlet.mvc.method.annotation.ResponseBodyAdvice;

import java.util.Map;
import java.util.Set;

/** Service transactions have already rolled back. Record only trusted route metadata and IDs. */
@Slf4j
@RestControllerAdvice
@RequiredArgsConstructor
public class AdminFailureAudit implements ResponseBodyAdvice<Object> {
    private final AdminAudit audit;
    private static final Map<String,String> MODULES = Map.of(
            "device","设备", "caregiver","陪护人员", "expert","专家", "intervention","干预方案",
            "space","空间档案", "community","社区台账", "preference","通知偏好", "push-log","推送日志");

    @Override
    public boolean supports(MethodParameter method, Class<? extends HttpMessageConverter<?>> converter) {
        return true;
    }

    @Override
    public Object beforeBodyWrite(Object body, MethodParameter method, MediaType mediaType,
            Class<? extends HttpMessageConverter<?>> converter, ServerHttpRequest request, ServerHttpResponse response) {
        if (!(body instanceof Result<?> result) || result.getCode() < 400 || !(request instanceof ServletServerHttpRequest http))
            return body;
        var servlet = http.getServletRequest();
        var verb = servlet.getMethod();
        if (!Set.of("PUT", "POST", "DELETE").contains(verb) || servlet.getAttribute("uid") == null) return body;
        String route = String.valueOf(servlet.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE));
        String[] path = route.split("/");
        if (path.length < 3 || !path[1].equals("api") || !MODULES.containsKey(path[2]) || route.startsWith("/api/space/inspection"))
            return body;
        String action = path.length > 3 ? switch (path[3]) {
            case "bind", "unbind", "submit", "start", "pause", "resume", "terminate", "complete", "schedule" -> path[3].toUpperCase(java.util.Locale.ROOT);
            case "review" -> "AUDIT";
            case "record" -> verb.equals("POST") ? "RECORD_ADD" : "RECORD_EDIT";
            case "rest" -> "RESET";
            case "test-push" -> "TEST";
            case "retry", "batch-retry" -> "RETRY";
            default -> verb.equals("DELETE") ? "DELETE" : "UPDATE";
        } : "INSERT";
        var variables = servlet.getAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE);
        String id = variables instanceof Map<?,?> map ? String.valueOf(map.get("id")) : "";
        String content = (id.matches("[0-9]{1,19}") ? "#" + id + " " : "") + verb + " " + route + " 错误码 " + result.getCode();
        try {
            audit.write(Long.valueOf(servlet.getAttribute("uid").toString()), MODULES.get(path[2]), action, content, "FAILED");
        } catch (RuntimeException ignored) {
            log.warn("未能写入管理失败日志，模块 {}，动作 {}", MODULES.get(path[2]), action);
        }
        return body;
    }
}
