package com.example.elderly.monitoring;

import com.example.elderly.common.PageResult;
import com.example.elderly.common.Result;
import com.example.elderly.vo.PageVO;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.core.MethodParameter;
import org.springframework.http.MediaType;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.http.server.ServletServerHttpRequest;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.servlet.mvc.method.annotation.ResponseBodyAdvice;

import java.lang.reflect.Array;
import java.util.Collection;

@ControllerAdvice
public class ApiMetricsResponseAdvice implements ResponseBodyAdvice<Object> {
    static final String RESULT_COUNT_ATTRIBUTE = ApiMetricsResponseAdvice.class.getName() + ".resultCount";

    @Override
    public boolean supports(MethodParameter returnType, Class<? extends HttpMessageConverter<?>> converterType) {
        return true;
    }

    @Override
    public Object beforeBodyWrite(Object body, MethodParameter returnType, MediaType selectedContentType,
                                  Class<? extends HttpMessageConverter<?>> selectedConverterType,
                                  ServerHttpRequest request, ServerHttpResponse response) {
        if (request instanceof ServletServerHttpRequest servletRequest) {
            HttpServletRequest httpRequest = servletRequest.getServletRequest();
            Object data = body instanceof Result<?> result ? result.getData() : body;
            long count = count(data);
            httpRequest.setAttribute(RESULT_COUNT_ATTRIBUTE, count);
        }
        return body;
    }

    private long count(Object value) {
        if (value == null) return 0;
        if (value instanceof PageResult<?> page) return page.getList() == null ? 0 : page.getList().size();
        if (value instanceof PageVO<?> page) return page.getList() == null ? 0 : page.getList().size();
        if (value instanceof Collection<?> collection) return collection.size();
        if (value.getClass().isArray()) return Array.getLength(value);
        return 0;
    }
}
