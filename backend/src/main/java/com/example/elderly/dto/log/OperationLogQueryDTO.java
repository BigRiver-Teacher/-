package com.example.elderly.dto.log;

import com.example.elderly.dto.PageQueryDTO;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 操作日志查询条件。
 *
 * <p>日志页的筛选里有「操作人」和「执行状态」，原来的 {@link PageQueryDTO}
 * 只有 type/module/日期，这两个条件根本没地方接收，页面只能在前端过滤已加载的 200 条。</p>
 */
@Data
@EqualsAndHashCode(callSuper = true)
@Schema(description = "操作日志查询条件")
public class OperationLogQueryDTO extends PageQueryDTO {

    @Schema(description = "操作人（模糊匹配）")
    private String operator;

    @Schema(description = "执行状态：SUCCESS / FAILED")
    private String status;
}
