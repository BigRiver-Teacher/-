package com.example.elderly.dto.intervention;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record InterventionTerminateDTO(@NotBlank(message = "请填写终止原因") @Size(max = 1000) String reason) {}
