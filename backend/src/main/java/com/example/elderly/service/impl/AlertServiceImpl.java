package com.example.elderly.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.example.elderly.common.AlertHandleStatusEnum;
import com.example.elderly.common.AlertLevelEnum;
import com.example.elderly.common.exception.BusinessException;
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
    private com.example.elderly.care.AlarmFlow flow;

    private void legacy(Alert alert) {
        if (alert.getWorkflowNode() != null) throw new BusinessException(409,"请进入告警处置流程");
    }

    @Resource
    private DataScopeUtil dataScopeUtil;

    @Resource
    private com.example.elderly.mapper.ElderMapper elderMapper;

    @Override
    public IPage<Alert> pageList(AlertQueryDTO dto) {
        Page<Alert> page = new Page<>(dto.getPage(), dto.getSize());
        LambdaQueryWrapper<Alert> wrapper = new LambdaQueryWrapper<>();
        if(StringUtils.hasLength(dto.getAlertType())){
            wrapper.eq(Alert::getAlertType,dto.getAlertType().trim().toUpperCase());
        }

        if(StringUtils.hasLength(dto.getLevel())){
            var levels = AlertLevelEnum.require(dto.getLevel()).getAliases();
            wrapper.apply("LOWER(TRIM(level)) IN (" + java.util.stream.IntStream.range(0, levels.size())
                    .mapToObj(i -> "{" + i + "}").collect(java.util.stream.Collectors.joining(",")) + ")", levels.toArray());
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

    @Override
    @Transactional
    public boolean processAlert(Long id, AlertProcessDTO dto) {
        Alert alert = getById(id);
        if(alert==null){
            return false;
        }
        // 归属校验：非管理员只能处置本人服务对象的告警，防止按 ID 越权
        dataScopeUtil.assertElderAccessible(alert.getElderId());
        legacy(alert);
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
        legacy(alert);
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
        dataScopeUtil.assertElderAccessible(alert.getElderId());
        return update(new LambdaUpdateWrapper<Alert>().eq(Alert::getId,id).set(Alert::getRead,1));
    }

    @Override
    @Transactional
    public boolean batchProcess(AlertBatchDTO dto) {
        for (Long aid : dto.getIds()) {
            Alert alert = getById(aid);
            if(alert==null){
                 continue;
            }
            // 归属校验：任一记录越权都会抛 403 并整批回滚（前端只会选中本人范围数据）
            dataScopeUtil.assertElderAccessible(alert.getElderId());
            legacy(alert);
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
            legacy(alert);
            alert.setStatus(AlertHandleStatusEnum.IGNORED.getCode());
            alert.setRead(1);
            updateById(alert);
        }
        return true;
    }

    @Override
    @Transactional
    public Long createAlert(AlertCreateDTO dto) {
        Alert alert = new Alert();
        alert.setElderName(dto.getElderName());
        alert.setElderId(dto.getElderId());
        alert.setAlertType(StringUtils.hasText(dto.getAlertType()) ? dto.getAlertType() : "FALL");
        alert.setLevel(StringUtils.hasText(dto.getLevel()) ? AlertLevelEnum.require(dto.getLevel()).getCode() : "high");
        alert.setDescription(dto.getDescription());
        alert.setAlertTime(dto.getAlertTime() != null ? dto.getAlertTime() : LocalDateTime.now());
        alert.setLocation(dto.getLocation());
        alert.setContactPhone(dto.getContactPhone());
        alert.setEmergencyContact(dto.getEmergencyContact());
        alert.setSuggestedAction(dto.getSuggestedAction());
        alert.setStatus(AlertHandleStatusEnum.PENDING.getCode());
        alert.setRead(0);
        boolean detection = dto.getDetectionTaskId() != null || dto.getEventId() != null;
        if (detection) {
            if (dto.getDetectionTaskId() == null || !dto.getDetectionTaskId().matches("[a-zA-Z0-9_-]{1,64}")
                    || dto.getEventId() == null || dto.getEventId() < 0 || dto.getElderId() == null
                    || dto.getConfidence() == null || !Double.isFinite(dto.getConfidence())
                    || dto.getConfidence() < 0 || dto.getConfidence() > 1 || dto.getStartFrame() == null
                    || dto.getEndFrame() == null || dto.getStartFrame() < 0 || dto.getEndFrame() < dto.getStartFrame()
                    || (dto.getVideoId() != null && !dto.getVideoId().matches("[a-zA-Z0-9_.-]{1,255}"))) {
                throw new BusinessException(400, "请检查检测任务、事件、老人及帧范围");
            }
            var elder = elderMapper.selectById(dto.getElderId());
            if (elder == null) throw new BusinessException(404, "老人不存在");
            alert.setElderName(elder.getName());
            alert.setAlertType("FALL");
            alert.setLevel("high");
            alert.setDetectionTaskId(dto.getDetectionTaskId());
            alert.setEventId(dto.getEventId());
            alert.setConfidence(dto.getConfidence());
            alert.setModelVersion(dto.getModelVersion());
            alert.setVideoId(dto.getVideoId());
            alert.setStartFrame(dto.getStartFrame());
            alert.setEndFrame(dto.getEndFrame());
        }
        try {
            if (!save(alert)) throw new BusinessException(500, "告警写入失败，请重试");
        } catch (org.springframework.dao.DuplicateKeyException ex) {
            if (!detection) throw ex;
            Alert prior = baseMapper.lockEvent(dto.getDetectionTaskId(), dto.getEventId());
            if (prior == null || !dto.getElderId().equals(prior.getElderId()))
                throw new BusinessException(409, "该事件已关联其他记录，请核对");
            return prior.getId();
        }
        if (detection && flow.enabled()) flow.start(alert.getId(),alert.getElderId(),"AI",null);
        return alert.getId();
    }
}
