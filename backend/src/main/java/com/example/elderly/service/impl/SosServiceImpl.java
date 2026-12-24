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
        return create(elder, familyUserId, location, "SOS");
    }

    @Override
    @Transactional
    public Map<String, Object> triggerResident(Elder elder) {
        return createResident(elder,"RESIDENT_SOS");
    }

    @Override
    @Transactional
    public Map<String, Object> triggerResidentVoice(Elder elder) {
        return createResident(elder,"RESIDENT_VOICE");
    }

    private Map<String, Object> createResident(Elder elder,String source) {
        if (flow == null || !flow.enabled()) {
            throw new com.example.elderly.common.exception.BusinessException(503, "求助服务暂不可用");
        }
        return create(elder, null, elder.getAddress(), source);
    }

    private Map<String, Object> create(Elder elder, Long familyUserId, String location, String source) {
        boolean resident = !"SOS".equals(source);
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
        alert.setDescription("RESIDENT_VOICE".equals(source) ? "老人语音发起紧急求助，需人工核实" : resident ? "老人本人发起紧急求助" : "家属通过一键呼叫发起紧急求助");
        alert.setAlertTime(now);
        alert.setLocation(location);
        alert.setStatus("pending");
        alert.setContactPhone(elder.getPhone());
        alert.setEmergencyContact(resident ? "老人本人" : "家属");
        alert.setSuggestedAction(resident ? "立即联系老人核实情况，安排上门协助" : "立即联系家属确认情况，安排护工上门查看");
        alert.setRead(0);
        alert.setCreateTime(now);
        alert.setIsDeleted(0);
        alertMapper.insert(alert);

        sos.setRelateAlertCode(String.valueOf(alert.getId()));
        sosRecordMapper.updateById(sos);

        if (flow != null && flow.enabled()) {
            flow.start(alert.getId(),elder.getId(),source,null);
        } else {
        List<ElderCaregiver> relations = elderCaregiverMapper.selectList(new LambdaQueryWrapper<ElderCaregiver>()
                .eq(ElderCaregiver::getElderId, elder.getId())
                .eq(ElderCaregiver::getIsDeleted, 0));
        for (ElderCaregiver relation : relations) {
            if (relation.getCaregiverId() == null) continue;
            Caregiver caregiver = caregiverMapper.selectById(relation.getCaregiverId());
            if (caregiver != null && caregiver.getUserId() != null) {
                notificationHelper.sos(caregiver.getUserId(), alert.getId());
            }
        }
        }
        // 仅向业务已授权的账号投递，不能把老人本人的号码用作家属号码。

        Map<String, Object> result = new HashMap<>();
        result.put("sosId", sos.getId());
        Object publicId = alert.getId() > 9007199254740991L ? alert.getId().toString() : alert.getId();
        result.put("alertId", publicId);
        result.put("alertCode", publicId);
        return result;
    }
}
