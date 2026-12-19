package com.example.elderly.controller;

import com.example.elderly.annotation.RequireRole;
import com.example.elderly.common.Result;
import com.example.elderly.service.StatsService;
import lombok.RequiredArgsConstructor;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 系统概览统计接口
 */
@Tag(name = "系统概览统计")
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/stats")
// 系统概览仅管理端首页/看板/个人中心使用
@RequireRole({"admin", "staff"})
public class StatsController {
    private final StatsService statsService;

    /**
     * 系统概览：注册用户数 / 生成报告数（报告管理操作次数） / 在线设备数 / 待处理预警数
     */
    @GetMapping("/overview")
    public Result<Map<String, Object>> overview() {
        return Result.success(statsService.overview());
    }
}
