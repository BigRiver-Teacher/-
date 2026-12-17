package com.example.elderly.dto.map;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.ArrayList;
import java.util.List;

/**
 * 地图预览·老人点位数据。
 *
 * <p>仅暴露地图展示所需的少量字段（不含身份证号/电话等敏感信息），
 * 服务专家与服务陪护只给 id + 姓名，供 InfoWindow 展示。</p>
 */
@Schema(description = "地图预览·老人点位")
@Data
public class MapElderDTO {

    @Schema(description = "老人ID")
    private Long id;

    @Schema(description = "姓名")
    private String name;

    @Schema(description = "年龄")
    private Integer age;

    @Schema(description = "性别: MALE/FEMALE")
    private String gender;

    @Schema(description = "地址")
    private String address;

    @Schema(description = "居住类型")
    private String residenceType;

    @Schema(description = "备注")
    private String remark;

    @Schema(description = "服务专家")
    private List<Person> experts = new ArrayList<>();

    @Schema(description = "服务陪护")
    private List<Person> caregivers = new ArrayList<>();

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @Schema(description = "关联人员(专家/陪护)")
    public static class Person {

        @Schema(description = "人员ID")
        private Long id;

        @Schema(description = "姓名")
        private String name;

        @Schema(description = "职称/职位")
        private String title;
    }
}
