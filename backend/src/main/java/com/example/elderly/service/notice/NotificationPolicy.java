package com.example.elderly.service.notice;

import com.example.elderly.dto.preference.PreferenceConfigDTO;
import com.example.elderly.dto.preference.PreferenceConfigDTO.*;
import java.time.*;
import java.util.*;
import java.util.regex.Pattern;

/** Pure policy applied once per business event and recipient, before queuing. */
public final class NotificationPolicy {
    private NotificationPolicy() {}
    public record Decision(Set<String> channels, LocalDateTime due, String content) {}
    public record Event(String scene, String level, String content, Map<String,String> variables) {}
    private static final Pattern VARIABLE = Pattern.compile("[{]([^{}]+)[}]");
    private static final Set<String> ALL = Set.of("app","wechat","sms","phone","email");

    public static String scene(String code) {
        return switch (Objects.toString(code, "").trim().toUpperCase(Locale.ROOT)) {
            case "FALL", "跌倒告警", "FALL_DETECT", "FALL_DELECT", "FALL_ALERT" -> "跌倒检测";
            case "SOS", "EMERGENCY", "SOS_CALL", "SOS_CLALL" -> "SOS紧急呼叫";
            case "HEART_RATE_ABNORMAL", "HEART_RATE", "HEART" -> "心率异常";
            case "BP_ABNORMAL", "BLOOD_PRESSURE", "BLOOD" -> "血压异常";
            case "DEVICE_OFFLINE", "OFFLINE" -> "设备离线";
            case "ABNORMAL_GAIT" -> "步态异常";
            case "POOR_SLEEP", "SLEEP" -> "睡眠质量差";
            case "FOLLOW", "FOLLOW_UP" -> "回访提醒";
            default -> Objects.toString(code, "").trim();
        };
    }
    // Legacy preference HIGH was the second level after CRITICAL. Business high is urgent.
    public static String filterLevel(String code) {
        return switch (code.toLowerCase(Locale.ROOT)) {
            case "critical", "urgent" -> "urgent";
            case "high", "medium", "important" -> "important";
            default -> "normal";
        };
    }
    private static <T> List<T> list(List<T> input) { return input == null ? List.of() : input; }
    private static Set<String> codes(List<String> values) {
        var result = new HashSet<String>();
        for (String code : list(values)) if (code != null) result.add(code.toLowerCase(Locale.ROOT));
        return result;
    }
    private static Set<String> defaultChannels(String scene) {
        return switch (scene) {
            case "跌倒检测" -> Set.of("app", "wechat", "sms");
            case "SOS紧急呼叫" -> Set.of("app", "wechat", "sms", "phone");
            case "心率异常", "血压异常" -> Set.of("app", "wechat");
            default -> Set.of("app");
        };
    }
    private static int delay(String scene) {
        return switch (scene) {
            case "心率异常" -> 3;
            case "血压异常" -> 5;
            case "设备离线" -> 10;
            case "睡眠质量差" -> 30;
            default -> 0;
        };
    }
    private static String defaultTemplate(String name) {
        return switch (name) {
            case "跌倒检测" -> "【朝夕护行】{老人姓名}于{时间}在{位置}发生疑似跌倒，请立即确认。{建议措施}";
            case "SOS紧急呼叫" -> "【朝夕护行】{老人姓名}于{时间}在{位置}发起紧急呼叫，请立即响应。";
            case "心率异常" -> "{老人姓名}出现心率异常告警，请核实。{建议措施}";
            case "血压异常" -> "{老人姓名}出现血压异常告警，请核实。{建议措施}";
            case "设备离线" -> "{老人姓名}的设备已离线，请检查。";
            case "睡眠质量差" -> "{老人姓名}出现睡眠异常告警，请核实。";
            case "步态异常" -> "{老人姓名}出现步态异常告警，请核实。";
            default -> null;
        };
    }

    // Bound expanded text for MySQL TEXT, including repeated placeholders and utf8mb4.
    private static String render(String template, Event event) {
        final int limit = 16000;
        if (template == null) return bounded(event.content(), limit);
        var output = new StringBuilder();
        var matcher = VARIABLE.matcher(template);
        int offset = 0;
        while (output.length() <= limit && matcher.find()) {
            output.append(template, offset, matcher.start());
            String value = event.variables().getOrDefault(matcher.group(1), "未提供");
            output.append(value, 0, Math.min(value.length(), limit + 1));
            offset = matcher.end();
        }
        if (output.length() <= limit) output.append(template, offset, template.length());
        return bounded(output.toString(), limit);
    }

    private static String bounded(String output, int limit) {
        if (output.length() <= limit) return output;
        int end = Character.isHighSurrogate(output.charAt(limit-2)) ? limit-2 : limit-1;
        return output.substring(0,end) + "…";
    }

    public static Decision decide(PreferenceConfigDTO cfg, Event event, LocalDateTime now) {
        String name = scene(event.scene());
        var rule = list(cfg.getScenes()).stream().filter(s -> s != null && name.equals(scene(s.getName()))).findFirst();
        if (rule.isPresent() && !Boolean.TRUE.equals(rule.get().getEnable())) return new Decision(Set.of(), now, "");
        var channels = new HashSet<>(rule.map(s -> codes(s.getChannels())).orElseGet(() -> defaultChannels(name)));
        var level = event.level();
        var filter = list(cfg.getLevelFilters()).stream().filter(l -> l != null && l.getCode() != null
                && level.equals(filterLevel(l.getCode()))).findFirst();
        channels.retainAll(filter.map(l -> codes(l.getChannels())).orElseGet(() -> switch (level) {
            case "urgent" -> ALL;
            case "important" -> Set.of("app", "wechat", "sms");
            default -> Set.of("app");
        }));
        if (level.equals("normal")) channels.retainAll(Set.of("app"));
        var enabled = new HashSet<String>();
        if (list(cfg.getChannels()).isEmpty()) enabled.addAll(Set.of("app", "wechat"));
        for (var channel : list(cfg.getChannels())) {
            if (channel != null && channel.getCode() != null && Boolean.TRUE.equals(channel.getEnable()))
                enabled.add(channel.getCode().toLowerCase(Locale.ROOT));
        }
        channels.retainAll(enabled);
        channels.retainAll(ALL);
        var due = now;
        if (!level.equals("urgent")) {
            due = now.plusMinutes(rule.map(SceneItem::getDelayMin).orElseGet(() -> delay(name)));
            if (rule.map(SceneItem::getSilentMode).orElse(Set.of("设备离线", "睡眠质量差").contains(name)))
                due = afterSilence(due, cfg.getSilentPeriods());
        }
        String template = list(cfg.getTemplates()).stream().filter(t -> t != null && name.equals(scene(t.getScene())))
                .map(TemplateItem::getContent).filter(v -> v != null && !v.isBlank()).findFirst().orElseGet(() -> defaultTemplate(name));
        return new Decision(channels, due, render(template, event));
    }

    // Half-open intervals. Combine overlapping/adjacent windows, including overnight ones.
    public static LocalDateTime afterSilence(LocalDateTime due, List<SilentPeriodItem> periods) {
        List<LocalTime[]> windows = new ArrayList<>();
        if (periods == null) {
            windows.add(new LocalTime[]{LocalTime.NOON, LocalTime.of(14,0)});
            windows.add(new LocalTime[]{LocalTime.of(22,0), LocalTime.of(6,0)});
        } else for (var period : periods) {
            try { windows.add(new LocalTime[]{LocalTime.parse(period.getStart()),LocalTime.parse(period.getEnd())}); }
            catch (DateTimeException | NullPointerException ignored) { /* Invalid legacy period */ }
        }
        var next = due;
        for (int i = 0; i <= windows.size(); i++) {
            var previous = next;
            for (var window : windows) {
                var start = window[0];
                var end = window[1];
                var time = next.toLocalTime();
                boolean overnight = start.isAfter(end);
                if (overnight ? !time.isBefore(start) || time.isBefore(end) : !time.isBefore(start) && time.isBefore(end))
                    next = next.toLocalDate().plusDays(overnight && !time.isBefore(start) ? 1 : 0).atTime(end);
            }
            if (previous.equals(next)) return next;
        }
        return null; // No delivery slot exists in the day.
    }
}
