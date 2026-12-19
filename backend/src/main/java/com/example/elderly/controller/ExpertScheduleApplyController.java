package com.example.elderly.controller;

import com.example.elderly.common.Result;
import com.example.elderly.annotation.RequireRole;
import com.example.elderly.common.exception.BusinessException;
import com.example.elderly.dto.Expert.ExpertScheduleApplyDTO;
import com.example.elderly.dto.Expert.ExpertScheduleReviewDTO;
import com.example.elderly.entity.Expert;
import com.example.elderly.entity.ExpertScheduleApply;
import com.example.elderly.service.ExpertScheduleApplyService;
import com.example.elderly.util.SecurityUtil;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@Tag(name = "专家排班请假")
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/expert/schedule/apply")
public class ExpertScheduleApplyController {
    private final ExpertScheduleApplyService service;

    @PostMapping
    public Result<Long> apply(@Validated @RequestBody ExpertScheduleApplyDTO dto) {
        return Result.success(service.apply(currentExpert(), dto));
    }

    @GetMapping("/list")
    public Result<List<ExpertScheduleApply>> myList() {
        return Result.success(service.mine(currentExpert()));
    }

    @RequireRole({"admin","staff"})
    @GetMapping("/all")
    public Result<List<ExpertScheduleApply>> all() {
        return Result.success(service.all());
    }

    @RequireRole({"admin","staff"})
    @PutMapping("/{id}/review")
    public Result<Boolean> review(@PathVariable Long id, @Validated @RequestBody ExpertScheduleReviewDTO dto) {
        service.review(SecurityUtil.getLoginUserId(), id, dto);
        return Result.success(true);
    }

    private Expert currentExpert() {
        Expert expert = service.currentExpert(SecurityUtil.getLoginUserId());
        if (expert == null) throw new BusinessException(404, "专家档案不存在");
        return expert;
    }
}
