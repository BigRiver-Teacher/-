package com.example.elderly.controller;

import com.example.elderly.annotation.RequireRole;
import com.example.elderly.common.Result;
import com.example.elderly.common.exception.BusinessException;
import com.example.elderly.entity.Caregiver;
import com.example.elderly.entity.CaregiverSchedule;
import com.example.elderly.service.SupervisorPortalService;
import com.example.elderly.util.SecurityUtil;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** 陪护主管门户。 */
@Tag(name = "陪护主管门户")
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/supervisor/portal")
@RequireRole({"supervisor"})
public class SupervisorPortalController {
    private final SupervisorPortalService supervisorPortalService;

    @GetMapping("/me")
    public Result<Map<String, Object>> me() {
        Caregiver supervisor = currentSupervisor();
        Map<String, Object> data = new HashMap<>();
        data.put("id", supervisor.getId());
        data.put("name", supervisor.getName());
        data.put("position", supervisor.getPosition());
        data.put("community", supervisor.getCommunity());
        return Result.success(data);
    }

    @GetMapping("/team")
    public Result<Map<String, Object>> team() {
        Caregiver supervisor = currentSupervisor();
        Map<String, Object> data = new HashMap<>();
        data.put("supervisor", supervisor.getName());
        data.put("community", supervisor.getCommunity());
        data.put("members", supervisorPortalService.team(supervisor));
        return Result.success(data);
    }

    @GetMapping("/schedule")
    public Result<List<CaregiverSchedule>> schedule(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate start,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate end) {
        Caregiver supervisor = currentSupervisor();
        LocalDate from = start != null ? start : LocalDate.now();
        LocalDate to = end != null ? end : LocalDate.now().plusDays(6);
        return Result.success(supervisorPortalService.schedule(supervisor, from, to));
    }

    @PostMapping("/schedule/save")
    public Result<Long> saveSchedule(@RequestBody CaregiverSchedule request) {
        return Result.success(supervisorPortalService.saveSchedule(currentSupervisor(), request));
    }

    @DeleteMapping("/schedule/{id}")
    public Result<Boolean> deleteSchedule(@PathVariable Long id) {
        supervisorPortalService.deleteSchedule(currentSupervisor(), id);
        return Result.success(true);
    }

    private Caregiver currentSupervisor() {
        Caregiver supervisor = supervisorPortalService.currentCaregiver(SecurityUtil.getLoginUserId());
        if (supervisor == null) {
            throw new BusinessException(404, "主管档案不存在");
        }
        return supervisor;
    }
}
