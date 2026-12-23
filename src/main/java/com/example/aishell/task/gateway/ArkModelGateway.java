package com.example.aishell.task.gateway;

import com.example.aishell.common.BusinessException;
import com.example.aishell.config.AiProperties;
import com.example.aishell.model.AspectRatio;
import com.example.aishell.model.TaskType;
import com.example.aishell.record.MediaKind;
import com.example.aishell.task.AiTask;
import java.net.ProxySelector;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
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
 * 千星官方网关真实实现（app.ai.provider=live），baseUrl 为 .../laserStreamEr/00000000：
 * <ul>
 *   <li>图片：Seedream 同步接口 POST /api/v3/images/generations</li>
 *   <li>视频：Seedance 异步任务 POST /api/v3/contents/generations/tasks + GET .../tasks/{id}</li>
 *   <li>漫剧：与视频共用 Seedance 异步内容生成接口（app.ai.comic-model-id）</li>
 * </ul>
 */
public class ArkModelGateway implements ModelGateway {

    private static final Logger log = LoggerFactory.getLogger(ArkModelGateway.class);

    private final AiProperties aiProperties;
    private final JsonMapper jsonMapper;
    private final RestClient restClient;

    public ArkModelGateway(AiProperties aiProperties, JsonMapper jsonMapper) {
        this.aiProperties = aiProperties;
        this.jsonMapper = jsonMapper;
        String apiKey = aiProperties.getApiKey();
        if (apiKey == null || apiKey.isBlank()) {
            throw new IllegalStateException("实时 AI 模式必须配置 AI_API_KEY（或激活 local profile）");
        }
        int timeoutSeconds = Math.max(5, aiProperties.getTimeoutSeconds());
        // 显式直连，避免本机系统代理（如代理软件）拦截网关请求返回空响应 {}
        HttpClient httpClient = HttpClient.newBuilder()
                .proxy(ProxySelector.of(null))
                .connectTimeout(Duration.ofSeconds(Math.min(15, timeoutSeconds)))
                .build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(Duration.ofSeconds(timeoutSeconds));
        this.restClient = RestClient.builder()
                .baseUrl(trimTrailingSlash(aiProperties.getBaseUrl()))
                .requestFactory(requestFactory)
                .defaultHeader("Authorization", "Bearer " + apiKey)
                .build();
    }

    @Override
    public String name() {
        return "ark";
    }

    @Override
    public SubmitResult submit(AiTask task) {
        if (task.getTaskType() == TaskType.IMAGE) {
            return SubmitResult.immediate(submitImage(task));
        }
        AspectRatio ratio = AspectRatio.from(task.getAspectRatio());
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", task.getModelId());
        List<Map<String, Object>> content = new ArrayList<>();
        content.add(Map.of("type", "text", "text", task.getPrompt()));
        body.put("content", content);
        // 千星 Seedance 官方字段为 ratio（16:9 / 9:16 / 1:1 等），不是 aspect_ratio
        body.put("ratio", ratio.label());
        if (task.getDuration() != null) {
            body.put("duration", task.getDuration());
        }
        log.info("提交内容生成任务 taskId={} model={} path={}", task.getId(), task.getModelId(), videoPath());
        Map<String, Object> response = postJson(videoPath(), body);
        String providerTaskId = firstText(response, "id", "task_id", "taskId");
        if (providerTaskId.isBlank()) {
            throw new IllegalStateException("模型网关内容生成接口未返回任务ID，响应：" + truncate(response.toString(), 500));
        }
        return SubmitResult.async(providerTaskId);
    }

    private PollResult submitImage(AiTask task) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", task.getModelId());
        body.put("prompt", task.getPrompt());
        body.put("response_format", "url");
        body.put("size", AspectRatio.from(task.getAspectRatio()).size());
        body.put("watermark", false);
        log.info("提交图片生成任务 taskId={} model={} path={} size={}",
                task.getId(), task.getModelId(), imagePath(), body.get("size"));
        Map<String, Object> response = postJson(imagePath(), body);
        List<String> urls = extractUrls(response);
        if (urls.isEmpty()) {
            log.warn("图片生成接口未返回图片地址 taskId={} model={} response={}",
                    task.getId(), task.getModelId(), truncate(response.toString(), 500));
            return PollResult.failed("模型网关图片生成接口未返回图片地址，响应："
                    + truncate(response.toString(), 500) + "。" + imageModelHint());
        }
        List<GeneratedArtifact> artifacts = new ArrayList<>();
        int segmentNo = 1;
        for (String url : urls) {
            artifacts.add(GeneratedArtifact.image(segmentNo++, url, null, null, null, null));
        }
        return PollResult.succeeded(artifacts);
    }

    @Override
    public PollResult poll(AiTask task) {
        String providerTaskId = task.getProviderTaskId();
        if (providerTaskId == null || providerTaskId.isBlank()) {
            return PollResult.failed("缺少方舟任务ID");
        }
        Map<String, Object> response = getJson(videoPath() + "/" + providerTaskId);
        String status = firstText(response, "status", "task_status").toLowerCase(Locale.ROOT);
        switch (status) {
            case "queued", "pending", "running", "processing" -> {
                return PollResult.running();
            }
            case "failed", "canceled", "cancelled", "expired" -> {
                return PollResult.failed(extractErrorMessage(response, status));
            }
            case "succeeded", "success", "completed" -> {
                // 继续解析产物
            }
            default -> {
                log.warn("方舟任务返回未知状态 taskId={} status={}", task.getId(), status);
                return PollResult.running();
            }
        }
        List<String> urls = extractUrls(response);
        if (urls.isEmpty()) {
            return PollResult.failed("方舟任务已完成但未返回产物地址");
        }
        List<GeneratedArtifact> artifacts = new ArrayList<>();
        int segmentNo = 1;
        for (String url : urls) {
            if (task.getTaskType() == TaskType.COMIC) {
                MediaKind kind = guessComicMediaKind(url);
                artifacts.add(new GeneratedArtifact(segmentNo, kind, null, url, null,
                        task.getDuration(), null, null, null));
            } else {
                artifacts.add(GeneratedArtifact.video(segmentNo, url, null, null,
                        task.getDuration(), null, null));
            }
            segmentNo++;
        }
        return PollResult.succeeded(artifacts);
    }

    private Map<String, Object> postJson(String path, Map<String, Object> body) {
        try {
            String response = restClient.post()
                    .uri(path)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(body)
                    .retrieve()
                    .onStatus(status -> status.isError(), (request, res) -> {
                        throw errorResponse("调用模型网关失败", path, res);
                    })
                    .body(String.class);
            return parseObject(response);
        } catch (RestClientException ex) {
            throw new IllegalStateException("调用模型网关失败（" + path + "）：" + describe(ex), ex);
        }
    }

    private Map<String, Object> getJson(String path) {
        try {
            String response = restClient.get()
                    .uri(path)
                    .retrieve()
                    .onStatus(status -> status.isError(), (request, res) -> {
                        throw errorResponse("查询模型网关任务失败", path, res);
                    })
                    .body(String.class);
            return parseObject(response);
        } catch (RestClientException ex) {
            throw new IllegalStateException("查询模型网关任务失败（" + path + "）：" + describe(ex), ex);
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

    private BusinessException errorResponse(String prefix, String path,
                                            org.springframework.http.client.ClientHttpResponse res) throws java.io.IOException {
        String errorBody = new String(res.getBody().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        String message = prefix + "（HTTP " + res.getStatusCode().value() + "，" + path + "）："
                + truncate(extractUpstreamMessage(errorBody), 500);
        if (path.equals(imagePath())) {
            message += "。" + imageModelHint();
        }
        log.warn("{}", message);
        return new BusinessException(message);
    }

    /** 优先提取网关 error.message，避免把整段 JSON 直接堆到前端失败原因里。 */
    private String extractUpstreamMessage(String errorBody) {
        if (errorBody == null || errorBody.isBlank()) {
            return "空响应体";
        }
        try {
            JsonNode node = jsonMapper.readTree(errorBody);
            String upstream = node.path("error").path("message").asText("");
            if (upstream.isBlank()) {
                upstream = node.path("message").asText("");
            }
            if (!upstream.isBlank()) {
                return upstream + "（原始响应：" + truncate(errorBody, 300) + "）";
            }
        } catch (RuntimeException ignored) {
            // 非 JSON 响应直接展示原文
        }
        return errorBody;
    }

    private String imageModelHint() {
        return "当前千星账号未开通图片模型（如 dola-seedream-5-0-pro-260628），"
                + "请在千星平台「模型广场」开通 Seedream 图片模型后重试；"
                + "本地临时体验可设 AI_PROVIDER=mock";
    }

    private String truncate(String text, int maxLength) {
        if (text == null) {
            return "";
        }
        return text.length() <= maxLength ? text : text.substring(0, maxLength);
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> parseObject(String response) {
        if (response == null || response.isBlank()) {
            return Map.of();
        }
        JsonNode node = jsonMapper.readTree(response);
        if (node == null || !node.isObject()) {
            return Map.of();
        }
        return jsonMapper.convertValue(node, Map.class);
    }

    private String extractErrorMessage(Map<String, Object> response, String fallback) {
        Object error = response.get("error");
        if (error instanceof Map<?, ?> errorMap) {
            String message = firstText(errorMap, "message", "code");
            if (!message.isBlank()) {
                return message;
            }
        }
        String message = firstText(response, "message", "error_message");
        return message.isBlank() ? "方舟任务失败，状态：" + fallback : message;
    }

    private List<String> extractUrls(Map<String, Object> response) {
        List<String> urls = new ArrayList<>();
        collectFromContainer(response, urls);
        return urls.stream().filter(url -> !url.isBlank()).distinct().toList();
    }

    private void collectFromContainer(Object container, List<String> urls) {
        if (container instanceof String text) {
            if (looksLikeUrl(text)) {
                urls.add(text);
            }
            return;
        }
        if (container instanceof List<?> list) {
            for (Object item : list) {
                collectFromContainer(item, urls);
            }
            return;
        }
        if (container instanceof Map<?, ?> map) {
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                String key = String.valueOf(entry.getKey()).toLowerCase(Locale.ROOT);
                if (key.contains("prompt") || key.contains("error") || key.contains("message")) {
                    continue;
                }
                collectFromContainer(entry.getValue(), urls);
            }
        }
    }

    private boolean looksLikeUrl(String text) {
        return text.startsWith("http://") || text.startsWith("https://");
    }

    @SuppressWarnings("unchecked")
    private String firstText(Map<?, ?> map, String... keys) {
        for (String key : keys) {
            Object value = map.get(key);
            if (value != null && !String.valueOf(value).isBlank()) {
                return String.valueOf(value);
            }
        }
        return "";
    }

    private MediaKind guessComicMediaKind(String url) {
        String path = url.split("\\?")[0].toLowerCase(Locale.ROOT);
        if (path.endsWith(".png") || path.endsWith(".jpg") || path.endsWith(".jpeg")
                || path.endsWith(".webp") || path.endsWith(".gif")) {
            return MediaKind.IMAGE;
        }
        return MediaKind.VIDEO;
    }

    private String imagePath() {
        return aiProperties.getImagePath() == null ? "/api/v3/images/generations" : aiProperties.getImagePath();
    }

    private String videoPath() {
        return aiProperties.getVideoPath() == null ? "/api/v3/contents/generations/tasks" : aiProperties.getVideoPath();
    }

    private String trimTrailingSlash(String value) {
        if (value == null) {
            return "";
        }
        return value.endsWith("/") ? value.substring(0, value.length() - 1) : value;
    }
}
