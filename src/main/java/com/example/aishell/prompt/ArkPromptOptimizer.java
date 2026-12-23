package com.example.aishell.prompt;

import com.example.aishell.common.BusinessException;
import com.example.aishell.config.AiProperties;
import com.example.aishell.model.ModelSpec;
import com.example.aishell.model.TaskType;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 火山方舟轻量文本模型实现：调用 OpenAI 兼容的 /chat/completions 接口优化提示词，输出纯文本。
 * 支持把上一轮优化结果再次作为输入：由模型做语义级合并、去重与润色，而非机械追加修饰词。
 */
public class ArkPromptOptimizer implements PromptOptimizer {

    private static final String SYSTEM_PROMPT_TEMPLATE = """
            你是 AI 内容生成的提示词优化助手。请在不改变用户核心意图的前提下，将输入优化为适合%s生成的提示词，\
            保留主体、风格、构图、光影等关键要素。
            输入可能是用户第一次写的原始描述，也可能是上一轮优化后的完整提示词（用户粘贴回来继续迭代）。\
            此时请把它当作已经优化过的提示词处理：保留全部主体与画面信息，合并同义或重复的修饰词，\
            只围绕用户新表达的意思补充、调整或润色，不要重复追加画质、构图、光影、材质、镜头等词条，\
            也不要换词复述同一含义。若输入已是完整优化提示词且无新增意图，输出保持等价、不要堆词。
            只输出优化后的纯文本提示词，不要输出解释、引号或 Markdown 标记。""";

    private final AiProperties aiProperties;
    private final JsonMapper jsonMapper;
    private final RestClient restClient;

    public ArkPromptOptimizer(AiProperties aiProperties, JsonMapper jsonMapper) {
        this.aiProperties = aiProperties;
        this.jsonMapper = jsonMapper;
        if (aiProperties.getApiKey() == null || aiProperties.getApiKey().isBlank()) {
            throw new IllegalStateException("APP.AI.PROVIDER=ark 时必须配置 ARK_API_KEY");
        }
        if (aiProperties.getTextModel() == null || aiProperties.getTextModel().isBlank()) {
            throw new IllegalStateException("APP.AI.PROVIDER=ark 时必须配置 ARK_TEXT_MODEL");
        }
        int timeoutSeconds = Math.max(5, aiProperties.getTimeoutSeconds());
        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(Math.min(15, timeoutSeconds)))
                .build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(Duration.ofSeconds(timeoutSeconds));
        String baseUrl = aiProperties.getBaseUrl();
        this.restClient = RestClient.builder()
                .baseUrl(baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl)
                .requestFactory(requestFactory)
                .defaultHeader("Authorization", "Bearer " + aiProperties.getApiKey())
                .build();
    }

    @Override
    public String optimize(String originText, TaskType taskType, ModelSpec spec) {
        String target = switch (taskType) {
            case IMAGE -> "图像（" + spec.displayName() + "）";
            case VIDEO -> "视频（" + spec.displayName() + "）";
            case COMIC -> "漫剧分镜视频（" + spec.displayName() + "）";
        };
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", aiProperties.getTextModel());
        List<Map<String, String>> messages = new ArrayList<>();
        messages.add(Map.of("role", "system", "content", SYSTEM_PROMPT_TEMPLATE.formatted(target)));
        messages.add(Map.of("role", "user", "content", originText));
        body.put("messages", messages);
        body.put("temperature", 0.7);
        try {
            String response = restClient.post()
                    .uri(aiProperties.getChatPath() == null ? "/chat/completions" : aiProperties.getChatPath())
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(body)
                    .retrieve()
                    .body(String.class);
            JsonNode root = jsonMapper.readTree(response == null ? "{}" : response);
            String content = root.path("choices").path(0).path("message").path("content").asText("").trim();
            if (content.isEmpty()) {
                throw new BusinessException("文本优化模型未返回有效内容");
            }
            return PromptTextNormalizer.deduplicate(content);
        } catch (BusinessException ex) {
            throw ex;
        } catch (RestClientException ex) {
            throw new BusinessException("调用文本优化模型失败：" + ex.getMessage(), ex);
        }
    }
}
