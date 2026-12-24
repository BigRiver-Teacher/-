package com.example.elderly.service.impl;

import com.example.elderly.common.exception.BusinessException;
import com.example.elderly.dto.alert.AlertBatchDTO;
import com.example.elderly.dto.alert.AlertCreateDTO;
import com.example.elderly.dto.alert.AlertProcessDTO;
import com.example.elderly.entity.Alert;
import com.example.elderly.mapper.AlertMapper;
import com.example.elderly.util.DataScopeUtil;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.AfterEach;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.mock.web.MockHttpServletRequest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AlertServiceImplTest {
    @Mock private AlertMapper alertMapper;
    @Mock private DataScopeUtil dataScopeUtil;
    private AlertServiceImpl service;

    @BeforeEach
    void setUp() {
        var request = new MockHttpServletRequest();
        request.setAttribute("uid", 35L);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        service = new AlertServiceImpl();
        ReflectionTestUtils.setField(service, "baseMapper", alertMapper);
        ReflectionTestUtils.setField(service, "flow", org.mockito.Mockito.mock(com.example.elderly.care.AlarmFlow.class));
        ReflectionTestUtils.setField(service, "dataScopeUtil", dataScopeUtil);
    }

    @AfterEach
    void clearContext() {
        RequestContextHolder.resetRequestAttributes();
    }

    @Test
    void processAlertChangesStateAndMarksItReadAfterAccessCheck() {
        Alert alert = alert(7L, 11L);
        when(alertMapper.lockForHandling(7L)).thenReturn(alert);
        when(alertMapper.updateById(alert)).thenReturn(1);

        AlertProcessDTO request = new AlertProcessDTO();
        when(alertMapper.operatorName(35L)).thenReturn("值班员");
        request.setHandler("旧客户端的处理过程");
        request.setHandleNote("已联系家属");

        assertThat(service.processAlert(7L, request)).isTrue();
        verify(dataScopeUtil).assertElderAccessible(11L);
        assertThat(alert.getStatus()).isEqualTo("resolved");
        assertThat(alert.getHandler()).isEqualTo("值班员");
        assertThat(alert.getHandlerId()).isEqualTo(35L);
        assertThat(alert.getHandleNote()).isEqualTo("已联系家属");
        assertThat(alert.getHandleTime()).isNotNull();
        assertThat(alert.getRead()).isOne();
        verify(alertMapper).updateById(alert);
    }

    @Test
    void processAlertStopsBeforeUpdateWhenAccessIsDenied() {
        Alert alert = alert(8L, 12L);
        when(alertMapper.lockForHandling(8L)).thenReturn(alert);
        org.mockito.Mockito.doThrow(new BusinessException(403, "无权操作该老人的数据"))
                .when(dataScopeUtil).assertElderAccessible(12L);

        assertThatThrownBy(() -> service.processAlert(8L, new AlertProcessDTO()))
                .isInstanceOf(BusinessException.class).hasMessage("无权操作该老人的数据");
        verify(alertMapper, never()).updateById(any(Alert.class));
    }

    @Test
    void batchIgnoreAppliesReadAndIgnoredStateToEachAccessibleAlert() {
        Alert first = alert(1L, 21L);
        Alert second = alert(2L, 22L);
        when(alertMapper.lockForHandling(1L)).thenReturn(first);
        when(alertMapper.lockForHandling(2L)).thenReturn(second);
        when(alertMapper.updateById(any(Alert.class))).thenReturn(1);
        AlertBatchDTO request = new AlertBatchDTO();
        request.setIds(List.of(1L, 2L));

        assertThat(service.batchIgnore(request)).isTrue();
        assertThat(first.getStatus()).isEqualTo("ignored");
        assertThat(second.getStatus()).isEqualTo("ignored");
        assertThat(first.getRead()).isOne();
        assertThat(second.getRead()).isOne();
        assertThat(second.getHandlerId()).isEqualTo(35L);
        assertThat(second.getHandler()).isEqualTo("账号 #35");
        verify(alertMapper).updateById(first);
        verify(alertMapper).updateById(second);
    }

    @Test
    void createAlertUsesPendingUnreadDefaultsAndSuppliedValues() {
        AlertCreateDTO request = new AlertCreateDTO();
        org.mockito.Mockito.when(dataScopeUtil.requireElderName(31L)).thenReturn("老人甲");
        request.setElderId(31L);
        request.setElderName("老人甲");
        request.setDescription("跌倒");
        when(alertMapper.insert(any(Alert.class))).thenAnswer(invocation -> {
            invocation.<Alert>getArgument(0).setId(99L);
            return 1;
        });

        assertThat(service.createAlert(request)).isEqualTo(99L);
        org.mockito.ArgumentCaptor<Alert> captor = org.mockito.ArgumentCaptor.forClass(Alert.class);
        verify(alertMapper).insert(captor.capture());
        Alert saved = captor.getValue();
        assertThat(saved.getAlertType()).isEqualTo("FALL");
        assertThat(saved.getLevel()).isEqualTo("high");
        assertThat(saved.getStatus()).isEqualTo("pending");
        assertThat(saved.getRead()).isZero();
        assertThat(saved.getAlertTime()).isNotNull();
    }

    private static Alert alert(Long id, Long elderId) {
        Alert alert = new Alert();
        alert.setId(id);
        alert.setElderId(elderId);
        alert.setAlertTime(LocalDateTime.now());
        alert.setStatus("pending");
        alert.setRead(0);
        return alert;
    }
}
