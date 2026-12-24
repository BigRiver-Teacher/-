package com.example.elderly.service.notice;

import com.example.elderly.dto.preference.PreferenceConfigDTO;
import com.example.elderly.dto.preference.PreferenceConfigDTO.*;
import org.junit.jupiter.api.Test;
import java.time.LocalDateTime;
import java.util.*;
import static org.assertj.core.api.Assertions.assertThat;
import static com.example.elderly.service.notice.NotificationPolicy.*;

class NotificationPolicyTest {
    private final LocalDateTime start = LocalDateTime.of(2026,12,21,22,0);
    private SilentPeriodItem window(String start,String end){
        var item = new SilentPeriodItem();
        item.setStart(start);
        item.setEnd(end);
        return item;
    }
    @Test void quietIntervalsIncludeStartAndExcludeEnd() {
        var night = List.of(window("22:00","06:00"));
        var end = start.plusHours(8);
        assertThat(afterSilence(start.minusSeconds(1),night)).isEqualTo(start.minusSeconds(1));
        assertThat(afterSilence(start,night)).isEqualTo(end);
        assertThat(afterSilence(end.minusSeconds(1),night)).isEqualTo(end);
        assertThat(afterSilence(end,night)).isEqualTo(end);
        assertThat(afterSilence(start,List.of())).isEqualTo(start);
        assertThat(afterSilence(start,List.of(window("05:30","07:00"),night.get(0)))).isEqualTo(end.plusHours(1));
        assertThat(afterSilence(start,List.of(window("06:00","22:00"),night.get(0)))).isNull();
    }
    @Test void urgentOnlyBypassesTimeRules() {
        var cfg = new PreferenceConfigDTO();
        var scene = new SceneItem();
        scene.setName("跌倒告警");
        scene.setEnable(true);
        scene.setDelayMin(15);
        scene.setChannels(List.of("APP","SMS"));
        scene.setSilentMode(true);
        cfg.setScenes(List.of(scene));
        var now=start.minusMinutes(5);
        var urgent=new Event("FALL","urgent","提醒",Map.of());
        assertThat(decide(cfg, urgent,now).due()).isEqualTo(now);
        assertThat(decide(cfg, urgent,now).channels()).containsExactly("app");
        assertThat(decide(cfg,new Event("FALL","important","提醒",Map.of()),now).due()).isEqualTo(start.plusHours(8));
        scene.setEnable(false);
        assertThat(decide(cfg,urgent,now).channels()).isEmpty();
    }
    @Test void limitsRepeatedLongFieldsWithoutSplittingUnicode() {
        var cfg = new PreferenceConfigDTO();
        var template = new TemplateItem();
        template.setScene("回访提醒");
        template.setContent("{内容}".repeat(100));
        cfg.setTemplates(List.of(template));
        var event = new Event("FOLLOW","important","原文",Map.of("内容","🌻".repeat(1000)));
        assertThat(decide(cfg,event,start).content()).isEqualTo("🌻".repeat(7999)+"…");
    }
    @Test void rendersVariablesWithoutRecursivelyExpandingInput() {
        var cfg = new PreferenceConfigDTO();
        var template = new TemplateItem();
        template.setScene("回访提醒");
        template.setContent("{内容} {缺失变量}");
        cfg.setTemplates(List.of(template));
        var event = new Event("FOLLOW","important","原文",Map.of("内容","$1{内容}"));
        assertThat(decide(cfg,event,start).content()).isEqualTo("$1{内容} 未提供");
    }
}
