package com.example.aishell.task.dto;

import com.example.aishell.model.TaskType;
import com.example.aishell.record.RecordView;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

public record TaskView(
        Long id,
        TaskType taskType,
        String modelId,
        String modelVersion,
        Long draftId,
        String prompt,
        Integer duration,
        String aspectRatio,
        BigDecimal costAmount,
        String providerTaskId,
        String status,
        String errorMessage,
        String extraJson,
        LocalDateTime createdAt,
        LocalDateTime startedAt,
        LocalDateTime finishedAt,
        List<RecordView> records) {
}
