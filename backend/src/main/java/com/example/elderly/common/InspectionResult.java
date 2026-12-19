package com.example.elderly.common;

import com.example.elderly.common.exception.BusinessException;
import java.util.Locale;
import java.util.Objects;

public enum InspectionResult {
    PASS("A"), NEED_FIX("B"), FAIL("C"), UNKNOWN("待评估");
    public final String rating;
    InspectionResult(String rating) { this.rating = rating; }

    public static InspectionResult parse(String raw) {
        return switch (Objects.toString(raw, "").trim().toUpperCase(Locale.ROOT)) {
            case "合格", "QUALIFIED", "PASS" -> PASS;
            case "需整改", "NEED_RECTIFY", "NEED_FIX" -> NEED_FIX;
            case "不合格", "UNQUALIFIED", "FAIL" -> FAIL;
            default -> UNKNOWN;
        };
    }

    public static String require(String raw) {
        InspectionResult result = parse(raw);
        if (result == UNKNOWN) throw new BusinessException(400, "检查结果缺失或无法识别");
        return result.name();
    }
}
