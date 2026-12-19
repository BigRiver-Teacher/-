package com.example.elderly.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.example.elderly.entity.Alert;
import com.example.elderly.entity.Caregiver;
import com.example.elderly.entity.Elder;
import com.example.elderly.entity.ElderCaregiver;
import com.example.elderly.entity.SosRecord;
import com.example.elderly.mapper.AlertMapper;
import com.example.elderly.mapper.CareGiverMapper;
import com.example.elderly.mapper.ElderCaregiverMapper;
import com.example.elderly.mapper.ElderFamilyMapper;
import com.example.elderly.mapper.ElderMapper;
import com.example.elderly.mapper.SosRecordMapper;
import com.example.elderly.service.SosService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Service
@RequiredArgsConstructor
public class SosServiceImpl implements SosService {
    private final ElderFamilyMapper elderFamilyMapper;
    private final ElderMapper elderMapper;
    private final SosRecordMapper sosRecordMapper;
    private final AlertMapper alertMapper;
    private final ElderCaregiverMapper elderCaregiverMapper;
    private final CareGiverMapper caregiverMapper;
    private final NotificationHelper notificationHelper;
    @jakarta.annotation.Resource private com.example.elderly.care.AlarmFlow flow;

    @Override
    public Elder currentElder(Long userId) {
        List<Long> elderIds = elderFamilyMapper.selectElderIdsByFamilyUserId(userId);
        return elderIds.isEmpty() ? null : elderMapper.selectById(elderIds.get(0));
    }

    @Override
    @Transactional
    public Map<String, Object> trigger(Elder elder, Long familyUserId, String location) {
        LocalDateTime now = LocalDateTime.now();
        SosRecord sos = new SosRecord();
        sos.setElderId(elder.getId());
        sos.setElderName(elder.getName());
        sos.setFamilyUserId(familyUserId);
        sos.setSosTime(now);
        sos.setLocation(location);
        sos.setStatus("PENDING");
        sos.setCreateTime(now);
        sos.setIsDeleted(0);
        sosRecordMapper.insert(sos);

        Alert alert = new Alert();
        alert.setElderId(elder.getId());
        alert.setElderName(elder.getName());
        alert.setAlertType("EMERGENCY");
        alert.setLevel("high");
        alert.setDescription("家属通过一键呼叫发起紧急求助");
        alert.setAlertTime(now);
        alert.setLocation(location);
        alert.setStatus("pending");
        alert.setContactPhone(elder.getPhone());
        alert.setEmergencyContact("家属");
        alert.setSuggestedAction("立即联系家属确认情况，安排护工上门查看");
        alert.setRead(0);
        alert.setCreateTime(now);
        alert.setIsDeleted(0);
        alertMapper.insert(alert);

        sos.setRelateAlertCode(String.valueOf(alert.getId()));
        sosRecordMapper.updateById(sos);

        if (flow != null && flow.enabled()) {
            flow.start(alert.getId(),elder.getId(),"SOS",null);
        } else {
        List<ElderCaregiver> relations = elderCaregiverMapper.selectList(new LambdaQueryWrapper<ElderCaregiver>()
                .eq(ElderCaregiver::getElderId, elder.getId())
                .eq(ElderCaregiver::getIsDeleted, 0));
        for (ElderCaregiver relation : relations) {
            if (relation.getCaregiverId() == null) continue;
            Caregiver caregiver = caregiverMapper.selectById(relation.getCaregiverId());
            if (caregiver != null && caregiver.getUserId() != null) {
                notificationHelper.notify(caregiver.getUserId(), "一键呼救告警",
                        elder.getName() + " 发起紧急呼救，请尽快响应", "ALERT", "/caregiver/alert");
            }
        }
        }
        notificationHelper.sms(elder.getName(), elder.getPhone(), "EMERGENCY",
                "【朝夕护行】" + elder.getName() + " 已发起一键呼救，请及时确认老人安全");

        Map<String, Object> result = new HashMap<>();
        result.put("sosId", sos.getId());
        Object publicId = alert.getId() > 9007199254740991L ? alert.getId().toString() : alert.getId();
        result.put("alertId", publicId);
        result.put("alertCode", publicId);
        return result;
    }
}
