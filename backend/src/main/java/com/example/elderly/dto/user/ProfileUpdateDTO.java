package com.example.elderly.dto.user;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;
@Data public class ProfileUpdateDTO {
 @NotBlank @Size(max=100) private String realName;
 @jakarta.validation.constraints.Email @Size(max=100) private String email;
}
