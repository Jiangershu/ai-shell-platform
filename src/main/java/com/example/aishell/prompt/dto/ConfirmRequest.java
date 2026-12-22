package com.example.aishell.prompt.dto;

import jakarta.validation.constraints.NotNull;

public record ConfirmRequest(
        @NotNull(message = "draftId 不能为空") Long draftId,

        /** 漫剧分镜时长（秒），与优化时保持一致，默认 5 秒。 */
        Integer segmentDuration) {
}
