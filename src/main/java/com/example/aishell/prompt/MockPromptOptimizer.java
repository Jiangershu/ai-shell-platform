package com.example.aishell.prompt;

import com.example.aishell.model.ModelSpec;
import com.example.aishell.model.TaskType;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 本地模拟提示词优化：保留原意并补充画面/镜头描述，便于无 ARK_API_KEY 时演示完整确认流程。
 * 仅做短语级去重，不做语义理解；需要 AI 语义合并与改写时启用 ArkPromptOptimizer。
 */
public class MockPromptOptimizer implements PromptOptimizer {

    private static final Map<TaskType, List<String>> ENHANCEMENTS = Map.of(
            TaskType.IMAGE, List.of(
                    "主体清晰突出", "构图完整", "电影级光影层次", "材质细节丰富",
                    "色彩和谐", "超高分辨率", "专业摄影质感"),
            TaskType.VIDEO, List.of(
                    "镜头运动自然流畅", "主体动作连贯", "画面稳定", "电影级光影与景深",
                    "细节丰富", "节奏舒缓有叙事感"),
            TaskType.COMIC, List.of(
                    "分镜叙事清晰", "角色形象统一", "动作富有张力", "场景层次分明",
                    "电影级光影氛围", "细节丰富", "适合分镜视频生成"));

    @Override
    public OptimizedPrompt optimize(String originText, TaskType taskType, ModelSpec spec) {
        List<String> phrases = new ArrayList<>(PromptTextNormalizer.split(originText));
        Set<String> seen = new LinkedHashSet<>();
        List<String> result = new ArrayList<>();
        for (String phrase : phrases) {
            if (seen.add(PromptTextNormalizer.normalize(phrase))) {
                result.add(phrase);
            }
        }
        for (String enhancement : ENHANCEMENTS.getOrDefault(taskType, List.of())) {
            if (seen.add(PromptTextNormalizer.normalize(enhancement))) {
                result.add(enhancement);
            }
        }
        String optimized = String.join("，", result);
        long promptTokens = TokenEstimator.estimate(originText) + 120;
        long completionTokens = TokenEstimator.estimate(optimized);
        return new OptimizedPrompt(optimized, promptTokens, completionTokens);
    }
}
