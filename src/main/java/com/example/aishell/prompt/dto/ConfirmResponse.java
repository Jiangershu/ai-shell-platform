package com.example.aishell.prompt.dto;

import com.example.aishell.model.TaskType;
import java.math.BigDecimal;

public record ConfirmResponse(
        Long taskId,
        String status,
        BigDecimal costAmount,
        BigDecimal balance,
        TaskType taskType,
        String modelVersion,
        String modelId,
        Integer duration) {
}
