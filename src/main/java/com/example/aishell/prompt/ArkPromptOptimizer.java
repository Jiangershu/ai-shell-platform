package com.example.aishell.prompt;

import com.example.aishell.common.BusinessException;
import com.example.aishell.config.AiProperties;
import com.example.aishell.model.ModelSpec;
import com.example.aishell.model.TaskType;
import java.net.ProxySelector;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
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

    private static final Logger log = LoggerFactory.getLogger(ArkPromptOptimizer.class);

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
            throw new IllegalStateException("实时 AI 模式必须配置 AI_API_KEY（或激活 local profile）");
        }
        if (aiProperties.getTextModel() == null || aiProperties.getTextModel().isBlank()) {
            throw new IllegalStateException("实时 AI 模式必须配置 AI_TEXT_MODEL");
        }
        int timeoutSeconds = Math.max(5, aiProperties.getTimeoutSeconds());
        // 显式直连，避免本机系统代理拦截网关请求
        HttpClient httpClient = HttpClient.newBuilder()
                .proxy(ProxySelector.of(null))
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
    public OptimizedPrompt optimize(String originText, TaskType taskType, ModelSpec spec) {
        String target = switch (taskType) {
            case IMAGE -> "图像（" + spec.displayName() + "）";
            case VIDEO -> "视频（" + spec.displayName() + "）";
            case COMIC -> "漫剧分镜视频（" + spec.displayName() + "）";
        };
        String systemPrompt = SYSTEM_PROMPT_TEMPLATE.formatted(target);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", aiProperties.getTextModel());
        List<Map<String, String>> messages = new ArrayList<>();
        messages.add(Map.of("role", "system", "content", systemPrompt));
        messages.add(Map.of("role", "user", "content", originText));
        body.put("messages", messages);
        // kimi-k3 / kimi-k3.1-pro 等推理模型不支持 temperature，不传该参数由模型使用默认采样配置
        String path = aiProperties.getChatPath() == null ? "/chat/completions" : aiProperties.getChatPath();
        log.info("调用文本优化模型 model={} path={}", aiProperties.getTextModel(), path);
        try {
            String response = restClient.post()
                    .uri(path)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(body)
                    .retrieve()
                    .onStatus(status -> status.isError(), (request, res) -> {
                        String errorBody = new String(res.getBody().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
                        throw new BusinessException("调用文本优化模型失败（HTTP " + res.getStatusCode().value()
                                + "）：" + truncate(errorBody, 500));
                    })
                    .body(String.class);
            JsonNode root = jsonMapper.readTree(response == null ? "{}" : response);
            String content = root.path("choices").path(0).path("message").path("content").asText("").trim();
            if (content.isEmpty()) {
                throw new BusinessException("文本优化模型未返回有效内容");
            }
            String optimized = PromptTextNormalizer.deduplicate(content);
            JsonNode usage = root.path("usage");
            long promptTokens = usage.path("prompt_tokens").asLong(0L);
            long completionTokens = usage.path("completion_tokens").asLong(0L);
            if (promptTokens <= 0 || completionTokens <= 0) {
                // 网关未返回 usage 时按字符估算，避免零扣费；正常千星响应均包含 usage
                log.warn("文本优化模型未返回完整 usage，改用字符估算 model={} usage={}",
                        aiProperties.getTextModel(), usage);
                promptTokens = promptTokens > 0 ? promptTokens
                        : TokenEstimator.estimate(systemPrompt + originText);
                completionTokens = completionTokens > 0 ? completionTokens
                        : TokenEstimator.estimate(content);
            }
            return new OptimizedPrompt(optimized, promptTokens, completionTokens);
        } catch (BusinessException ex) {
            throw ex;
        } catch (RestClientException ex) {
            throw new BusinessException("调用文本优化模型失败：" + describe(ex), ex);
        }
    }

    /** 串联异常链，避免 RestClient 只报 "I/O error: null" 看不到真实原因。 */
    private String describe(Throwable ex) {
        StringBuilder sb = new StringBuilder();
        Throwable current = ex;
        while (current != null) {
            if (!sb.isEmpty()) {
                sb.append(" <- ");
            }
            sb.append(current.getClass().getSimpleName());
            if (current.getMessage() != null && !current.getMessage().isBlank()) {
                sb.append(": ").append(current.getMessage());
            }
            current = current.getCause() == current ? null : current.getCause();
        }
        return truncate(sb.toString(), 600);
    }

    private String truncate(String text, int maxLength) {
        if (text == null) {
            return "";
        }
        return text.length() <= maxLength ? text : text.substring(0, maxLength);
    }
}
