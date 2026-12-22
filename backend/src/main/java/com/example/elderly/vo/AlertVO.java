package com.example.elderly.vo;

import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 告警列表 VO — 字段命名与前端 src/api/alert.ts 的 AlertVO 保持一致
 */
@Data
@Schema(description = "告警信息")
    public class AlertVO {
    /**
     * 主键ID。
     * 历史上有部分告警（视频检测写入）由雪花算法生成 19 位 ID，超过 JS 的 Number.MAX_SAFE_INTEGER，
     * 以数字返回会被前端四舍五入，回传时后端查不到记录（处理时报「警告不存在」）。
     * 这里统一按字符串输出，兼容存量雪花 ID 与新的自增 ID。
     */
    @Schema(description = "主键ID（字符串，避免前端精度丢失）")
    @JsonSerialize(using = ToStringSerializer.class)
    private Long id;
    /** 老人姓名 */
    private String elderlyName;
    /** 老人ID */
    private Long elderlyId;
    /** 告警类型 */
    private String warningType;
    /** 优先级 */
    @Schema(description = "优先级")
    private String priority;
    /** 告警描述 */
    @Schema(description = "告警描述")
    private String description;
    /** 告警时间 */
    @Schema(description = "时间")
    private LocalDateTime time;
    /** 发生位置 */
    @Schema(description = "发生位置")
    private String location;
    /** 处理状态 */
    @Schema(description = "执行状态")
    private String status;
    /** 处理人 */
    @Schema(description = "处理人姓名")
    private String handler;
    private String handleNote;
    private boolean read;
    /** 处理时间 */
    @Schema(description = "处理时间")
    private LocalDateTime handleTime;
    /** 联系电话 */
    @Schema(description = "联系电话")
    private String contactPhone;
    /** 紧急联系人 */
    @Schema(description = "紧急联系人")
    private String emergencyContact;
    /** 建议措施 */
    @Schema(description = "建议措施")
    private String suggestedAction;

    private String detectionTaskId;
    private Long eventId;
    private Double confidence;
    private String modelVersion;
    private String videoId;
    private Integer startFrame;
    private Integer endFrame;
    private String workflowNode;
    private String businessSource;
    private LocalDateTime archivedAt;
    @com.fasterxml.jackson.databind.annotation.JsonSerialize(using = com.fasterxml.jackson.databind.ser.std.ToStringSerializer.class)
    private Long archivedBy;
    private String archiveReason;
}
