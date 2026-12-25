package com.example.aishell.prompt;

import com.example.aishell.common.BusinessException;
import com.example.aishell.config.AiProperties;
import com.example.aishell.model.ModelCatalog;
import com.example.aishell.model.ModelSpec;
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
 * 基于 kimi-k3.1-pro 的漫剧分镜规划：按场景/情绪单元输出非均分分镜表。
 * 模型返回非法 JSON 或不符合时长约束时降级为均分配平，不影响用户正常优化流程。
 */
public class ArkComicStoryboardPlanner implements ComicStoryboardPlanner {

    private static final Logger log = LoggerFactory.getLogger(ArkComicStoryboardPlanner.class);

    private static final String SYSTEM_PROMPT = """
            你是漫剧分镜脚本规划助手。请把用户给出的漫剧设定拆分成 1-%d 个连续分镜，输出严格 JSON：
            {"segments":[{"no":1,"duration":5,"shot":"景别与镜头运动","action":"动作/台词/情绪","prompt":"本镜专属画面描述"}]}
            要求：
            1. duration 为 %d-%d 秒的整数，所有分镜 duration 之和必须严格等于 %d 秒；
            2. 按场景、情绪或叙事节奏拆分，允许非均分（例如 10 秒 + 5 秒），不要机械均分；
            3. prompt 只写本镜特有的景别、动作、镜头运动与情绪，不要重复角色外貌、场景、光影等全局设定；
            4. 相邻分镜的动作与视线首尾衔接，便于连续播放成漫剧；
            5. no 从 1 连续递增；只输出 JSON，不要 Markdown 代码块或解释文字。""";

    private final AiProperties aiProperties;
    private final JsonMapper jsonMapper;
    private final RestClient restClient;

    public ArkComicStoryboardPlanner(AiProperties aiProperties, JsonMapper jsonMapper) {
        this.aiProperties = aiProperties;
        this.jsonMapper = jsonMapper;
        if (aiProperties.getApiKey() == null || aiProperties.getApiKey().isBlank()) {
            throw new IllegalStateException("实时 AI 模式必须配置 AI_API_KEY（或激活 local profile）");
        }
        if (aiProperties.getTextModel() == null || aiProperties.getTextModel().isBlank()) {
            throw new IllegalStateException("实时 AI 模式必须配置 AI_TEXT_MODEL");
        }
        int timeoutSeconds = Math.max(5, aiProperties.getTimeoutSeconds());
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
    public PlanResult plan(String originText, String optimizedText, ModelSpec spec,
                           int totalDuration, int targetSegmentDuration, String aspectRatio) {
        int cap = Math.min(Storyboard.MAX_SEGMENT_SECONDS, ModelCatalog.maxDurationByModelId(spec.modelId()));
        String systemPrompt = SYSTEM_PROMPT.formatted(
                Storyboard.MAX_SEGMENT_COUNT, Storyboard.MIN_SEGMENT_SECONDS,
                cap, totalDuration);
        String userPrompt = "总时长：" + totalDuration + " 秒；参考单镜时长：" + targetSegmentDuration
                + " 秒；画幅比例：" + aspectRatio + "；\n漫剧设定：\n" + optimizedText;
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", aiProperties.getTextModel());
        body.put("messages", List.of(
                Map.of("role", "system", "content", systemPrompt),
                Map.of("role", "user", "content", userPrompt)));

        String path = aiProperties.getChatPath() == null ? "/v1/chat/completions" : aiProperties.getChatPath();
        log.info("调用文本模型规划漫剧分镜 model={} path={} totalDuration={}", aiProperties.getTextModel(), path, totalDuration);
        try {
            String response = restClient.post()
                    .uri(path)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(body)
                    .retrieve()
                    .onStatus(status -> status.isError(), (request, res) -> {
                        String errorBody = new String(res.getBody().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
                        throw new BusinessException("调用分镜规划模型失败（HTTP " + res.getStatusCode().value()
                                + "）：" + truncate(errorBody, 400));
                    })
                    .body(String.class);
            JsonNode root = jsonMapper.readTree(response == null ? "{}" : response);
            String content = root.path("choices").path(0).path("message").path("content").asText("").trim();
            JsonNode usage = root.path("usage");
            long promptTokens = usage.path("prompt_tokens").asLong(0L);
            long completionTokens = usage.path("completion_tokens").asLong(0L);
            if (promptTokens <= 0 || completionTokens <= 0) {
                promptTokens = promptTokens > 0 ? promptTokens : TokenEstimator.estimate(systemPrompt + userPrompt);
                completionTokens = completionTokens > 0 ? completionTokens : TokenEstimator.estimate(content);
            }
            Storyboard.Plan plan = parsePlan(content, totalDuration, targetSegmentDuration, cap);
            return new PlanResult(plan, promptTokens, completionTokens);
        } catch (BusinessException ex) {
            throw ex;
        } catch (RestClientException ex) {
            throw new BusinessException("调用分镜规划模型失败：" + describe(ex), ex);
        }
    }

    private Storyboard.Plan parsePlan(String content, int totalDuration, int targetSegmentDuration, int cap) {
        try {
            String json = extractJson(content);
            JsonNode root = jsonMapper.readTree(json);
            JsonNode array = root.has("segments") ? root.path("segments") : root.path("items");
            if (!array.isArray() || array.isEmpty() || array.size() > Storyboard.MAX_SEGMENT_COUNT) {
                throw new IllegalArgumentException("segments 数量不合法");
            }
            List<Storyboard.Segment> items = new ArrayList<>();
            int sum = 0;
            for (int i = 0; i < array.size(); i++) {
                JsonNode node = array.get(i);
                int duration = node.path("duration").asInt(-1);
                String prompt = node.path("prompt").asText("").trim();
                if (duration < Storyboard.MIN_SEGMENT_SECONDS || duration > cap || prompt.isEmpty()) {
                    throw new IllegalArgumentException("第 " + (i + 1) + " 镜时长或描述不合法");
                }
                sum += duration;
                items.add(new Storyboard.Segment(i + 1, duration, prompt));
            }
            if (sum != totalDuration) {
                throw new IllegalArgumentException("分镜时长之和 " + sum + " != 总时长 " + totalDuration);
            }
            return new Storyboard.Plan(items, "AI_STORYBOARD");
        } catch (RuntimeException ex) {
            log.warn("分镜规划模型返回不可用结果，降级为均分方案：{}", ex.getMessage());
            return Storyboard.even(totalDuration, targetSegmentDuration, cap);
        }
    }

    private String extractJson(String content) {
        String stripped = content.replaceFirst("(?s)^.*?```(?:json)?\\s*", "")
                .replaceFirst("(?s)\\s*```.*$", "").trim();
        int start = stripped.indexOf('{');
        int end = stripped.lastIndexOf('}');
        if (start < 0 || end <= start) {
            throw new IllegalArgumentException("未找到 JSON 对象");
        }
        return stripped.substring(start, end + 1);
    }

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
        return truncate(sb.toString(), 500);
    }

    private String truncate(String text, int maxLength) {
        if (text == null) {
            return "";
        }
        return text.length() <= maxLength ? text : text.substring(0, maxLength);
    }
}
