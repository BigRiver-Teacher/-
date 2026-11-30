package com.example.elderly.config;

import com.example.elderly.util.DateParseUtil;
import org.springframework.context.annotation.Configuration;
import org.springframework.format.Formatter;
import org.springframework.format.FormatterRegistry;
import org.springframework.lang.NonNull;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/**
 * 查询参数里的日期绑定。
 *
 * <p>问题：跌倒记录、健康备注等查询 DTO 使用 {@link LocalDateTime} 字段，而前端
 * el-date-picker 传的是 {@code yyyy-MM-dd}，Spring 默认转换器不接受纯日期，
 * 参数绑定阶段直接 400，导致这两个页面的日期筛选永远是「格式不正确」。</p>
 *
 * <p>这里给 LocalDateTime 注册一个宽松的 Formatter：纯日期按当天 00:00 处理，
 * 也继续兼容 {@code yyyy-MM-dd HH:mm:ss} 与 ISO-8601。</p>
 */
@Configuration
public class DateBindingConfig implements WebMvcConfigurer {

    @Override
    public void addFormatters(@NonNull FormatterRegistry registry) {
        registry.addFormatterForFieldType(LocalDateTime.class, new Formatter<LocalDateTime>() {
            @Override
            @NonNull
            public LocalDateTime parse(@NonNull String text, @NonNull Locale locale) {
                return DateParseUtil.parseDateTime(text);
            }

            @Override
            @NonNull
            public String print(@NonNull LocalDateTime object, @NonNull Locale locale) {
                return object.format(DateTimeFormatter.ISO_LOCAL_DATE_TIME);
            }
        });
    }
}
