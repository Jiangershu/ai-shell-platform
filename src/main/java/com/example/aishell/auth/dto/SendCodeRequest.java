package com.example.aishell.auth.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record SendCodeRequest(
        @NotBlank(message = "target 不能为空")
        @Size(max = 128, message = "target 长度不能超过 128")
        String target,

        @NotBlank(message = "targetType 不能为空")
        String targetType,

        @NotBlank(message = "scene 不能为空")
        String scene) {
}
