package com.example.aishell.prompt;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.aishell.config.AiProperties;
import com.example.aishell.model.ModelSpec;
import com.example.aishell.model.TaskType;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class ArkPromptOptimizerTest {

    private final JsonMapper jsonMapper = new JsonMapper();
    private final ModelSpec imageSpec = new ModelSpec(
            TaskType.IMAGE, "seedream-5.0", "Seedream 5.0", "doubao-seedream-5-0-pro-260628");

    @Test
    void doesNotSendTemperatureAndReturnsUsageTokens() throws Exception {
        AtomicReference<String> capturedBody = new AtomicReference<>();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/chat/completions", exchange -> {
            capturedBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] response = """
                    {"choices":[{"message":{"role":"assistant",
                      "reasoning_content":"内部推理",
                      "content":"平安夜，圣诞节，暖色烛光，飘雪，电影级光影层次"}}],
                     "usage":{"prompt_tokens":86,"completion_tokens":90,"total_tokens":176}}
                    """.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, response.length);
            try (var out = exchange.getResponseBody()) {
                out.write(response);
            }
        });
        server.start();
        try {
            AiProperties properties = new AiProperties();
            properties.setApiKey("test-key");
            properties.setTextModel("kimi-k3.1-pro");
            properties.setBaseUrl("http://127.0.0.1:" + server.getAddress().getPort());
            properties.setChatPath("/chat/completions");
            ArkPromptOptimizer optimizer = new ArkPromptOptimizer(properties, jsonMapper);

            PromptOptimizer.OptimizedPrompt result = optimizer.optimize("平安夜，圣诞节", TaskType.IMAGE, imageSpec);

            assertThat(capturedBody.get()).doesNotContain("temperature");
            assertThat(capturedBody.get()).contains("kimi-k3.1-pro", "平安夜，圣诞节");
            assertThat(result.text()).isEqualTo("平安夜，圣诞节，暖色烛光，飘雪，电影级光影层次");
            assertThat(result.promptTokens()).isEqualTo(86);
            assertThat(result.completionTokens()).isEqualTo(90);
        } finally {
            server.stop(0);
        }
    }

    @Test
    void estimatesTokensWhenUsageIsMissing() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/chat/completions", exchange -> {
            byte[] response = """
                    {"choices":[{"message":{"role":"assistant","content":"平安夜，暖色烛光"}}]}
                    """.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, response.length);
            try (var out = exchange.getResponseBody()) {
                out.write(response);
            }
        });
        server.start();
        try {
            AiProperties properties = new AiProperties();
            properties.setApiKey("test-key");
            properties.setTextModel("kimi-k3.1-pro");
            properties.setBaseUrl("http://127.0.0.1:" + server.getAddress().getPort());
            properties.setChatPath("/chat/completions");
            ArkPromptOptimizer optimizer = new ArkPromptOptimizer(properties, jsonMapper);

            PromptOptimizer.OptimizedPrompt result = optimizer.optimize("平安夜，圣诞节", TaskType.IMAGE, imageSpec);

            assertThat(result.text()).isEqualTo("平安夜，暖色烛光");
            assertThat(result.promptTokens()).isGreaterThan(100);
            assertThat(result.completionTokens()).isGreaterThan(0);
        } finally {
            server.stop(0);
        }
    }
}
