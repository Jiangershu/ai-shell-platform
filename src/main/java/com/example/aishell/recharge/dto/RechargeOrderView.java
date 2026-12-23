package com.example.aishell.recharge.dto;

import java.math.BigDecimal;
import java.time.LocalDateTime;

public record RechargeOrderView(
        Long id,
        String orderNo,
        String externalOrderNo,
        BigDecimal amount,
        BigDecimal points,
        String channel,
        String payUrl,
        int status,
        String statusText,
        int syncStatus,
        LocalDateTime paidAt,
        LocalDateTime createdAt) {
}
