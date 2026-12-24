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
        if (!"pending".equalsIgnoreCase(alert.getStatus()) && !"processing".equalsIgnoreCase(alert.getStatus()))
            throw new BusinessException(409, "告警状态已发生变化，请刷新后重试");
    }

    @Resource
    private DataScopeUtil dataScopeUtil;

    @Override
    @Transactional
    public void archive(Long id, String reason) {
        if (!StringUtils.hasText(reason) || reason.trim().length() > 300)
            throw new BusinessException(400, "请填写归档原因（最多300字）");
        Alert row = baseMapper.lockForHandling(id);
        if (row == null) throw new BusinessException(404, "告警不存在");
        dataScopeUtil.assertElderAccessible(row.getElderId());
        if (row.getArchivedAt() != null || (row.getWorkflowNode() != null && !"CLOSED".equals(row.getWorkflowNode()))
                || !("resolved".equalsIgnoreCase(row.getStatus()) || "ignored".equalsIgnoreCase(row.getStatus())))
            throw new BusinessException(409, "仅允许归档已处理或已忽略且流程结束的历史告警");
        row.setArchivedBy(LoginUserUtil.getUserId());
        row.setArchivedAt(LocalDateTime.now());
        row.setArchiveReason(reason.trim());
        row.setRead(1);
        if (!updateById(row)) throw new BusinessException(409, "归档失败，请刷新后重试");
    }

    @Override
    public IPage<Alert> pageList(AlertQueryDTO dto) {
        Page<Alert> page = new Page<>(dto.getPage(), dto.getSize());
        LambdaQueryWrapper<Alert> wrapper = new LambdaQueryWrapper<>();
        if (dto.isArchived()) wrapper.isNotNull(Alert::getArchivedAt);
        else wrapper.isNull(Alert::getArchivedAt);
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
        wrapper.orderByDesc(Alert::getAlertTime).orderByDesc(Alert::getId);
        var records = baseMapper.selectPage(page,wrapper);
        dataScopeUtil.fillMissingNames(records.getRecords(), Alert::getElderId, Alert::getElderName, Alert::setElderName);
        return records;
    }

    private void recordHandler(Alert alert) {
        Long actor = LoginUserUtil.getUserId();
        String name = baseMapper.operatorName(actor);
        alert.setHandlerId(actor);
        alert.setHandler(StringUtils.hasText(name) ? name : "账号 #" + actor);
        alert.setHandleTime(LocalDateTime.now());
        alert.setRead(1);
    }

    @Override
    @Transactional
    public boolean processAlert(Long id, AlertProcessDTO dto) {
        Alert alert = baseMapper.lockForHandling(id);
        if(alert==null){
            return false;
        }
        // 归属校验：非管理员只能处置本人服务对象的告警，防止按 ID 越权
        dataScopeUtil.assertElderAccessible(alert.getElderId());
        legacy(alert);
        alert.setStatus(AlertHandleStatusEnum.RESOLVED.getCode());
        recordHandler(alert);
        if (dto.getHandleNote() != null && dto.getHandleNote().length() > 1000)
            throw new BusinessException(400, "处理备注不能超过1000字");
        alert.setHandleNote(dto.getHandleNote());

        return updateById(alert);
    }

    @Override
    @Transactional
    public boolean ignoreAlert(Long id) {
        Alert alert = baseMapper.lockForHandling(id);
        if(alert==null){
            return false;
        }
        // 归属校验：非管理员只能忽略本人服务对象的告警
        dataScopeUtil.assertElderAccessible(alert.getElderId());
        legacy(alert);
        alert.setStatus(AlertHandleStatusEnum.IGNORED.getCode());
        recordHandler(alert);
        return updateById(alert);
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

    private void batch(AlertBatchDTO dto, java.util.function.Predicate<Long> action) {
        if (dto.getIds() == null || dto.getIds().isEmpty() || dto.getIds().stream().anyMatch(java.util.Objects::isNull))
            throw new BusinessException(400, "请选择有效的告警");
        for (Long id : dto.getIds().stream().distinct().sorted().toList()) {
            if (!action.test(id)) throw new BusinessException(409, "告警不存在或更新失败，整批操作已撤销");
        }
    }

    @Override
    @Transactional
    public boolean batchProcess(AlertBatchDTO dto) {
        var request = new AlertProcessDTO();
        request.setHandler(dto.getHandle());
        request.setHandleNote(dto.getHandleNote());
        batch(dto, id -> processAlert(id, request));
        return true;
    }

    @Override
    @Transactional
    public boolean batchIgnore(AlertBatchDTO dto) {
        batch(dto, this::ignoreAlert);
        return true;
    }

    @Override
    @Transactional
    public void batchRead(AlertBatchDTO dto) {
        batch(dto, this::readAlert);
    }

    @Override
    @Transactional
    public Long createAlert(AlertCreateDTO dto) {
        Alert alert = new Alert();
        alert.setElderName(dataScopeUtil.requireElderName(dto.getElderId()));
        alert.setElderId(dto.getElderId());
        String type = StringUtils.hasText(dto.getAlertType()) ? dto.getAlertType().trim().toUpperCase(java.util.Locale.ROOT) : "FALL";
        if (!List.of("FALL", "EMERGENCY", "DEVICE_OFFLINE", "ABNORMAL_GAIT", "HEART_RATE_ABNORMAL", "BP_ABNORMAL", "POOR_SLEEP").contains(type))
            throw new BusinessException(400, "未知告警类型");
        alert.setAlertType(type);
        alert.setBusinessSource("MANUAL");
        alert.setLevel(StringUtils.hasText(dto.getLevel()) ? AlertLevelEnum.require(dto.getLevel()).getCode() : "high");
        alert.setDescription(dto.getDescription());
        alert.setAlertTime(dto.getAlertTime() != null ? dto.getAlertTime() : LocalDateTime.now());
        alert.setLocation(dto.getLocation());
        alert.setContactPhone(dto.getContactPhone());
        alert.setEmergencyContact(dto.getEmergencyContact());
        alert.setSuggestedAction(dto.getSuggestedAction());
        alert.setStatus(AlertHandleStatusEnum.PENDING.getCode());
        alert.setRead(0);
        boolean detection = dto.getDetectionTaskId() != null || dto.getEventId() != null || dto.getDetectionStage() != null;
        boolean suspected = "SUSPECTED".equals(dto.getDetectionStage());
        if (detection) {
            if (dto.getDetectionTaskId() == null || !dto.getDetectionTaskId().matches("[a-zA-Z0-9_-]{1,64}")
                    || dto.getEventId() == null || dto.getEventId() < 0 || dto.getElderId() == null
                    || (dto.getDetectionStage() != null && !suspected && !"CONFIRMED".equals(dto.getDetectionStage()))
                    || (suspected && (!dto.getDetectionTaskId().startsWith("live_") || !"live-camera-suspected".equals(dto.getModelVersion())))
                    || (!suspected && dto.getConfidence() == null)
                    || (dto.getConfidence() != null && (!Double.isFinite(dto.getConfidence()) || dto.getConfidence() < 0 || dto.getConfidence() > 1))
                    || dto.getStartFrame() == null
                    || dto.getEndFrame() == null || dto.getStartFrame() < 0 || dto.getEndFrame() < dto.getStartFrame()
                    || (dto.getVideoId() != null && !dto.getVideoId().matches("[a-zA-Z0-9_.-]{1,255}"))) {
                throw new BusinessException(400, "请检查检测任务、事件、老人及帧范围");
            }
            alert.setBusinessSource("AI");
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
        if ("high".equals(alert.getLevel()) && flow.enabled())
            flow.start(alert.getId(), alert.getElderId(), alert.getBusinessSource(), null);
        else flow.notifyAlert(alert.getId());
        return alert.getId();
    }
}
