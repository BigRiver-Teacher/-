package com.example.elderly.dto.user;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;
@Data public class ChangePasswordDTO {
 @NotBlank private String oldPassword;
 @NotBlank private String confirmPassword;
 @NotBlank @Size(min=8,max=72) private String newPassword;
}
