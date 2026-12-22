package com.example.aishell.auth.dto;

import java.math.BigDecimal;
import java.time.LocalDateTime;

public record UserView(
        Long id,
        String username,
        String email,
        String phone,
        Integer status,
        BigDecimal balance,
        LocalDateTime createdAt) {
}
