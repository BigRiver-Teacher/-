package com.example.elderly.service.impl;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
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
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class SosServiceImplTest {

    @Test
    void triggerCreatesLinkedEmergencyAndNotifiesRelatedCaregiversAndFamily() {
        ElderFamilyMapper familyMapper = mock(ElderFamilyMapper.class);
        ElderMapper elderMapper = mock(ElderMapper.class);
        SosRecordMapper sosMapper = mock(SosRecordMapper.class);
        AlertMapper alertMapper = mock(AlertMapper.class);
        ElderCaregiverMapper relationMapper = mock(ElderCaregiverMapper.class);
        CareGiverMapper caregiverMapper = mock(CareGiverMapper.class);
        NotificationHelper notificationHelper = mock(NotificationHelper.class);
        SosServiceImpl service = new SosServiceImpl(
                familyMapper, elderMapper, sosMapper, alertMapper,
                relationMapper, caregiverMapper, notificationHelper);

        Elder elder = new Elder();
        elder.setId(12L);
        elder.setName("老人甲");
        elder.setAddress("南昌市东湖区阳光小区");
        elder.setPhone("13800000000");
        ElderCaregiver relation = new ElderCaregiver();
        relation.setCaregiverId(6L);
        Caregiver caregiver = new Caregiver();
        caregiver.setUserId(26L);
        when(relationMapper.selectList(any(Wrapper.class))).thenReturn(List.of(relation));
        when(caregiverMapper.selectById(6L)).thenReturn(caregiver);
        doAnswer(invocation -> {
            invocation.<SosRecord>getArgument(0).setId(101L);
            return 1;
        }).when(sosMapper).insert(any(SosRecord.class));
        doAnswer(invocation -> {
            invocation.<Alert>getArgument(0).setId(202L);
            return 1;
        }).when(alertMapper).insert(any(Alert.class));

        Map<String, Object> response = service.trigger(elder, 30L, "入口大厅");

        ArgumentCaptor<SosRecord> sosCaptor = ArgumentCaptor.forClass(SosRecord.class);
        ArgumentCaptor<Alert> alertCaptor = ArgumentCaptor.forClass(Alert.class);
        verify(sosMapper).insert(sosCaptor.capture());
        verify(alertMapper).insert(alertCaptor.capture());
        verify(sosMapper).updateById(sosCaptor.getValue());
        assertThat(sosCaptor.getValue().getRelateAlertCode()).isEqualTo("202");
        assertThat(alertCaptor.getValue()).satisfies(alert -> {
            assertThat(alert.getAlertType()).isEqualTo("EMERGENCY");
            assertThat(alert.getLevel()).isEqualTo("high");
            assertThat(alert.getLocation()).isEqualTo("入口大厅");
            assertThat(alert.getStatus()).isEqualTo("pending");
        });
        assertThat(response).containsEntry("sosId", 101L).containsEntry("alertId", 202L).containsEntry("alertCode", 202L);
        verify(notificationHelper).notify(26L, "一键呼救告警", "老人甲 发起紧急呼救，请尽快响应", "ALERT", "/caregiver/alert");
        verify(notificationHelper).sms("老人甲", "13800000000", "EMERGENCY",
                "【朝夕护行】老人甲 已发起一键呼救，请及时确认老人安全");
    }
}
