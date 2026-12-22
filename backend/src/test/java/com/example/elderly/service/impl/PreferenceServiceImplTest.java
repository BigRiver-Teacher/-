package com.example.elderly.service.impl;

import com.example.elderly.dto.preference.PreferenceConfigDTO;
import com.example.elderly.entity.PreferenceConfig;
import com.example.elderly.mapper.PreferenceConfigMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PreferenceServiceImplTest {
    @Mock private PreferenceConfigMapper configMapper;
    private PreferenceServiceImpl service;

    @BeforeEach
    void setUp() {
        service = new PreferenceServiceImpl();
        ReflectionTestUtils.setField(service, "audit", org.mockito.Mockito.mock(com.example.elderly.service.AdminAudit.class));
        ReflectionTestUtils.setField(service, "configMapper", configMapper);
    }

    @Test
    void saveConfigCreatesOneCompleteSerializedRecord() {
        PreferenceConfigDTO dto = config();
        when(configMapper.selectOne(any())).thenReturn(null);
        when(configMapper.insert(any(PreferenceConfig.class))).thenReturn(1);

        assertThat(service.saveConfig(dto)).isTrue();

        org.mockito.ArgumentCaptor<PreferenceConfig> captor =
                org.mockito.ArgumentCaptor.forClass(PreferenceConfig.class);
        verify(configMapper).insert(captor.capture());
        PreferenceConfig saved = captor.getValue();
        assertThat(saved.getChannels()).contains("APP", "true");
        assertThat(saved.getLevelFiters()).contains("HIGH", "APP");
        assertThat(saved.getScenes()).contains("FALL", "delayMin", "5");
        assertThat(saved.getSilentPeriods()).contains("22:00", "07:00");
        assertThat(saved.getTemplates()).contains("跌倒");
        assertThat(saved.getReceivers()).contains("老人甲", "13800000000");
    }

    @Test
    void getConfigMapsStoredJsonAndKeepsEachSectionSeparate() {
        PreferenceConfig stored = new PreferenceConfig();
        stored.setChannels("[{\"code\":\"APP\",\"name\":\"App\",\"enable\":true}]");
        stored.setLevelFiters("[{\"code\":\"HIGH\",\"name\":\"高\",\"channels\":[\"APP\"]}]");
        stored.setScenes("[]");
        stored.setSilentPeriods("bad-json");
        stored.setTemplates("null");
        stored.setReceivers("[]");
        when(configMapper.selectOne(any())).thenReturn(stored);

        PreferenceConfigDTO result = service.getConfig();

        assertThat(result.getChannels()).hasSize(1);
        assertThat(result.getChannels().get(0).getCode()).isEqualTo("APP");
        assertThat(result.getLevelFilters()).hasSize(1);
        assertThat(result.getLevelFilters().get(0).getChannels()).containsExactly("APP");
        assertThat(result.getScenes()).isEmpty();
        assertThat(result.getSilentPeriods()).isNull();
        assertThat(result.getTemplates()).isNull();
        assertThat(result.getReceivers()).isEmpty();
    }

    @Test
    void saveConfigUpdatesExistingRecordAndResetRetainsReceivers() {
        PreferenceConfig existing = new PreferenceConfig();
        existing.setId(42L);
        when(configMapper.selectOne(any())).thenReturn(existing);
        when(configMapper.updateById(existing)).thenReturn(1);

        assertThat(service.saveConfig(config())).isTrue();
        verify(configMapper).updateById(existing);

        assertThat(service.resetDefault()).isTrue();
        verify(configMapper,org.mockito.Mockito.times(2)).updateById(existing);
        verify(configMapper,org.mockito.Mockito.never()).delete(any());
        assertThat(existing.getChannels()).isEqualTo("[]");
        assertThat(existing.getLevelFiters()).isEqualTo("[]");
        assertThat(existing.getReceivers()).contains("老人甲", "13800000000");
    }

    private static PreferenceConfigDTO config() {
        PreferenceConfigDTO dto = new PreferenceConfigDTO();
        PreferenceConfigDTO.ChannelItem channel = new PreferenceConfigDTO.ChannelItem();
        channel.setCode("APP");
        channel.setName("App");
        channel.setEnable(true);
        dto.setChannels(List.of(channel));

        PreferenceConfigDTO.LevelFilterItem level = new PreferenceConfigDTO.LevelFilterItem();
        level.setCode("HIGH");
        level.setName("高");
        level.setChannels(List.of("APP"));
        dto.setLevelFilters(List.of(level));

        PreferenceConfigDTO.SceneItem scene = new PreferenceConfigDTO.SceneItem();
        scene.setName("FALL");
        scene.setEnable(true);
        scene.setChannels(List.of("APP"));
        scene.setDelayMin(5);
        scene.setSilentMode(false);
        dto.setScenes(List.of(scene));

        PreferenceConfigDTO.SilentPeriodItem period = new PreferenceConfigDTO.SilentPeriodItem();
        period.setStart("22:00");
        period.setEnd("07:00");
        period.setName("夜间");
        dto.setSilentPeriods(List.of(period));

        PreferenceConfigDTO.TemplateItem template = new PreferenceConfigDTO.TemplateItem();
        template.setScene("FALL");
        template.setContent("发生跌倒");
        dto.setTemplates(List.of(template));

        PreferenceConfigDTO.ReceiverItem receiver = new PreferenceConfigDTO.ReceiverItem();
        receiver.setEnderName("老人甲");
        receiver.setFamilyPhone("13800000000");
        dto.setReceivers(List.of(receiver));
        return dto;
    }
}
