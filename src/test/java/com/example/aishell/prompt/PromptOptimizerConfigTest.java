package com.example.aishell.prompt;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.aishell.config.AiProperties;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class PromptOptimizerConfigTest {

    private final PromptOptimizerConfig config = new PromptOptimizerConfig();
    private final JsonMapper jsonMapper = new JsonMapper();

    @Test
    void defaultsToMockWhenProviderIsMock() {
        AiProperties properties = new AiProperties();
        properties.setProvider("mock");
        assertThat(config.promptOptimizer(properties, jsonMapper)).isInstanceOf(MockPromptOptimizer.class);
    }

    @Test
    void followsProviderWhenOptimizerProviderIsBlank() {
        AiProperties properties = new AiProperties();
        properties.setProvider("ark");
        properties.setApiKey("test-key");
        properties.setTextModel("test-text-model");
        assertThat(config.promptOptimizer(properties, jsonMapper)).isInstanceOf(ArkPromptOptimizer.class);
    }

    @Test
    void allowsAiOptimizerWhileGenerationStaysMock() {
        AiProperties properties = new AiProperties();
        properties.setProvider("mock");
        properties.setOptimizerProvider("ark");
        properties.setApiKey("test-key");
        properties.setTextModel("test-text-model");
        assertThat(config.promptOptimizer(properties, jsonMapper)).isInstanceOf(ArkPromptOptimizer.class);
    }

    @Test
    void allowsMockOptimizerWhileGenerationUsesArk() {
        AiProperties properties = new AiProperties();
        properties.setProvider("ark");
        properties.setOptimizerProvider("mock");
        assertThat(config.promptOptimizer(properties, jsonMapper)).isInstanceOf(MockPromptOptimizer.class);
    }

    @Test
    void supportsLiveProviderAlias() {
        AiProperties properties = new AiProperties();
        properties.setProvider("live");
        properties.setApiKey("test-key");
        properties.setTextModel("kimi-k3.1-pro");
        assertThat(config.promptOptimizer(properties, jsonMapper)).isInstanceOf(ArkPromptOptimizer.class);
    }
}
