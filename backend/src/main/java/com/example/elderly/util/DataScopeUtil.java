package com.example.elderly.util;

import com.example.elderly.common.exception.BusinessException;
import com.example.elderly.entity.User;
import com.example.elderly.mapper.ElderCaregiverMapper;
import com.example.elderly.mapper.ElderExpertMapper;
import com.example.elderly.mapper.ElderFamilyMapper;
import com.example.elderly.mapper.UserMapper;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Component;

import java.util.Collections;
import java.util.List;

/**
 * 数据范围过滤工具：根据当前用户角色与服务关系，返回其可访问的老人ID集合。
 * <ul>
 *   <li>返回 null 表示不限制（admin/staff 管理员端全量可见）；</li>
 *   <li>返回集合（可能为空）表示仅能访问集合内的老人。</li>
 * </ul>
 */
@Component
public class DataScopeUtil {

    @Resource
    private UserMapper userMapper;
    @Resource private org.springframework.jdbc.core.JdbcTemplate db;
    @Resource
    private ElderCaregiverMapper elderCaregiverMapper;
    @Resource
    private ElderExpertMapper elderExpertMapper;
    @Resource
    private ElderFamilyMapper elderFamilyMapper;

    /**
     * 获取指定用户可访问的老人ID集合。
     *
     * @param userId 登录用户ID（user.id）
     * @return null=全部可见；否则为可访问的 elder_id 集合（可能为空集合）
     */
    public List<Long> getAccessibleElderIds(Long userId) {
        User user = userMapper.selectById(userId);
        if (user == null) {
            return Collections.emptyList();
        }
        String role = user.getRole();
        // 管理员与员工：不限制
        if (role == null || !"active".equalsIgnoreCase(user.getStatus())) return Collections.emptyList();
        if ("admin".equals(role) || "staff".equals(role)) {
            return null;
        }
        switch (role) {
            case "expert":
                return elderExpertMapper.selectElderIdsByExpertUserId(userId);
            case "supervisor":
                return db.queryForList("SELECT id FROM care_resident WHERE community=? AND community<>''", Long.class,user.getCommunity());
            case "caregiver":
                return elderCaregiverMapper.selectElderIdsByCaregiverUserId(userId);
            case "elder":
                return elderFamilyMapper.selectElderIdsByFamilyUserId(userId);
            default:
                return Collections.emptyList();
        }
    }

    /**
     * 校验当前登录用户是否可操作指定老人，不可操作时直接抛 403。
     * 写操作（处置告警、删除档案等）必须调用，避免「列表过滤了、按 ID 直接改仍可越权」。
     *
     * @param elderId 目标老人ID；为空表示该记录未关联老人，直接放行
     */
    public void assertElderAccessible(Long elderId) {
        if (elderId == null) {
            return;
        }
        List<Long> accessible = getAccessibleElderIds(LoginUserUtil.getUserId());
        if (accessible != null && !accessible.contains(elderId)) {
            throw new BusinessException(403, "无权操作该老人的数据");
        }
    }
}
