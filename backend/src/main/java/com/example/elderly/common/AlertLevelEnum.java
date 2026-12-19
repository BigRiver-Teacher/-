package com.example.elderly.common;

import com.example.elderly.common.exception.BusinessException;
import lombok.Getter;
import java.util.*;

@Getter
public enum AlertLevelEnum {
    URGENT("high", "紧急", "红色", "urgent", "critical"),
    IMPORTANT("medium", "重要", "橙色", "important"),
    NORMAL("low", "普通", "蓝色", "normal");

    private final String code, desc, color;
    private final List<String> aliases;

    AlertLevelEnum(String code, String desc, String color, String... old) {
        this.code = code;
        this.desc = desc;
        this.color = color;
        List<String> values = new ArrayList<>(List.of(old));
        values.add(code);
        this.aliases = List.copyOf(values);
    }

    public static Optional<AlertLevelEnum> getByCode(String code) {
        String key = Objects.toString(code, "").trim().toLowerCase(Locale.ROOT);
        return Arrays.stream(values()).filter(e -> e.aliases.contains(key)).findFirst();
    }

    public static AlertLevelEnum require(String code) {
        return getByCode(code).orElseThrow(() -> new BusinessException(400, "未知告警等级"));
    }
}
