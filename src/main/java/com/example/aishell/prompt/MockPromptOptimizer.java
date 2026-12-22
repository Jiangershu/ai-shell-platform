package com.example.aishell.prompt;

import com.example.aishell.model.ModelSpec;
import com.example.aishell.model.TaskType;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * 本地模拟提示词优化：保留原意并补充画面/镜头描述，便于无 ARK_API_KEY 时演示完整确认流程。
 */
@Component
@ConditionalOnProperty(prefix = "app.ai", name = "provider", havingValue = "mock", matchIfMissing = true)
public class MockPromptOptimizer implements PromptOptimizer {

    @Override
    public String optimize(String originText, TaskType taskType, ModelSpec spec) {
        String base = originText.trim().replaceAll("[。.!！?？;；]+$", "");
        String suffix = switch (taskType) {
            case IMAGE -> "，主体清晰突出，构图完整，电影级光影层次，材质细节丰富，色彩和谐，超高分辨率，专业摄影质感";
            case VIDEO -> "，镜头运动自然流畅，主体动作连贯，画面稳定，电影级光影与景深，细节丰富，节奏舒缓有叙事感";
            case COMIC -> "，分镜叙事清晰，角色形象统一，动作富有张力，场景层次分明，电影级光影氛围，细节丰富，适合分镜视频生成";
        };
        return base + suffix;
    }
}
