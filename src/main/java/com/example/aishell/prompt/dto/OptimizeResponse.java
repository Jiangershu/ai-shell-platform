package com.example.aishell.prompt.dto;

import com.example.aishell.model.TaskType;
import java.math.BigDecimal;

public record OptimizeResponse(
        Long draftId,
        String originText,
        String optimizedText,
        TaskType taskType,
        String modelVersion,
        String displayName,
        String resolvedModelId,
        Integer duration,
        Integer segmentDuration,
        Integer segmentCount,
        BigDecimal estimatedCost,
        String status,
        String aspectRatio,
        BigDecimal optimizeCost,
        BigDecimal balanceAfter,
        long promptTokens,
        long completionTokens,
        /** 漫剧分镜表 JSON：{"segments":[{"no":1,"duration":5,"prompt":"..."}]}，非漫剧为 null。 */
        String storyboardJson) {
}
