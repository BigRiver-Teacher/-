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

import java.time.LocalDate;
import java.time.LocalDateTime;

@Service
public class ScheduleTaskServiceImpl extends ServiceImpl<ScheduleTaskMapper, ScheduleTask> implements IScheduleTaskService {
    @Override
    public IPage<ScheduleTask> taskPage(ScheduleTaskQueryDTO dto) {
        Page<ScheduleTask> page = new Page<>(dto.getPage(), dto.getSize());
        LambdaQueryWrapper<ScheduleTask> wrapper = Wrappers.lambdaQuery(ScheduleTask.class);
        if (StringUtils.hasText(dto.getDate())) {
            LocalDate day = LocalDate.parse(dto.getDate());
            wrapper.between(ScheduleTask::getTaskDate, day.atStartOfDay(), day.atTime(23, 59, 59));
        } else if (StringUtils.hasText(dto.getStartDate()) || StringUtils.hasText(dto.getEndDate())) {
            // 周视图：按 startDate ~ endDate 取整段区间（缺一头则按当天补齐）
            LocalDate start = StringUtils.hasText(dto.getStartDate())
                    ? LocalDate.parse(dto.getStartDate())
                    : LocalDate.parse(dto.getEndDate());
            LocalDate end = StringUtils.hasText(dto.getEndDate())
                    ? LocalDate.parse(dto.getEndDate())
                    : LocalDate.parse(dto.getStartDate());
            wrapper.between(ScheduleTask::getTaskDate, start.atStartOfDay(), end.atTime(23, 59, 59));
        }
        wrapper.eq(dto.getElderId() != null, ScheduleTask::getElderId, dto.getElderId())
                .eq(dto.getHandlerId() != null, ScheduleTask::getHandlerId, dto.getHandlerId());
        wrapper.like(StringUtils.hasText(dto.getElderName()), ScheduleTask::getElderName, dto.getElderName())
                .eq(StringUtils.hasText(dto.getTaskType()), ScheduleTask::getTaskType, dto.getTaskType())
                .eq(StringUtils.hasText(dto.getPriority()), ScheduleTask::getPriority, dto.getPriority())
                .eq(StringUtils.hasText(dto.getTaskStatus()), ScheduleTask::getTaskStatus, dto.getTaskStatus())
                .orderByAsc(ScheduleTask::getTaskDate)
                .orderByAsc(ScheduleTask::getPriority)
                .orderByDesc(ScheduleTask::getCreateTime);
        return baseMapper.selectPage(page, wrapper);
    }

    @Override
    public Long createTask(ScheduleTaskCreateDTO dto) {
        ScheduleTask task = new ScheduleTask();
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
        task.setHandlerId(dto.getHandlerId());
        task.setTaskDate(StringUtils.hasText(dto.getTaskDate())
                ? LocalDateTime.parse(dto.getTaskDate().replace(' ', 'T'))
                : LocalDateTime.now());
        save(task);
        return task.getId();
    }

    @Override
    public ScheduleTask getTaskDetail(Long id) {
        return getById(id);
    }

    @Override
    public Boolean processTask(Long taskId, ScheduleTaskProcessDTO dto) {
        ScheduleTask task = getById(taskId);
        if(task==null){
            return false;
        }
        task.setTaskStatus(dto.getTaskStatus());
        task.setHandleResult(dto.getHandleResult());
        task.setHandler(dto.getHandler());
        task.setNote(dto.getNote());
        if("completed".equals(dto.getTaskStatus())){
            task.setCompleteTime(LocalDateTime.now());
        }
        return updateById(task);
    }
}
