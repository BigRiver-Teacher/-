package com.example.elderly.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.example.elderly.common.exception.BusinessException;
import com.example.elderly.entity.Caregiver;
import com.example.elderly.entity.CaregiverSchedule;
import com.example.elderly.entity.ElderCaregiver;
import com.example.elderly.mapper.CareGiverMapper;
import com.example.elderly.mapper.CaregiverScheduleMapper;
import com.example.elderly.mapper.ElderCaregiverMapper;
import com.example.elderly.service.SupervisorPortalService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class SupervisorPortalServiceImpl implements SupervisorPortalService {
    private final CareGiverMapper caregiverMapper;
    private final CaregiverScheduleMapper scheduleMapper;
    private final ElderCaregiverMapper elderCaregiverMapper;

    @Override
    public Caregiver currentCaregiver(Long userId) {
        return caregiverMapper.selectOne(new LambdaQueryWrapper<Caregiver>()
                .eq(Caregiver::getUserId, userId).last("LIMIT 1"));
    }

    @Override
    public List<Map<String, Object>> team(Caregiver supervisor) {
        List<Caregiver> caregivers = caregiverMapper.selectList(new LambdaQueryWrapper<Caregiver>()
                .eq(StringUtils.hasText(supervisor.getCommunity()), Caregiver::getCommunity, supervisor.getCommunity())
                .ne(Caregiver::getId, supervisor.getId())
                .orderByAsc(Caregiver::getName));
        Set<Long> caregiverIds = caregivers.stream().map(Caregiver::getId).collect(Collectors.toSet());
        Map<Long, List<String>> eldersByCaregiver = new java.util.HashMap<>();
        if (!caregiverIds.isEmpty()) {
            eldersByCaregiver = elderCaregiverMapper.selectList(new LambdaQueryWrapper<ElderCaregiver>()
                            .in(ElderCaregiver::getCaregiverId, caregiverIds)
                            .eq(ElderCaregiver::getIsDeleted, 0)).stream()
                    .filter(relation -> StringUtils.hasText(relation.getElderName()))
                    .collect(Collectors.groupingBy(
                            ElderCaregiver::getCaregiverId,
                            Collectors.mapping(ElderCaregiver::getElderName,
                                    Collectors.collectingAndThen(Collectors.toCollection(java.util.LinkedHashSet::new),
                                            ArrayList::new))));
        }
        List<Map<String, Object>> members = new ArrayList<>();
        for (Caregiver caregiver : caregivers) {
            List<String> elderNames = eldersByCaregiver.getOrDefault(caregiver.getId(), List.of());
            Map<String, Object> member = new HashMap<>();
            member.put("id", caregiver.getId());
            member.put("name", caregiver.getName());
            member.put("position", caregiver.getPosition());
            member.put("phone", caregiver.getPhone());
            member.put("elderCount", elderNames.size());
            member.put("elders", elderNames);
            members.add(member);
        }
        return members;
    }

    @Override
    public List<CaregiverSchedule> schedule(Caregiver supervisor, LocalDate start, LocalDate end) {
        return scheduleMapper.selectList(new LambdaQueryWrapper<CaregiverSchedule>()
                .eq(StringUtils.hasText(supervisor.getCommunity()), CaregiverSchedule::getCommunity, supervisor.getCommunity())
                .ge(CaregiverSchedule::getWorkDate, start)
                .le(CaregiverSchedule::getWorkDate, end)
                .eq(CaregiverSchedule::getIsDeleted, 0)
                .orderByAsc(CaregiverSchedule::getWorkDate)
                .orderByAsc(CaregiverSchedule::getCaregiverName));
    }

    @Override
    @Transactional
    public Long saveSchedule(Caregiver supervisor, CaregiverSchedule request) {
        if (request.getCaregiverId() == null || request.getWorkDate() == null) {
            throw new BusinessException(400, "陪护与日期不能为空");
        }
        Caregiver caregiver = caregiverMapper.selectById(request.getCaregiverId());
        if (caregiver == null) {
            throw new BusinessException(404, "陪护不存在");
        }
        SupervisorCommunityRules.requireCommunityAccess(
                supervisor.getCommunity(), caregiver.getCommunity(), "无权给本社区以外的陪护排班");

        CaregiverSchedule existing = scheduleMapper.selectOne(new LambdaQueryWrapper<CaregiverSchedule>()
                .eq(CaregiverSchedule::getCaregiverId, request.getCaregiverId())
                .eq(CaregiverSchedule::getWorkDate, request.getWorkDate())
                .eq(CaregiverSchedule::getIsDeleted, 0)
                .last("LIMIT 1"));
        if (existing != null) {
            existing.setShift(request.getShift());
            existing.setStartTime(request.getStartTime());
            existing.setEndTime(request.getEndTime());
            existing.setNote(request.getNote());
            existing.setUpdateTime(LocalDateTime.now());
            scheduleMapper.updateById(existing);
            return existing.getId();
        }

        request.setId(null);
        request.setCaregiverName(caregiver.getName());
        request.setCommunity(caregiver.getCommunity());
        request.setCreateTime(LocalDateTime.now());
        request.setUpdateTime(LocalDateTime.now());
        request.setIsDeleted(0);
        scheduleMapper.insert(request);
        return request.getId();
    }

    @Override
    @Transactional
    public void deleteSchedule(Caregiver supervisor, Long scheduleId) {
        CaregiverSchedule schedule = scheduleMapper.selectById(scheduleId);
        if (schedule == null) {
            throw new BusinessException(404, "排班不存在");
        }
        SupervisorCommunityRules.requireCommunityAccess(
                supervisor.getCommunity(), schedule.getCommunity(), "无权删除本社区以外的排班");
        schedule.setIsDeleted(1);
        schedule.setUpdateTime(LocalDateTime.now());
        scheduleMapper.updateById(schedule);
    }
}
