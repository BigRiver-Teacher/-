package com.example.elderly.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.example.elderly.common.exception.BusinessException;
import com.example.elderly.entity.Consult;
import com.example.elderly.entity.Elder;
import com.example.elderly.entity.ElderCaregiver;
import com.example.elderly.entity.ElderFamily;
import com.example.elderly.entity.Expert;
import com.example.elderly.entity.HealthMetric;
import com.example.elderly.entity.ScheduleTask;
import com.example.elderly.mapper.ConsultMapper;
import com.example.elderly.mapper.ElderCaregiverMapper;
import com.example.elderly.mapper.ElderFamilyMapper;
import com.example.elderly.mapper.ElderMapper;
import com.example.elderly.mapper.ExpertMapper;
import com.example.elderly.mapper.HealthMetricMapper;
import com.example.elderly.mapper.ScheduleTaskMapper;
import com.example.elderly.service.ElderPortalService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
@RequiredArgsConstructor
public class ElderPortalServiceImpl implements ElderPortalService {
    private static final DateTimeFormatter TIME_FORMAT = DateTimeFormatter.ofPattern("MM-dd HH:mm");
    private final ElderFamilyMapper elderFamilyMapper;
    private final ElderMapper elderMapper;
    private final HealthMetricMapper healthMetricMapper;
    private final ElderCaregiverMapper elderCaregiverMapper;
    private final ScheduleTaskMapper scheduleTaskMapper;
    private final ConsultMapper consultMapper;
    private final ExpertMapper expertMapper;

    @Override
    public Elder currentElder(Long userId) {
        List<Long> elderIds = elderFamilyMapper.selectElderIdsByFamilyUserId(userId);
        return elderIds.isEmpty() ? null : elderMapper.selectById(elderIds.get(0));
    }

    @Override
    public Map<String, Object> profile(Elder elder) {
        Map<String, Object> data = new HashMap<>();
        data.put("id", elder.getId());
        data.put("name", elder.getName());
        data.put("gender", elder.getGender());
        data.put("age", elder.getAge());
        data.put("idCard", elder.getIdCard());
        data.put("birthDate", elder.getBirthDate() != null ? elder.getBirthDate().toLocalDate().toString() : null);
        data.put("ethnicity", elder.getEthnicity());
        data.put("phone", elder.getPhone());
        data.put("address", elder.getAddress());
        data.put("residenceType", elder.getResidenceType());
        data.put("remark", elder.getRemark());
        List<ElderFamily> families = elderFamilyMapper.selectList(new LambdaQueryWrapper<ElderFamily>()
                .eq(ElderFamily::getElderId, elder.getId()).eq(ElderFamily::getIsDeleted, 0));
        data.put("familyCount", families.size());
        data.put("families", families.stream().map(family -> {
            Map<String, Object> item = new HashMap<>();
            item.put("name", family.getFamilyName());
            item.put("relationship", family.getRelationship());
            item.put("phone", family.getPhone());
            item.put("isEmergency", family.getIsEmergency());
            return item;
        }).toList());
        return data;
    }

    @Override
    public Map<String, Object> health(Elder elder) {
        List<HealthMetric> metrics = healthMetricMapper.selectList(new LambdaQueryWrapper<HealthMetric>()
                .eq(HealthMetric::getElderId, elder.getId())
                .ge(HealthMetric::getMeasureTime, LocalDateTime.now().minusDays(7))
                .orderByAsc(HealthMetric::getMeasureTime));
        Map<String, List<HealthMetric>> grouped = new LinkedHashMap<>();
        for (HealthMetric metric : metrics) {
            grouped.computeIfAbsent(metric.getMetricType(), key -> new ArrayList<>()).add(metric);
        }

        Map<String, Object> latest = new LinkedHashMap<>();
        Map<String, Object> trend = new LinkedHashMap<>();
        if (grouped.containsKey("BLOOD_PRESSURE")) {
            List<HealthMetric> bloodPressure = grouped.get("BLOOD_PRESSURE");
            HealthMetric last = bloodPressure.get(bloodPressure.size() - 1);
            Map<String, Object> value = new HashMap<>();
            value.put("systolic", last.getSystolic());
            value.put("diastolic", last.getDiastolic());
            value.put("unit", "mmHg");
            value.put("time", format(last.getMeasureTime()));
            latest.put("BLOOD_PRESSURE", value);
            List<Map<String, Object>> points = new ArrayList<>();
            for (HealthMetric metric : bloodPressure) {
                Map<String, Object> point = new HashMap<>();
                point.put("time", format(metric.getMeasureTime()));
                point.put("systolic", metric.getSystolic());
                point.put("diastolic", metric.getDiastolic());
                points.add(point);
            }
            trend.put("BLOOD_PRESSURE", points);
        }

        for (String type : new String[]{"HEART_RATE", "BLOOD_SUGAR", "BLOOD_OXYGEN", "TEMPERATURE"}) {
            if (!grouped.containsKey(type)) continue;
            List<HealthMetric> items = grouped.get(type);
            HealthMetric last = items.get(items.size() - 1);
            Map<String, Object> value = new HashMap<>();
            value.put("value", last.getValue());
            value.put("unit", last.getUnit());
            value.put("time", format(last.getMeasureTime()));
            latest.put(type, value);
            List<Map<String, Object>> points = new ArrayList<>();
            for (HealthMetric metric : items) {
                Map<String, Object> point = new HashMap<>();
                point.put("time", format(metric.getMeasureTime()));
                point.put("value", metric.getValue());
                points.add(point);
            }
            trend.put(type, points);
        }
        Map<String, Object> data = new HashMap<>();
        data.put("elderId", elder.getId());
        data.put("elderName", elder.getName());
        data.put("latest", latest);
        data.put("trend", trend);
        return data;
    }

    @Override
    public Map<String, Object> relations(Elder elder) {
        List<ElderCaregiver> caregivers = elderCaregiverMapper.selectList(new LambdaQueryWrapper<ElderCaregiver>()
                .eq(ElderCaregiver::getElderId, elder.getId()).eq(ElderCaregiver::getIsDeleted, 0));
        List<ElderFamily> families = elderFamilyMapper.selectList(new LambdaQueryWrapper<ElderFamily>()
                .eq(ElderFamily::getElderId, elder.getId()).eq(ElderFamily::getIsDeleted, 0));
        Map<String, Object> data = new HashMap<>();
        data.put("caregivers", caregivers.stream().map(caregiver -> {
            Map<String, Object> item = new HashMap<>();
            item.put("name", caregiver.getCaregiverName());
            item.put("serviceType", caregiver.getServiceType());
            item.put("status", caregiver.getStatus());
            return item;
        }).toList());
        data.put("families", families.stream().map(family -> {
            Map<String, Object> item = new HashMap<>();
            item.put("name", family.getFamilyName());
            item.put("relationship", family.getRelationship());
            item.put("phone", family.getPhone());
            item.put("isEmergency", family.getIsEmergency());
            return item;
        }).toList());
        return data;
    }

    @Override
    public Map<String, Object> reminders(Elder elder) {
        List<ScheduleTask> tasks = scheduleTaskMapper.selectList(new LambdaQueryWrapper<ScheduleTask>()
                .eq(ScheduleTask::getElderId, elder.getId())
                .ge(ScheduleTask::getTaskDate, LocalDate.now().atStartOfDay())
                .orderByAsc(ScheduleTask::getTaskDate));
        Map<String, Object> data = new HashMap<>();
        data.put("elderName", elder.getName());
        data.put("tasks", tasks);
        return data;
    }

    @Override
    @Transactional
    public void rate(Elder elder, Long conversationId, Integer rating, String feedback) {
        Consult consult = consultMapper.selectOne(new LambdaQueryWrapper<Consult>()
                .eq(Consult::getConversationId, conversationId).last("LIMIT 1"));
        if (consult == null) {
            throw new BusinessException(404, "未找到关联的咨询记录");
        }
        if (consult.getElderId() != null && !consult.getElderId().equals(elder.getId())) {
            throw new BusinessException(403, "无权评价他人的咨询");
        }
        consult.setRating(rating);
        consult.setFeedback(feedback);
        consult.setStatus("COMPLETED");
        consultMapper.updateById(consult);
    }

    @Override
    public List<Map<String, Object>> experts() {
        return expertMapper.selectList(new LambdaQueryWrapper<Expert>()
                        .isNotNull(Expert::getUserId).orderByAsc(Expert::getName))
                .stream().map(expert -> {
                    Map<String, Object> item = new HashMap<>();
                    item.put("id", expert.getId());
                    item.put("userId", expert.getUserId());
                    item.put("name", expert.getName());
                    item.put("title", expert.getTitle());
                    item.put("specialty", expert.getSpecialty());
                    item.put("institution", expert.getInstitution());
                    return item;
                }).toList();
    }

    private static String format(LocalDateTime time) {
        return time != null ? time.format(TIME_FORMAT) : "";
    }
}
