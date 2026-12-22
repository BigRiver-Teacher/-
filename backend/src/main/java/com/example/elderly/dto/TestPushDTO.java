package com.example.elderly.dto;

import jakarta.validation.constraints.NotBlank;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

@Data
@Schema(description = "测试推送请求")
    public class TestPushDTO {
    @NotBlank(message="请选择渠道")
    private String channel;
    @com.fasterxml.jackson.annotation.JsonAlias({"recerver", "receiver"})
    private String elderName;
    @NotBlank(message="请输入测试内容")
    @jakarta.validation.constraints.Size(max=500)
    private String content;
}
