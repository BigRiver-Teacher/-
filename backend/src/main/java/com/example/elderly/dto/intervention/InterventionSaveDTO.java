package com.example.elderly.dto.intervention;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Data;
import jakarta.validation.constraints.Size;

import java.time.LocalDateTime;
import java.util.List;

@Data
@Schema(description = "干预方案查询参数")
public class InterventionSaveDTO {
    @Schema(description = "ID，编辑传，新增不传")
    private Long id;
    @Size(max = 200)
    private String targetGroup;
    private boolean submitForReview;
    // 仅用于拒绝旧客户端试图通过普通编辑改变状态。
    private String status;
    @NotBlank(message = "方案名称不能为空")
    @Schema(description = "方案名称", requiredMode = Schema.RequiredMode.REQUIRED)
    @Size(max = 200)
    private String name;
    @NotBlank(message = "干预类型不能为空")
    @Schema(description = "干预类型", requiredMode = Schema.RequiredMode.REQUIRED)
    @Size(max = 50)
    private String type;
    @NotBlank(message = "优先级不能为空")
    @Schema(description = "优先级 urgent/important/normal", requiredMode = Schema.RequiredMode.REQUIRED)
    @Size(max = 20)
    private String priority;
    @NotBlank(message = "负责人不能为空")
    @Schema(description = "负责人")
    @Size(max = 100)
    private String leader;
    @NotNull(message = "执行总周期不能为空")
    @Schema(description = "执行总周期(周)")
    @jakarta.validation.constraints.Min(1)
    @jakarta.validation.constraints.Max(520)
    private Integer totalWeeks;
    @NotBlank(message = "执行频率不能为空")
    @Schema(description = "执行频率")
    @Size(max = 50)
    private String frequency;
    @NotNull(message = "开始日期不能为空")
    @Schema(description = "开始日期")
    private LocalDateTime startDate;
    @NotNull(message = "预计完成日期不能为空")
    @Schema(description = "预计完成日期")
    private LocalDateTime endDate;
    @NotNull(message = "关联老人不能为空")
    @Schema(description = "关联老人ID数组")
    private List<Long> associatedElders;
    @Schema(description = "干预目标数组")
    private List<String> goals;
    @Schema(description = "具体措施数组")
    private List<String> measures;
    @Schema(description = "注意事项")
    @Size(max = 4000)
    private String notes;
}
