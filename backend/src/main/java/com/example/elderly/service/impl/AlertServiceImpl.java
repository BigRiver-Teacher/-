package com.example.elderly.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.example.elderly.common.AlertHandleStatusEnum;
import com.example.elderly.dto.alert.AlertBatchDTO;
import com.example.elderly.dto.alert.AlertProcessDTO;
import com.example.elderly.dto.alert.AlertQueryDTO;
import com.example.elderly.dto.alert.AlertCreateDTO;
import com.example.elderly.entity.Alert;
import com.example.elderly.mapper.AlertMapper;
import com.example.elderly.service.AlertService;
import com.example.elderly.util.DataScopeUtil;
import com.example.elderly.util.DateParseUtil;
import com.example.elderly.util.LoginUserUtil;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Collections;
import java.util.List;
@Service
public class AlertServiceImpl extends ServiceImpl<AlertMapper, Alert> implements AlertService {

    @Resource
    private DataScopeUtil dataScopeUtil;

    @Override
    public IPage<Alert> pageList(AlertQueryDTO dto) {
        Page<Alert> page = new Page<>(dto.getPage(), dto.getSize());
        LambdaQueryWrapper<Alert> wrapper = new LambdaQueryWrapper<>();
        if(StringUtils.hasLength(dto.getAlertType())){
            wrapper.eq(Alert::getAlertType,dto.getAlertType().trim().toUpperCase());
        }

        if(StringUtils.hasLength(dto.getLevel())){
            wrapper.eq(Alert::getLevel,normalizeLevel(dto.getLevel()));
        }
        if(StringUtils.hasLength(dto.getStatus())){
            wrapper.eq(Alert::getStatus,dto.getStatus().trim().toLowerCase());
        }
        if(StringUtils.hasLength(dto.getElderName())){
            // 姓名按模糊匹配：输入「张」应能查到「张建国」
            wrapper.like(Alert::getElderName,dto.getElderName().trim());
        }
        // 日期区间：起止都是「天」的粒度，结束日期要含当天全天
        LocalDate startDate = DateParseUtil.parseDate(dto.getStartDate());
        LocalDate endDate = DateParseUtil.parseDate(dto.getEndDate());
        if (startDate != null) {
            wrapper.ge(Alert::getAlertTime, startDate.atStartOfDay());
        }
        if (endDate != null) {
            wrapper.lt(Alert::getAlertTime, endDate.plusDays(1).atStartOfDay());
        }
        // 数据范围过滤：非管理员仅能访问其服务关系内老人的告警
        List<Long> elderIds = dataScopeUtil.getAccessibleElderIds(LoginUserUtil.getUserId());
        if (elderIds != null) {
            if (elderIds.isEmpty()) {
                wrapper.in(Alert::getElderId, Collections.singletonList(-1L));
            } else {
                wrapper.in(Alert::getElderId, elderIds);
            }
        }
        wrapper.orderByDesc(Alert::getAlertTime);
        return baseMapper.selectPage(page,wrapper);
    }

    /**
     * 兼容前端历史取值：urgent/important/normal 与库内 high/medium/low 不一致，
     * 统一归一化后再比较，避免「选了级别但查不到」。
     */
    private static String normalizeLevel(String level) {
        String value = level.trim().toLowerCase();
        return switch (value) {
            case "urgent", "critical", "high" -> "high";
            case "important", "medium" -> "medium";
            case "normal", "low" -> "low";
            default -> value;
        };
    }

    @Override
    @Transactional
    public boolean processAlert(Long id, AlertProcessDTO dto) {
        Alert alert = getById(id);
        if(alert==null){
            return false;
        }
        // 归属校验：非管理员只能处置本人服务对象的告警，防止按 ID 越权
        dataScopeUtil.assertElderAccessible(alert.getElderId());
        alert.setStatus(AlertHandleStatusEnum.RESOLVED.getCode());
        alert.setHandler(dto.getHandler());
        alert.setHandleNote(dto.getHandleNote());
        alert.setHandleTime(LocalDateTime.now());
        alert.setRead(1);

        return updateById(alert);
    }

    @Override
    @Transactional
    public boolean ignoreAlert(Long id) {
        Alert alert = getById(id);
        if(alert==null){
            return false;
        }
        // 归属校验：非管理员只能忽略本人服务对象的告警
        dataScopeUtil.assertElderAccessible(alert.getElderId());
        alert.setStatus(AlertHandleStatusEnum.IGNORED.getCode());
        alert.setRead(1);
        return updateById( alert);
    }

    @Override
    public boolean readAlert(Long id) {
        Alert alert = getById(id);
        if(alert==null){
            return false;
        }
        // 归属校验：非管理员只能标记本人服务对象的告警为已读
        dataScopeUtil.assertElderAccessible(alert.getElderId());
        alert.setRead(1);
        return updateById( alert);
    }

    @Override
    public boolean batchProcess(AlertBatchDTO dto) {
        for (Long aid : dto.getIds()) {
            Alert alert = getById(aid);
            if(alert==null){
                 continue;
            }
            // 归属校验：任一记录越权都会抛 403 并整批回滚（前端只会选中本人范围数据）
            dataScopeUtil.assertElderAccessible(alert.getElderId());
            alert.setStatus(AlertHandleStatusEnum.RESOLVED.getCode());
            alert.setHandler(dto.getHandle());
            alert.setHandleNote(dto.getHandleNote());
            alert.setHandleTime(LocalDateTime.now());
            alert.setRead(1);
            updateById(alert);
        }
        return true;
    }

    @Override
    @Transactional
    public boolean batchIgnore(AlertBatchDTO dto) {
        for (Long aid : dto.getIds()) {
            Alert alert = getById(aid);
            if(alert==null){
                continue;
            }
            // 归属校验：任一记录越权都会抛 403 并整批回滚
            dataScopeUtil.assertElderAccessible(alert.getElderId());
            alert.setStatus(AlertHandleStatusEnum.IGNORED.getCode());
            alert.setRead(1);
            updateById(alert);
        }
        return true;
    }

    /**
     * 创建告警。
     *
     * 供视频检测等外部能力写入：跌倒属于最高优先级，默认 urgent + pending + 未读；
     * 前端列表的类型筛选用 'FALL'、级别筛选用 urgent/important/normal，
     * 因此这里不使用 AlertTypeEnum 里的历史拼写码。
     */
    @Override
    @Transactional
    public Long createAlert(AlertCreateDTO dto) {
        Alert alert = new Alert();
        alert.setElderName(dto.getElderName());
        alert.setElderId(dto.getElderId());
        alert.setAlertType(StringUtils.hasText(dto.getAlertType()) ? dto.getAlertType() : "FALL");
        alert.setLevel(StringUtils.hasText(dto.getLevel()) ? dto.getLevel() : "urgent");
        alert.setDescription(dto.getDescription());
        alert.setAlertTime(dto.getAlertTime() != null ? dto.getAlertTime() : LocalDateTime.now());
        alert.setLocation(dto.getLocation());
        alert.setContactPhone(dto.getContactPhone());
        alert.setEmergencyContact(dto.getEmergencyContact());
        alert.setSuggestedAction(dto.getSuggestedAction());
        alert.setStatus(AlertHandleStatusEnum.PENDING.getCode());
        alert.setRead(0);
        save(alert);
        return alert.getId();
    }
}
