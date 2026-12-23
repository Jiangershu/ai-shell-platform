package com.example.aishell.task.gateway;

import com.example.aishell.config.AiProperties;
import com.example.aishell.model.AspectRatio;
import com.example.aishell.model.TaskType;
import com.example.aishell.record.MediaKind;
import com.example.aishell.task.AiTask;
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
 * 千星 OpenAI 兼容网关真实实现（app.ai.provider=live）：
 * <ul>
 *   <li>图片：Seedream 同步接口 POST /images/generations</li>
 *   <li>视频：Seedance 异步任务 POST /contents/generations/tasks + GET /contents/generations/tasks/{id}</li>
 *   <li>漫剧：统一路由到 Managed Agent 模型（app.ai.comic-model-id），按异步内容生成任务提交与轮询</li>
 * </ul>
 * 不同方舟模型版本的参数可能略有差异，可在 submit 中按需调整请求字段。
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
            throw new IllegalStateException("APP.AI.PROVIDER=ark 时必须配置 ARK_API_KEY");
        }
        int timeoutSeconds = Math.max(5, aiProperties.getTimeoutSeconds());
        HttpClient httpClient = HttpClient.newBuilder()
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
        // 视频/漫剧接口未统一提供比例字段，将比例约束写入文本，兼容不同方舟模型版本
        String promptWithRatio = task.getPrompt() + "。画面比例：" + ratio.label()
                + "（约 " + ratio.size() + "）";
        content.add(Map.of("type", "text", "text", promptWithRatio));
        body.put("content", content);
        if (task.getDuration() != null) {
            body.put("duration", task.getDuration());
        }
        Map<String, Object> response = postJson(videoPath(), body);
        String providerTaskId = firstText(response, "id", "task_id", "taskId");
        if (providerTaskId.isBlank()) {
            throw new IllegalStateException("方舟内容生成接口未返回任务ID");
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
        Map<String, Object> response = postJson(imagePath(), body);
        List<String> urls = extractUrls(response, TaskType.IMAGE);
        if (urls.isEmpty()) {
            return PollResult.failed("方舟图片生成接口未返回图片地址");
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
        List<String> urls = extractUrls(response, task.getTaskType());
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
                    .body(String.class);
            return parseObject(response);
        } catch (RestClientException ex) {
            throw new IllegalStateException("调用方舟接口失败（" + path + "）：" + ex.getMessage(), ex);
        }
    }

    private Map<String, Object> getJson(String path) {
        try {
            String response = restClient.get()
                    .uri(path)
                    .retrieve()
                    .body(String.class);
            return parseObject(response);
        } catch (RestClientException ex) {
            throw new IllegalStateException("查询方舟任务失败（" + path + "）：" + ex.getMessage(), ex);
        }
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

    @SuppressWarnings("unchecked")
    private List<String> extractUrls(Map<String, Object> response, TaskType taskType) {
        List<String> urls = new ArrayList<>();
        collectUrl(response.get("url"), urls);
        collectUrl(response.get("video_url"), urls);
        collectUrl(response.get("image_url"), urls);
        collectFromContainer(response.get("data"), urls);
        collectFromContainer(response.get("output"), urls);
        collectFromContainer(response.get("content"), urls);
        collectFromContainer(response.get("result"), urls);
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
            for (String key : List.of("url", "video_url", "video_urls", "image_url", "image_urls", "images", "videos")) {
                collectFromContainer(map.get(key), urls);
            }
        }
    }

    private void collectUrl(Object value, List<String> urls) {
        if (value instanceof String text && looksLikeUrl(text)) {
            urls.add(text);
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
        return aiProperties.getImagePath() == null ? "/images/generations" : aiProperties.getImagePath();
    }

    private String videoPath() {
        return aiProperties.getVideoPath() == null ? "/contents/generations/tasks" : aiProperties.getVideoPath();
    }

    private String trimTrailingSlash(String value) {
        if (value == null) {
            return "";
        }
        return value.endsWith("/") ? value.substring(0, value.length() - 1) : value;
    }
}
