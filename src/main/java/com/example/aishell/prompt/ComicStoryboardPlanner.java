package com.example.aishell.prompt;

import com.example.aishell.model.ModelSpec;

/** 漫剧分镜规划：将整体设定拆分为若干分镜，每镜对应一次独立的 Seedance 调用。 */
public interface ComicStoryboardPlanner {

    /** 返回分镜计划及本次规划实际消耗的 token，便于合并到 AI 优化提示词扣费。 */
    PlanResult plan(String originText, String optimizedText, ModelSpec spec,
                    int totalDuration, int targetSegmentDuration, String aspectRatio);

    record PlanResult(Storyboard.Plan plan, long promptTokens, long completionTokens) {
    }
}
