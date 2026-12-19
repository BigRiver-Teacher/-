package com.example.elderly.common;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;

import java.io.Serializable;
import java.time.LocalDateTime;

@Data
public class BaseEntity implements Serializable {
    private static final long serialVersionUID = 1L;
    /**
     * 主键。
     * 必须显式声明 AUTO：MyBatis-Plus 在字段没有 @TableId 时默认使用 ASSIGN_ID（雪花算法），
     * 生成的 19 位 ID 超过 JS 的 Number.MAX_SAFE_INTEGER（2^53-1），
     * 前端拿到后会丢精度，回传时查不到记录（告警「处理/忽略」报「警告不存在」即由此而来）。
     * 本项目的表主键均为 AUTO_INCREMENT，这里与库表保持一致。
     */
    @TableId(type = IdType.AUTO)
    private Long id;
    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createTime;

    @TableField(fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updateTime;

    @TableLogic
    private Integer isDeleted;
}
