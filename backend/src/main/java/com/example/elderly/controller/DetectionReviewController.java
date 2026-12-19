package com.example.elderly.controller;

import com.example.elderly.annotation.RequireRole;
import com.example.elderly.common.Result;
import com.example.elderly.common.exception.BusinessException;
import com.example.elderly.util.LoginUserUtil;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import java.util.*;

/** Append-only manual verification of linked detections. No video URL is exposed. */
@RestController
@RequestMapping("/api/alert/{id}/verification")
@RequireRole({"admin","staff"})
@RequiredArgsConstructor
public class DetectionReviewController {
    private final JdbcTemplate db;
    public record Verification(String result, String reason) {}

    @GetMapping
    public Result<List<Map<String,Object>>> history(@PathVariable Long id) {
        return Result.success(db.queryForList("""
            SELECT v.review_result AS result, v.false_alarm_reason AS reason, v.create_time AS reviewedAt,
                   v.reviewer_id AS reviewerId, u.real_name AS reviewer
            FROM alert_verification v JOIN alert a ON v.alert_id=a.id LEFT JOIN user u ON u.id=v.reviewer_id
            WHERE a.id=? AND a.is_deleted=0 ORDER BY v.id DESC
            """, id));
    }

    @PostMapping
    @Transactional
    public Result<Void> review(@PathVariable Long id, @RequestBody Verification review) {
        String reason = Objects.toString(review.reason(), "").trim();
        boolean falseAlarm = "FALSE_ALARM".equals(review.result());
        if ((!falseAlarm && !"CONFIRMED".equals(review.result())) || (falseAlarm && reason.isEmpty()) || reason.length()>1000)
            throw new BusinessException(400,"请填写核实结果，误报必须说明原因");
        if (db.queryForList("SELECT id FROM alert WHERE id=? AND workflow_node IS NULL AND is_deleted=0 AND detection_task_id IS NOT NULL FOR UPDATE",id).isEmpty())
            throw new BusinessException(404,"没有可核实的检测记录");
        db.update("INSERT INTO alert_verification(alert_id,review_result,false_alarm_reason,reviewer_id) VALUES(?,?,?,?)",
            id,review.result(),falseAlarm ? reason : null, LoginUserUtil.getUserId());
        return Result.success();
    }
}
