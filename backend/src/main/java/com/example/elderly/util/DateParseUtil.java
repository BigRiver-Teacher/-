package com.example.elderly.util;

import com.example.elderly.common.exception.BusinessException;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;

/**
 * 查询条件里的日期解析工具。
 *
 * <p>前端 el-date-picker 传的是 {@code yyyy-MM-dd}，历史接口里传过 ISO 时间串，
 * 这里统一兼容，避免一处解析失败直接把筛选变成 400/500。</p>
 */
public final class DateParseUtil {

    private static final DateTimeFormatter SPACE_SECONDS =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final DateTimeFormatter SPACE_MINUTES =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    private DateParseUtil() {
    }

    /**
     * 把查询条件里的日期解析成 {@link LocalDate}。
     *
     * @param text 支持 {@code yyyy-MM-dd}、{@code yyyy-MM-dd HH:mm[:ss]}、ISO-8601
     * @return 解析结果；空白返回 null
     * @throws BusinessException 格式无法识别时返回 400，而不是抛 500
     */
    public static LocalDate parseDate(String text) {
        LocalDateTime dateTime = parseDateTime(text);
        return dateTime == null ? null : dateTime.toLocalDate();
    }

    /**
     * 把查询条件里的日期解析成 {@link LocalDateTime}；纯日期按当天 00:00 处理。
     *
     * @param text 同 {@link #parseDate(String)}
     * @return 解析结果；空白返回 null
     * @throws BusinessException 格式无法识别时返回 400
     */
    public static LocalDateTime parseDateTime(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        String value = text.trim();
        if (value.length() == 10) {
            try {
                return LocalDate.parse(value).atStartOfDay();
            } catch (DateTimeParseException e) {
                throw new BusinessException(400, "日期格式不正确，请使用 yyyy-MM-dd");
            }
        }
        try {
            return LocalDateTime.parse(value.replace(' ', 'T'));
        } catch (DateTimeParseException ignored) {
            // 继续尝试其他宽松格式
        }
        try {
            return LocalDateTime.parse(value, SPACE_SECONDS);
        } catch (DateTimeParseException ignored) {
            // 继续尝试其他宽松格式
        }
        try {
            return LocalDateTime.parse(value, SPACE_MINUTES);
        } catch (DateTimeParseException e) {
            throw new BusinessException(400, "日期格式不正确，请使用 yyyy-MM-dd");
        }
    }
}
