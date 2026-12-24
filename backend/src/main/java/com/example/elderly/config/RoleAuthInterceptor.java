package com.example.elderly.config;

import com.example.elderly.annotation.RequireRole;
import com.example.elderly.care.ResidentPortal;
import com.example.elderly.common.exception.BusinessException;
import com.example.elderly.entity.User;
import com.example.elderly.mapper.UserMapper;
import com.example.elderly.util.LoginUserUtil;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.stereotype.Component;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;

import java.util.Arrays;

/**
 * 角色校验拦截器（阶段1）。
 *
 * <p>读取 Controller 类/方法上的 {@link RequireRole}，按数据库中当前用户的真实角色判断，
 * 不使用 JWT claim。老人本人仅使用独立门户和本人账号资料接口。</p>
 */
@Component
@RequiredArgsConstructor
public class RoleAuthInterceptor implements HandlerInterceptor {

    private final UserMapper userMapper;
    @jakarta.annotation.Resource private com.example.elderly.care.CareSettings settings;

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        if (!(handler instanceof HandlerMethod hm)) {
            return true;
        }
        if ("GET".equals(request.getMethod()) && "/api/health".equals(request.getRequestURI())) {
            return true;
        }
        if(!settings.isEnabled() && hm.getBeanType().getPackageName().equals("com.example.elderly.care")
                && !request.getRequestURI().equals("/api/care/config") && !request.getRequestURI().equals("/api/care/residents")){
            throw new BusinessException(403,"智慧照护功能已暂停，请联系管理员");
        }
        // 方法级注解优先，其次类级注解
        RequireRole ann = AnnotatedElementUtils.findMergedAnnotation(hm.getMethod(), RequireRole.class);
        if (ann == null) {
            ann = AnnotatedElementUtils.findMergedAnnotation(hm.getBeanType(), RequireRole.class);
        }
        Long userId = LoginUserUtil.getUserId();
        User user = userMapper.selectById(userId);
        if (user == null || !"active".equalsIgnoreCase(user.getStatus())) {
            throw new BusinessException(403, "账号不可用，请联系管理员");
        }
        String role = user.getRole();
        if ("resident".equals(role) && !ResidentPortal.class.isAssignableFrom(hm.getBeanType())
                && !("GET".equals(request.getMethod()) && "/api/user/profile".equals(request.getRequestURI()))) {
            throw new BusinessException(403, "请通过老人本人端操作");
        }
        if (ann == null) return true;
        boolean allowed = Arrays.stream(ann.value()).anyMatch(r -> r.equals(role));
        if (!allowed) {
            throw new BusinessException(403, "权限不足，请联系管理员");
        }
        return true;
    }
}
