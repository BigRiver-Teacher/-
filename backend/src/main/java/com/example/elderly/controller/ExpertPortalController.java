package com.example.elderly.controller;

import com.example.elderly.common.exception.BusinessException;
import com.example.elderly.common.Result;
import com.example.elderly.entity.Expert;
import com.example.elderly.service.ExpertPortalService;
import com.example.elderly.util.SecurityUtil;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.HashMap;
import java.util.Map;

/**
 * 专家端门户接口：当前登录专家的个人档案与工作台统计。
 */
@Tag(name = "专家门户")
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/expert/portal")
public class ExpertPortalController {

    private final ExpertPortalService expertPortalService;

    @GetMapping("/me")
    public Result<Map<String, Object>> me() {
        Expert expert = expertPortalService.currentExpert(SecurityUtil.getLoginUserId());
        if (expert == null) {
            throw new BusinessException(404, "专家档案不存在");
        }
        Map<String, Object> data = new HashMap<>();
        data.put("id", expert.getId());
        data.put("name", expert.getName());
        data.put("title", expert.getTitle());
        data.put("specialty", expert.getSpecialty());
        data.put("institution", expert.getInstitution());
        data.put("phone", expert.getPhone());
        data.put("rating", expert.getRating());
        data.put("schedule", expert.getSchedule());
        data.put("todayCount", expert.getTodayCount());
        data.put("totalCount", expert.getTotalCount());
        return Result.success(data);
    }

    @GetMapping("/workbench")
    public Result<Map<String, Object>> workbench() {
        Expert expert = expertPortalService.currentExpert(SecurityUtil.getLoginUserId());
        if (expert == null) {
            throw new BusinessException(404, "专家档案不存在");
        }
        return Result.success(expertPortalService.workbench(expert));
    }
}
