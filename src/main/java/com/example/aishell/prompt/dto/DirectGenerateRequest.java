package com.example.aishell.prompt.dto;

import com.example.aishell.model.TaskType;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** 跳过 AI 提示词优化，直接使用原始描述创建生成任务。 */
public record DirectGenerateRequest(
        /** 文字描述；漫剧允许留空，只要填写了分镜表即可生成。 */
        @Size(max = 4000, message = "文字描述不能超过 4000 字")
        String originText,

        @NotNull(message = "taskType 不能为空")
        TaskType taskType,

        @NotBlank(message = "modelVersion 不能为空")
        String modelVersion,

        /** 视频/漫剧时长（秒），图片忽略该字段。 */
        Integer duration,

        /** 漫剧分镜时长（秒），默认 5 秒。 */
        Integer segmentDuration,

        /** 画面尺寸比例，如 1:1、16:9、9:16，留空默认 16:9。 */
        String aspectRatio,

        /** 漫剧自定义分镜表 JSON，不传则按 segmentDuration 均分配平。 */
        String storyboardJson) {
}
