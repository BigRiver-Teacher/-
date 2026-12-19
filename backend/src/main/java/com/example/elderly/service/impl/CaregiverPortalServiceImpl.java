package com.example.elderly.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.example.elderly.entity.Alert;
import com.example.elderly.entity.Caregiver;
import com.example.elderly.entity.CaregiverSchedule;
import com.example.elderly.entity.Elder;
import com.example.elderly.entity.ScheduleTask;
import com.example.elderly.mapper.AlertMapper;
import com.example.elderly.mapper.CareGiverMapper;
import com.example.elderly.mapper.CaregiverScheduleMapper;
import com.example.elderly.mapper.ElderCaregiverMapper;
import com.example.elderly.mapper.ElderMapper;
import com.example.elderly.mapper.ScheduleTaskMapper;
import com.example.elderly.service.CaregiverPortalService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Service
@RequiredArgsConstructor
public class CaregiverPortalServiceImpl implements CaregiverPortalService {
    private final CareGiverMapper caregiverMapper;
    private final ElderCaregiverMapper elderCaregiverMapper;
    private final ScheduleTaskMapper scheduleTaskMapper;
    private final AlertMapper alertMapper;
    private final ElderMapper elderMapper;
    private final CaregiverScheduleMapper caregiverScheduleMapper;

    @Override
    public Caregiver currentCaregiver(Long userId) {
        return caregiverMapper.selectOne(new LambdaQueryWrapper<Caregiver>()
                .eq(Caregiver::getUserId, userId).last("LIMIT 1"));
    }

    @Override
    public List<CaregiverSchedule> schedule(Long caregiverId, LocalDate start, LocalDate end) {
        return caregiverScheduleMapper.selectList(new LambdaQueryWrapper<CaregiverSchedule>()
                .eq(CaregiverSchedule::getCaregiverId, caregiverId)
                .between(CaregiverSchedule::getWorkDate, start, end)
                .orderByAsc(CaregiverSchedule::getWorkDate));
    }

    @Override
    public Map<String, Object> workbench(Long userId, Caregiver caregiver) {
        List<Long> elderIds = elderCaregiverMapper.selectElderIdsByCaregiverUserId(userId);
        Long taskCount = scheduleTaskMapper.selectCount(new LambdaQueryWrapper<ScheduleTask>()
                .eq(ScheduleTask::getHandlerId, userId)
                .and(w -> w.isNull(ScheduleTask::getElderId).or().inSql(ScheduleTask::getElderId,
                    "SELECT elder_id FROM care_active_relation WHERE user_id=" + userId))
                .ge(ScheduleTask::getTaskDate, LocalDate.now().atStartOfDay())
                .lt(ScheduleTask::getTaskDate, LocalDate.now().plusDays(1).atStartOfDay()));
        long alertCount = elderIds.isEmpty() ? 0 : alertMapper.selectCount(new LambdaQueryWrapper<Alert>()
                .in(Alert::getElderId, elderIds).eq(Alert::getStatus, "pending"));
        Map<String, Object> data = new HashMap<>();
        data.put("name", caregiver.getName());
        data.put("position", caregiver.getPosition());
        data.put("elderCount", elderIds.size());
        data.put("taskCount", taskCount);
        data.put("alertCount", alertCount);
        return data;
    }

    @Override
    public List<Elder> elders(Long userId) {
        List<Long> elderIds = elderCaregiverMapper.selectElderIdsByCaregiverUserId(userId);
        return elderIds.isEmpty() ? List.of() : elderMapper.selectBatchIds(elderIds);
    }

    @Override
    public List<ScheduleTask> tasks(Long userId) {
        return scheduleTaskMapper.selectList(new LambdaQueryWrapper<ScheduleTask>()
                .eq(ScheduleTask::getHandlerId, userId)
                .and(w -> w.isNull(ScheduleTask::getElderId).or().inSql(ScheduleTask::getElderId,
                    "SELECT elder_id FROM care_active_relation WHERE user_id=" + userId))
                .ge(ScheduleTask::getTaskDate, LocalDate.now().atStartOfDay())
                .lt(ScheduleTask::getTaskDate, LocalDate.now().plusDays(1).atStartOfDay())
                .orderByAsc(ScheduleTask::getPriority));
    }
}
