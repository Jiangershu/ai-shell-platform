package com.example.aishell.recharge.dto;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;

public record CreateRechargeRequest(
        @NotNull(message = "充值金额不能为空")
        @DecimalMin(value = "0.01", message = "充值金额不能低于 0.01")
        @DecimalMax(value = "1000000", message = "单笔充值金额不能超过 1000000")
        BigDecimal amount,

        @Size(max = 32, message = "渠道标识长度不能超过 32")
        String channel) {
}
