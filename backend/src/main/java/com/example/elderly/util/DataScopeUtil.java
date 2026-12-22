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
    @Resource private com.example.elderly.mapper.ElderMapper elderMapper;

    /** 仅对已按数据范围筛选的历史记录，在缺少快照姓名时按档案 ID 补充显示。 */
    public <T> void fillMissingNames(List<T> rows, java.util.function.Function<T, Long> elderId,
            java.util.function.Function<T, String> name, java.util.function.BiConsumer<T, String> assign) {
        var missing = rows.stream().filter(row -> elderId.apply(row) != null &&
                !org.springframework.util.StringUtils.hasText(name.apply(row))).toList();
        if (missing.isEmpty()) return;
        var ids = missing.stream().map(elderId).distinct().toList();
        var names = new java.util.HashMap<Long, String>();
        for (var elder : elderMapper.selectBatchIds(ids)) {
            if (Integer.valueOf(0).equals(elder.getDeleted())) names.put(elder.getId(), elder.getName());
        }
        for (T row : missing) assign.accept(row, names.get(elderId.apply(row)));
    }

    /** 新增业务记录只能关联仍在服务范围内的有效档案，姓名以档案为准。 */
    public String requireElderName(Long elderId) {
        if (elderId == null || elderId <= 0) throw new BusinessException(400, "请选择老人档案");
        assertElderAccessible(elderId);
        var elder = elderMapper.selectById(elderId);
        if (elder == null || Integer.valueOf(1).equals(elder.getDeleted())) {
            throw new BusinessException(404, "老人档案不存在或已删除");
        }
        return elder.getName();
    }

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
