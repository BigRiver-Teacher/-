package com.example.elderly.dto.intervention;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import lombok.Data;

@Data
@Schema(description = "完成干预方案参数")
public class InterventionCompleteDTO {
    @jakarta.validation.constraints.NotNull(message = "请提交总体评分")
    @Min(1)
    @Max(5)
    @Schema(description = "总体评分1-5")
    @jakarta.validation.constraints.Digits(integer = 1, fraction = 0, message = "评分必须为1至5的整数")
    private java.math.BigDecimal rating;
    @NotBlank(message = "方案总结不能为空")
    @Schema(description = "方案总结")
    @jakarta.validation.constraints.Size(max = 4000, message = "方案总结不能超过4000字")
    private String summary;
}
