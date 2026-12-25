package com.example.aishell.prompt;

import com.example.aishell.config.AiProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.databind.json.JsonMapper;

/**
 * 提示词优化器装配：默认跟随 app.ai.provider，
 * 也可通过 app.ai.optimizer-provider=live 单独启用 AI 优化（生成仍保持 mock）。
 */
@Configuration
public class PromptOptimizerConfig {

    @Bean
    public PromptOptimizer promptOptimizer(AiProperties properties, JsonMapper jsonMapper) {
        String provider = properties.getOptimizerProvider() == null
                || properties.getOptimizerProvider().isBlank()
                ? properties.getProvider()
                : properties.getOptimizerProvider();
        String normalized = provider == null ? "" : provider.trim();
        if ("live".equalsIgnoreCase(normalized) || "ark".equalsIgnoreCase(normalized)) {
            return new ArkPromptOptimizer(properties, jsonMapper);
        }
        return new MockPromptOptimizer();
    }

    @Bean
    public ComicStoryboardPlanner comicStoryboardPlanner(AiProperties properties, JsonMapper jsonMapper) {
        String provider = properties.getOptimizerProvider() == null
                || properties.getOptimizerProvider().isBlank()
                ? properties.getProvider()
                : properties.getOptimizerProvider();
        String normalized = provider == null ? "" : provider.trim();
        if ("live".equalsIgnoreCase(normalized) || "ark".equalsIgnoreCase(normalized)) {
            return new ArkComicStoryboardPlanner(properties, jsonMapper);
        }
        return new MockComicStoryboardPlanner();
    }
}
