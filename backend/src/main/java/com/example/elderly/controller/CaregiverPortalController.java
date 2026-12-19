package com.example.elderly.controller;

import com.example.elderly.common.Result;
import com.example.elderly.common.exception.BusinessException;
import com.example.elderly.entity.Caregiver;
import com.example.elderly.entity.CaregiverSchedule;
import com.example.elderly.entity.Elder;
import com.example.elderly.entity.ScheduleTask;
import com.example.elderly.service.CaregiverPortalService;
import com.example.elderly.util.SecurityUtil;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** 陪护端门户接口。 */
@Tag(name = "陪护门户")
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/caregiver/portal")
public class CaregiverPortalController {
    private final CaregiverPortalService caregiverPortalService;

    @GetMapping("/schedule")
    public Result<List<CaregiverSchedule>> mySchedule(
            @RequestParam(required = false) String start,
            @RequestParam(required = false) String end) {
        Caregiver caregiver = currentCaregiver();
        LocalDate from = start != null && !start.isBlank()
                ? LocalDate.parse(start)
                : LocalDate.now().with(java.time.DayOfWeek.MONDAY);
        LocalDate to = end != null && !end.isBlank() ? LocalDate.parse(end) : from.plusDays(6);
        return Result.success(caregiverPortalService.schedule(caregiver.getId(), from, to));
    }

    @GetMapping("/me")
    public Result<Map<String, Object>> me() {
        Caregiver caregiver = currentCaregiver();
        Map<String, Object> data = new HashMap<>();
        data.put("id", caregiver.getId());
        data.put("name", caregiver.getName());
        data.put("position", caregiver.getPosition());
        data.put("phone", caregiver.getPhone());
        data.put("community", caregiver.getCommunity());
        return Result.success(data);
    }

    @GetMapping("/workbench")
    public Result<Map<String, Object>> workbench() {
        Long userId = SecurityUtil.getLoginUserId();
        return Result.success(caregiverPortalService.workbench(userId, currentCaregiver()));
    }

    @GetMapping("/elders")
    public Result<List<Elder>> myElders() {
        return Result.success(caregiverPortalService.elders(SecurityUtil.getLoginUserId()));
    }

    @GetMapping("/tasks")
    public Result<List<ScheduleTask>> myTasks() {
        return Result.success(caregiverPortalService.tasks(SecurityUtil.getLoginUserId()));
    }

    private Caregiver currentCaregiver() {
        Caregiver caregiver = caregiverPortalService.currentCaregiver(SecurityUtil.getLoginUserId());
        if (caregiver == null) {
            throw new BusinessException(404, "陪护档案不存在");
        }
        return caregiver;
    }
}
