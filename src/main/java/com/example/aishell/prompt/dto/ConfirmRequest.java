package com.example.aishell.prompt.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record ConfirmRequest(
        @NotNull(message = "draftId 不能为空") Long draftId,

        /** 漫剧分镜时长（秒），与优化时保持一致，默认 5 秒。 */
        Integer segmentDuration,

        /** 用户在页面上手工微调后的优化提示词；不传则使用草稿中保存的文本。 */
        @Size(max = 4000, message = "优化提示词不能超过 4000 字") String optimizedText,

        /** 确认时可调整的画面尺寸比例，不传则沿用草稿中的比例。 */
        String aspectRatio,

        /** 用户确认/编辑后的漫剧分镜表 JSON，不传则按 segmentDuration 均分。 */
        String storyboardJson) {
}
