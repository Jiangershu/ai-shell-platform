package com.example.aishell.auth.dto;

public record AuthResponse(String token, String tokenType, long expiresInSeconds, UserView user) {
}
