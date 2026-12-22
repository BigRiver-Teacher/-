package com.example.elderly.dto.intervention;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

import java.time.LocalDateTime;
import java.util.List;

@Data
@Schema(description = "新增干预执行记录参数")
public class InterventionRecordSaveDTO {
    @NotNull(message = "干预方案ID不能为空")
    @Schema(description = "干预方案ID")
    private Long interventionId;
    @NotNull(message = "请选择关联老人档案")
    private Long elderId;
    @NotBlank(message = "执行人不能为空")
    @Schema(description = "执行人")
    private String executor;
    @NotBlank(message = "执行状态不能为空")
    @Schema(description = "执行状态 正常/部分执行/未执行/异常")
    private String status;
    @NotNull(message = "请填写评分")
    @Min(1)
    @Max(5)
    @Schema(description = "评分1-5")
    @jakarta.validation.constraints.Digits(integer = 1, fraction = 0, message = "评分必须为1至5的整数")
    private java.math.BigDecimal rating;
    @Schema(description = "备注")
    @jakarta.validation.constraints.Size(max = 1000)
    private String note;
    @Schema(description = "保留的原附件标识，省略保留全部")
    private List<String> attachments;
    @NotNull(message = "执行日期不能为空")
    @Schema(description = "执行日期")
    private LocalDateTime executeDate;
}
