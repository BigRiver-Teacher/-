package com.example.elderly.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.example.elderly.dto.schedule.ScheduleTaskCreateDTO;
import com.example.elderly.dto.schedule.ScheduleTaskProcessDTO;
import com.example.elderly.dto.schedule.ScheduleTaskQueryDTO;
import com.example.elderly.entity.ScheduleTask;
import com.example.elderly.mapper.ScheduleTaskMapper;
import com.example.elderly.service.IScheduleTaskService;
import org.springframework.util.StringUtils;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import com.example.elderly.care.CareAccess;
import java.util.List;
import static com.example.elderly.care.CareAccess.*;

import java.time.LocalDate;
import java.time.LocalDateTime;

@Service
public class ScheduleTaskServiceImpl extends ServiceImpl<ScheduleTaskMapper, ScheduleTask> implements IScheduleTaskService {
    @jakarta.annotation.Resource private CareAccess access;

    private LambdaQueryWrapper<ScheduleTask> scoped() {
        var a = access.actor();
        var w = Wrappers.lambdaQuery(ScheduleTask.class);
        if (!a.admin()) {
            var ids = access.ids(a);
            w.and(q -> q.in(ScheduleTask::getElderId, ids.isEmpty() ? List.of(-1L) : ids)
                    .or(z -> z.isNull(ScheduleTask::getElderId).and(user -> user.eq(ScheduleTask::getHandlerId,a.id())
                            .or().eq(ScheduleTask::getAssignedUserId,a.id()).or().eq(ScheduleTask::getInitiatorId,a.id()))));
            if (a.worker()) w.and(q -> q.isNull(ScheduleTask::getHandlerId).or().eq(ScheduleTask::getHandlerId,a.id())
                    .or().eq(ScheduleTask::getAssignedUserId,a.id()).or().eq(ScheduleTask::getInitiatorId,a.id()));
        }
        return w;
    }

    @Override
    public IPage<ScheduleTask> taskPage(ScheduleTaskQueryDTO dto) {
        return baseMapper.selectPage(new Page<>(dto.getPage(), dto.getSize()), filtered(dto)
                .orderByAsc(ScheduleTask::getTaskDate).orderByAsc(ScheduleTask::getPriority)
                .orderByDesc(ScheduleTask::getId));
    }

    @Override
    public java.util.Map<String, Long> taskStats(ScheduleTaskQueryDTO dto) {
        var open = List.of("pending", "processing");
        return java.util.Map.of(
                "total", count(filtered(dto)),
                "urgent", count(filtered(dto).in(ScheduleTask::getTaskStatus, open).eq(ScheduleTask::getPriority, "urgent")),
                "pending", count(filtered(dto).in(ScheduleTask::getTaskStatus, open)),
                "completed", count(filtered(dto).eq(ScheduleTask::getTaskStatus, "completed")));
    }

    private LambdaQueryWrapper<ScheduleTask> filtered(ScheduleTaskQueryDTO dto) {
        LambdaQueryWrapper<ScheduleTask> wrapper = scoped();
        String start = StringUtils.hasText(dto.getDate()) ? dto.getDate() : dto.getStartDate();
        String end = StringUtils.hasText(dto.getDate()) ? dto.getDate() : dto.getEndDate();
        try {
            if (StringUtils.hasText(start)) wrapper.ge(ScheduleTask::getTaskDate, LocalDate.parse(start).atStartOfDay());
            if (StringUtils.hasText(end)) wrapper.lt(ScheduleTask::getTaskDate, LocalDate.parse(end).plusDays(1).atStartOfDay());
            check(!StringUtils.hasText(start) || !StringUtils.hasText(end) || start.compareTo(end) <= 0, "日期区间无效");
        } catch (java.time.DateTimeException ex) {
            throw new com.example.elderly.common.exception.BusinessException(400, "日期格式应为 yyyy-MM-dd");
        }
        wrapper.eq(dto.getElderId() != null, ScheduleTask::getElderId, dto.getElderId())
                .eq(dto.getHandlerId() != null, ScheduleTask::getHandlerId, dto.getHandlerId());
        wrapper.like(StringUtils.hasText(dto.getElderName()), ScheduleTask::getElderName, dto.getElderName())
                .eq(StringUtils.hasText(dto.getTaskType()), ScheduleTask::getTaskType, dto.getTaskType())
                .eq(StringUtils.hasText(dto.getPriority()), ScheduleTask::getPriority, dto.getPriority())
                .eq(StringUtils.hasText(dto.getTaskStatus()), ScheduleTask::getTaskStatus, dto.getTaskStatus());
        return wrapper;
    }

    @Override
    public Long createTask(ScheduleTaskCreateDTO dto) {
        var a = access.actor();
        if (dto.getElderId()!=null) access.require(a,dto.getElderId());
        access.checkHandler(a,dto.getHandlerId(),dto.getElderId());
        ScheduleTask task = new ScheduleTask();
        task.setInitiatorId(a.id());
        task.setTaskCode("TK" + LocalDate.now().toString().replace("-", "")
                + String.format("%04d", Math.abs(System.nanoTime() % 10000)));
        task.setTaskType(dto.getTaskType());
        task.setElderId(dto.getElderId());
        task.setElderName(dto.getElderName());
        task.setLocation(dto.getLocation());
        task.setPriority(StringUtils.hasText(dto.getPriority()) ? dto.getPriority() : "normal");
        task.setTaskStatus("pending");
        // 事项说明沿用 trigger_reson 字段（历史原因），列表里作为「内容」展示
        task.setTriggerReson(dto.getContent());
        task.setNote(dto.getNote());
        task.setHandler(dto.getHandler());
        task.setHandlerId(dto.getHandlerId()==null && !a.manager() ? Long.valueOf(a.id()) : dto.getHandlerId());
        task.setAssignedUserId(task.getHandlerId());
        task.setTaskDate(StringUtils.hasText(dto.getTaskDate())
                ? LocalDateTime.parse(dto.getTaskDate().replace(' ', 'T'))
                : LocalDateTime.now());
        save(task);
        return task.getId();
    }

    @Override
    public ScheduleTask getTaskDetail(Long id) {
        return getOne(scoped().eq(ScheduleTask::getId,id));
    }

    @Override
    @Transactional
    public Boolean processTask(Long taskId, ScheduleTaskProcessDTO dto) {
        var a = access.actor();
        ScheduleTask task = getOne(scoped().eq(ScheduleTask::getId,taskId).last("FOR UPDATE"));
        if(task==null){
            return false;
        }
        state(task.getBusinessType()==null && !"completed".equalsIgnoreCase(task.getTaskStatus()) && !"cancelled".equalsIgnoreCase(task.getTaskStatus()));
        allow(a.manager() || (task.getHandlerId()!=null ? task.getHandlerId()==a.id() : a.worker() || java.util.Objects.equals(task.getInitiatorId(),a.id())));
        check(dto.getTaskStatus()!=null && List.of("completed","processing","cancelled").contains(dto.getTaskStatus()),"无效任务状态");
        task.setTaskStatus(dto.getTaskStatus());
        task.setHandleResult(dto.getHandleResult());
        if(task.getAssignedUserId()==null)task.setAssignedUserId(task.getHandlerId());
        task.setHandler(a.name());
        task.setHandlerId(a.id());
        task.setNote(dto.getNote());
        if("completed".equals(dto.getTaskStatus())){
            task.setCompleteTime(LocalDateTime.now());
        }
        return updateById(task);
    }
}
