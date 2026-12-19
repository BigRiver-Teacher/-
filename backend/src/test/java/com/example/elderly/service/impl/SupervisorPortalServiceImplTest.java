package com.example.elderly.service.impl;

import com.example.elderly.common.exception.BusinessException;
import com.example.elderly.entity.Caregiver;
import com.example.elderly.entity.CaregiverSchedule;
import com.example.elderly.mapper.CareGiverMapper;
import com.example.elderly.mapper.CaregiverScheduleMapper;
import com.example.elderly.mapper.ElderCaregiverMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class SupervisorPortalServiceImplTest {
    @Mock private CareGiverMapper caregiverMapper;
    @Mock private CaregiverScheduleMapper scheduleMapper;
    @Mock private ElderCaregiverMapper elderCaregiverMapper;
    @InjectMocks private SupervisorPortalServiceImpl service;

    @Test
    void rejectsScheduleForCaregiverOutsideSupervisorsCommunity() {
        Caregiver supervisor = caregiver(1L, "社区甲");
        Caregiver caregiver = caregiver(2L, "社区乙");
        CaregiverSchedule request = new CaregiverSchedule();
        request.setCaregiverId(caregiver.getId());
        request.setWorkDate(java.time.LocalDate.of(2026, 12, 17));
        when(caregiverMapper.selectById(caregiver.getId())).thenReturn(caregiver);

        assertThatThrownBy(() -> service.saveSchedule(supervisor, request))
                .isInstanceOf(BusinessException.class).hasMessageContaining("无权给本社区以外的陪护排班");
        verify(scheduleMapper, never()).insert((CaregiverSchedule) org.mockito.ArgumentMatchers.any());
        verify(scheduleMapper, never()).updateById((CaregiverSchedule) org.mockito.ArgumentMatchers.any());
    }

    private static Caregiver caregiver(Long id, String community) {
        Caregiver caregiver = new Caregiver();
        caregiver.setId(id);
        caregiver.setCommunity(community);
        return caregiver;
    }
}
