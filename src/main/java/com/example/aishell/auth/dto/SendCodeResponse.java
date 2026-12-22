package com.example.aishell.auth.dto;

public record SendCodeResponse(
        String target,
        String targetType,
        String scene,
        String message,
        String devCode) {
}
