package com.example.elderly.dto;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;
@Data public class NotificationPublishDTO {
 @NotBlank @Size(max=150) private String title;
 @NotBlank @Size(max=20) private String type;
 @NotBlank @Size(max=30) private String target;
 @NotBlank @Size(max=2000) private String content;
}
