package com.example.elderly.controller;

import com.example.elderly.annotation.RequireRole;
import com.example.elderly.common.Result;
import com.example.elderly.common.exception.BusinessException;
import com.example.elderly.dto.caregiver.CaregiverScheduleApplyDTO;
import com.example.elderly.dto.caregiver.CaregiverScheduleReviewDTO;
import com.example.elderly.entity.Caregiver;
import com.example.elderly.entity.CaregiverScheduleApply;
import com.example.elderly.service.CaregiverScheduleApplyService;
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

@Tag(name = "陪护请假审批")
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/caregiver/schedule/apply")
public class CaregiverScheduleApplyController {
    private final CaregiverScheduleApplyService service;

    @PostMapping
    public Result<Long> apply(@Validated @RequestBody CaregiverScheduleApplyDTO dto) {
        return Result.success(service.apply(currentCaregiver(), dto));
    }

    @GetMapping("/list")
    public Result<List<CaregiverScheduleApply>> myList() {
        return Result.success(service.mine(currentCaregiver()));
    }

    @RequireRole({"supervisor"})
    @GetMapping("/all")
    public Result<List<CaregiverScheduleApply>> all() {
        return Result.success(service.all(currentCaregiver()));
    }

    @RequireRole({"supervisor"})
    @PutMapping("/{id}/review")
    public Result<Boolean> review(@PathVariable Long id, @Validated @RequestBody CaregiverScheduleReviewDTO dto) {
        service.review(SecurityUtil.getLoginUserId(), currentCaregiver(), id, dto);
        return Result.success(true);
    }

    private Caregiver currentCaregiver() {
        Caregiver caregiver = service.currentCaregiver(SecurityUtil.getLoginUserId());
        if (caregiver == null) throw new BusinessException(404, "陪护档案不存在");
        return caregiver;
    }
}
