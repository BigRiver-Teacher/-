package com.example.elderly.service;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.service.IService;
import com.example.elderly.dto.schedule.ScheduleTaskCreateDTO;
import com.example.elderly.dto.schedule.ScheduleTaskProcessDTO;
import com.example.elderly.dto.schedule.ScheduleTaskQueryDTO;
import com.example.elderly.entity.ScheduleTask;
public interface IScheduleTaskService extends IService<ScheduleTask> {
    IPage<ScheduleTask> taskPage(ScheduleTaskQueryDTO dto);

    java.util.Map<String, Long> taskStats(ScheduleTaskQueryDTO dto);

    /** 创建任务（任务下发 / 用药与日程设置） */
    Long createTask(ScheduleTaskCreateDTO dto);

    ScheduleTask getTaskDetail(Long id);
    Boolean processTask(Long taskId,
                        ScheduleTaskProcessDTO dto);
}
