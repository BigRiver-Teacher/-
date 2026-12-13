package com.example.elderly.dto.schedule;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import lombok.Data;

/**
 * 创建日程任务：管理端/主管端「今日任务下发」，陪护端与专家端「用药与日程设置」共用。
 */
@Data
@Schema(description = "日程任务创建请求")
public class ScheduleTaskCreateDTO {

    @Schema(description = "任务类型：HEALTH_CHECK/ENV_INSPECT/REHAB_TRAINING/MEDICATION/SCHEDULE/PSYCHOLOGY/DAILY_VISIT")
    @NotBlank(message = "任务类型不能为空")
    private String taskType;

    @Schema(description = "老人ID（用药/日程必填，下发通用任务可为空）")
    private Long elderId;

    @Schema(description = "老人姓名")
    private String elderName;

    @Schema(description = "执行地点")
    private String location;

    @Schema(description = "优先级 urgent/important/medium/normal")
    private String priority;

    @Schema(description = "事项说明，列表中的「内容」")
    @NotBlank(message = "事项说明不能为空")
    private String content;

    @Schema(description = "任务时间 yyyy-MM-dd HH:mm:ss（用药/日程带具体时刻）")
    @NotBlank(message = "任务时间不能为空")
    private String taskDate;

    @Schema(description = "承办人账号ID（user.id），下发给陪护时填写")
    private Long handlerId;

    @Schema(description = "承办人姓名")
    private String handler;

    @Schema(description = "备注（剂量、频次、注意事项等）")
    private String note;
}
