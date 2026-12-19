package com.example.elderly.dto.map;

import lombok.Data;

/**
 * 地图预览·老人与专家/陪护的关系行（elder_expert / elder_caregiver 联表查询结果）。
 */
@Data
public class MapRelationDTO {

    /** 老人ID */
    private Long elderId;

    /** 专家ID / 陪护ID */
    private Long id;

    /** 专家姓名 / 陪护姓名 */
    private String name;

    /** 专家职称 / 陪护职位（expert.title / caregiver.position） */
    private String title;
}
