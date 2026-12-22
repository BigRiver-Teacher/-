package com.example.elderly.dto;

import com.example.elderly.dto.schedule.ScheduleTaskQueryDTO;
import java.util.List;

/** 日程可传整套筛选条件，其余列表传当前匹配或勾选的编号。 */
public record ReportRequest(List<Long> ids, List<Long> consultIds, ScheduleTaskQueryDTO schedule) {}
