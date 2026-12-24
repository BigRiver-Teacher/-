package com.example.elderly.service.impl;

import com.example.elderly.common.exception.BusinessException;
import com.example.elderly.dto.Expert.ExpertScheduleReviewDTO;
import com.example.elderly.dto.caregiver.CaregiverScheduleReviewDTO;
import com.example.elderly.entity.Caregiver;
import com.example.elderly.entity.CaregiverScheduleApply;
import com.example.elderly.entity.Expert;
import com.example.elderly.entity.ExpertScheduleApply;
import com.example.elderly.entity.User;
import com.example.elderly.mapper.CareGiverMapper;
import com.example.elderly.mapper.CaregiverScheduleApplyMapper;
import com.example.elderly.mapper.ExpertMapper;
import com.example.elderly.mapper.ExpertScheduleApplyMapper;
import com.example.elderly.mapper.UserMapper;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ScheduleApplyServiceImplTest {

    @Test
    void caregiverReviewRejectsAnotherCommunityBeforeUpdatingOrNotifying() {
        CaregiverScheduleApplyMapper applyMapper = mock(CaregiverScheduleApplyMapper.class);
        CareGiverMapper caregiverMapper = mock(CareGiverMapper.class);
        UserMapper userMapper = mock(UserMapper.class);
        NotificationHelper notificationHelper = mock(NotificationHelper.class);
        CaregiverScheduleApplyServiceImpl service = new CaregiverScheduleApplyServiceImpl(
                applyMapper, caregiverMapper, userMapper, notificationHelper);

        Caregiver supervisor = new Caregiver();
        supervisor.setCommunity("社区甲");
        CaregiverScheduleApply application = new CaregiverScheduleApply();
        application.setId(7L);
        application.setCommunity("社区乙");
        when(applyMapper.selectById(7L)).thenReturn(application);
        CaregiverScheduleReviewDTO request = new CaregiverScheduleReviewDTO();
        request.setStatus("APPROVED");

        assertThatThrownBy(() -> service.review(9L, supervisor, 7L, request))
                .isInstanceOf(BusinessException.class).hasMessageContaining("本社区以外");
        verify(applyMapper, never()).updateById((CaregiverScheduleApply) any());
        verify(applyMapper, never()).update(any(CaregiverScheduleApply.class),any());
        verify(notificationHelper, never()).notify(any(), any(), any(), any(), any());
    }

    @Test
    void expertReviewUpdatesDecisionAndNotifiesApplicant() {
        ExpertScheduleApplyMapper applyMapper = mock(ExpertScheduleApplyMapper.class);
        ExpertMapper expertMapper = mock(ExpertMapper.class);
        UserMapper userMapper = mock(UserMapper.class);
        NotificationHelper notificationHelper = mock(NotificationHelper.class);
        ExpertScheduleApplyServiceImpl service = new ExpertScheduleApplyServiceImpl(
                applyMapper, expertMapper, userMapper, notificationHelper);

        ExpertScheduleApply application = new ExpertScheduleApply();
        application.setId(3L);
        application.setExpertId(5L);
        application.setApplyType("LEAVE");
        User reviewer = new User();
        reviewer.setRealName("审核人");
        Expert applicant = new Expert();
        applicant.setUserId(11L);
        when(applyMapper.selectById(3L)).thenReturn(application);
        when(userMapper.selectById(8L)).thenReturn(reviewer);
        when(applyMapper.update(org.mockito.ArgumentMatchers.eq(application),any())).thenReturn(1);
        when(expertMapper.selectById(5L)).thenReturn(applicant);
        ExpertScheduleReviewDTO request = new ExpertScheduleReviewDTO();
        request.setStatus("APPROVED");
        request.setComment("同意");

        service.review(8L, 3L, request);

        assertThat(application.getStatus()).isEqualTo("APPROVED");
        assertThat(application.getReviewerName()).isEqualTo("审核人");
        verify(applyMapper).update(org.mockito.ArgumentMatchers.eq(application),any());
        verify(notificationHelper).notify(11L, "请假审批结果", "您的请假申请已通过", "SYSTEM", "/expert/schedule");
    }
}
