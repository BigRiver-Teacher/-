package com.example.elderly.controller;

import com.example.elderly.annotation.RequireRole;
import com.example.elderly.common.exception.BusinessException;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.example.elderly.common.PageResult;
import com.example.elderly.common.Result;
import com.example.elderly.dto.schedule.ScheduleTaskCreateDTO;
import com.example.elderly.dto.schedule.ScheduleTaskProcessDTO;
import com.example.elderly.dto.schedule.ScheduleTaskQueryDTO;
import com.example.elderly.entity.ScheduleTask;
import com.example.elderly.service.IScheduleTaskService;
import jakarta.validation.constraints.NotNull;
import lombok.RequiredArgsConstructor;
import org.springframework.validation.annotation.Validated;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.*;

@Tag(name = "康养日程")
@RestController
@RequestMapping("/api/schedule")
@RequiredArgsConstructor
// 管理端「日常康养日程」与陪护/主管端「今日任务」共用；
// 专家端也需读取老人用药与日程，写操作按数据范围过滤
@RequireRole({"admin", "staff", "caregiver", "supervisor", "expert"})
public class ScheduleTaskController {
    private final IScheduleTaskService scheduleTaskService;

    /** 创建任务：管理端/主管端下发今日任务，陪护端与专家端设置用药与日程 */
    @PostMapping("/task")
    @RequireRole({"admin", "staff", "supervisor", "caregiver", "expert"})
    public Result<Long> createTask(@RequestBody @Validated ScheduleTaskCreateDTO dto) {
        return Result.success(scheduleTaskService.createTask(dto));
    }

    @GetMapping("/tasks")
    public Result<PageResult<ScheduleTask>> taskList(@Validated ScheduleTaskQueryDTO dto){
        return Result.success(PageResult.build(scheduleTaskService.taskPage(dto)));
    }
    @GetMapping("/tasks/stats")
    public Result<java.util.Map<String, Long>> stats(@Validated ScheduleTaskQueryDTO dto) {
        return Result.success(scheduleTaskService.taskStats(dto));
    }
    @GetMapping("/task/{id}")
    public Result<ScheduleTask> getDetail(@PathVariable @NotNull(message = "id不能为空")Long id){
        ScheduleTask task = scheduleTaskService.getTaskDetail(id);
        if(task==null){
            throw new BusinessException(404,"任务不存在");
        }
        return Result.success(task);
    }
    @PutMapping("task/{id}/process")
    public Result<Void> processTask(@PathVariable @NotNull(message = "id不能为空")Long id,
                                    @RequestBody @Validated ScheduleTaskProcessDTO dto) {
        Boolean flag = scheduleTaskService.processTask(id, dto);
        if(!flag){
            throw new BusinessException(400, "处理失败");
        }
        return Result.success();
    }
}
