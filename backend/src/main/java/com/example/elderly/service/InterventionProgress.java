package com.example.elderly.service;

import com.example.elderly.common.exception.BusinessException;
import com.example.elderly.entity.Intervention;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.Locale;
import java.util.regex.Pattern;
import static com.example.elderly.care.CareAccess.check;

/** All record writes and state changes serialize on the parent row. */
@Service
@RequiredArgsConstructor
public class InterventionProgress {
    private final JdbcTemplate db;
    private static final Pattern FREQUENCY = Pattern.compile("每(日|天|周|月)([1-9][0-9]?)次");

    // Dates are inclusive. Paused calendar days are removed from the end of the effective period.
    public static int planned(String frequency, LocalDate start, LocalDate end, int pausedDays) {
        check(start != null && end != null && !end.isBefore(start), "计划结束日期不能早于开始日期");
        long days = Math.max(0, ChronoUnit.DAYS.between(start, end) + 1 - pausedDays);
        String normalized = switch (frequency.trim().toUpperCase(Locale.ROOT)) {
            case "DAILY", "每日", "每天" -> "每日1次";
            case "THREE_TIMES_WEEKLY", "每周三次" -> "每周3次";
            case "TWICE_WEEKLY", "每周两次", "每周二次" -> "每周2次";
            case "WEEKLY", "每周一次" -> "每周1次";
            case "MONTHLY", "每月一次" -> "每月1次";
            default -> frequency.trim();
        };
        var match = FREQUENCY.matcher(normalized);
        check(match.matches(), "请选择每日、每周或每月的执行次数，例如每周4次");
        int times = Integer.parseInt(match.group(2));
        if (days == 0) return 0;
        return Math.toIntExact(switch (match.group(1)) {
            case "周" -> (days * times + 6) / 7;
            case "月" -> (ChronoUnit.MONTHS.between(start.withDayOfMonth(1), start.plusDays(days - 1).withDayOfMonth(1)) + 1) * times;
            default -> days * times;
        });
    }

    public static int pausedDays(LocalDate start, LocalDate end, LocalDate pause, LocalDate resume) {
        LocalDate from = pause.isBefore(start) ? start : pause;
        LocalDate until = resume.isAfter(end) ? end.plusDays(1) : resume;
        return (int) Math.max(0, ChronoUnit.DAYS.between(from, until));
    }

    public static void plan(Intervention p) {
        check(p.getStartDate() != null && p.getEndDate() != null && !p.getEndDate().isBefore(p.getStartDate()), "请核对计划起止时间");
        var start = p.getStartDate().toLocalDate();
        var end = p.getEndDate().toLocalDate();
        check(start.getYear() >= 1000 && end.getYear() <= 9999, "计划日期无效");
        check(ChronoUnit.DAYS.between(start, end) < 3640, "计划周期不能超过520周");
        p.setTotalWeeks((int)(ChronoUnit.DAYS.between(start, end) / 7) + 1);
        p.setTotalCount(planned(p.getFrequency(), start, end, p.getPausedDays() == null ? 0 : p.getPausedDays()));
    }

    public void refresh(Intervention p) {
        try {
            if (p.getFrequency() != null) plan(p);
        } catch (BusinessException e) {
            // Legacy free text may not describe a schedule. Keep its existing denominator.
            if (p.getTotalCount() == null) throw e;
        }
        db.queryForObject("""
                SELECT COUNT(CASE WHEN UPPER(status) IN ('NORMAL','PARTIAL','PART','ABNORMAL') THEN 1 END),
                       COUNT(CASE WHEN UPPER(status)='ABNORMAL' THEN 1 END),
                       ROUND(AVG(CASE WHEN rating BETWEEN 1 AND 5 THEN rating END),2)
                  FROM intervention_record WHERE intervention_id=?
                """, (rs, i) -> {
            p.setExecutedCount(rs.getInt(1));
            p.setAbnormalCount(rs.getInt(2));
            p.setAvgExecRating(rs.getObject(3, Double.class));
            return true;
        }, p.getId());
        int total = p.getTotalCount() == null ? 0 : p.getTotalCount();
        p.setProgress(total == 0 ? 0 : (int)Math.min(100, 100L * p.getExecutedCount() / total));
    }
}
