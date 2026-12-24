package com.example.aishell.task.gateway;

import com.example.aishell.common.BusinessException;
import com.example.aishell.config.AiProperties;
import com.example.aishell.model.AspectRatio;
import com.example.aishell.model.TaskType;
import com.example.aishell.task.AiTask;
import java.net.ProxySelector;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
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
 * 文字生成图片专用网关：仅当 app.ai.image.base-url 与 api-key 均配置时接管 IMAGE 任务，
 * 通过 OpenAI 兼容 /images/generations 调用（如 gpt-image-2），支持 url 与 b64_json 返回；
 * 视频、漫剧及其余任务全部委托原千星网关，AI 优化提示词不受影响。
 */
public class DelegatingImageModelGateway implements ModelGateway {

    private final AiProperties properties;
    private final JsonMapper jsonMapper;
    private final ModelGateway delegate;
    private final RestClient imageClient;

    public DelegatingImageModelGateway(AiProperties properties, JsonMapper jsonMapper, ModelGateway delegate) {
        this.properties = properties;
        this.jsonMapper = jsonMapper;
        this.delegate = delegate;
        AiProperties.Image image = properties.getImage();
        if (image != null && image.isEnabled()) {
            int timeoutSeconds = Math.max(5, properties.getTimeoutSeconds());
            HttpClient httpClient = HttpClient.newBuilder()
                    .proxy(ProxySelector.of(null))
                    .connectTimeout(Duration.ofSeconds(Math.min(15, timeoutSeconds)))
                    .build();
            JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
            requestFactory.setReadTimeout(Duration.ofSeconds(timeoutSeconds));
            String baseUrl = image.getBaseUrl().trim();
            this.imageClient = RestClient.builder()
                    .baseUrl(baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl)
                    .requestFactory(requestFactory)
                    .defaultHeader("Authorization", "Bearer " + image.getApiKey().trim())
                    .build();
        } else {
            this.imageClient = null;
        }
    }

    @Override
    public String name() {
        return imageClient == null ? delegate.name() : "image-standalone";
    }

    @Override
    public SubmitResult submit(AiTask task) {
        if (imageClient == null || task.getTaskType() != TaskType.IMAGE) {
            return delegate.submit(task);
        }
        return SubmitResult.immediate(submitImage(task));
    }

    @Override
    public PollResult poll(AiTask task) {
        return delegate.poll(task);
    }

    private PollResult submitImage(AiTask task) {
        AiProperties.Image image = properties.getImage();
        AspectRatio ratio = AspectRatio.from(task.getAspectRatio());
        String path = image.getPath() == null || image.getPath().isBlank()
                ? "/images/generations" : image.getPath();
        String model = image.getModel() == null || image.getModel().isBlank()
                ? "gpt-image-2" : image.getModel().trim();
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", model);
        body.put("prompt", task.getPrompt());
        body.put("n", 1);
        // 该中转站图片接口要求显式指定 response_format，否则上游会返回 403 upstream_error
        body.put("response_format", "url");
        body.put("size", ratio.size());
        String response;
        try {
            response = imageClient.post()
                    .uri(path)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(body)
                    .retrieve()
                    .onStatus(status -> status.isError(), (request, res) -> {
                        String errorBody = new String(res.getBody().readAllBytes(), StandardCharsets.UTF_8);
                        throw new BusinessException("调用文字生成图片模型失败（HTTP "
                                + res.getStatusCode().value() + "）：" + truncate(extractError(errorBody), 500));
                    })
                    .body(String.class);
        } catch (RestClientException ex) {
            throw new IllegalStateException("调用文字生成图片模型失败：" + describe(ex), ex);
        }
        List<GeneratedArtifact> artifacts = extractArtifacts(response, ratio);
        if (artifacts.isEmpty()) {
            return PollResult.failed("文字生成图片模型未返回图片数据，响应：" + truncate(response, 300));
        }
        return PollResult.succeeded(artifacts);
    }

    private List<GeneratedArtifact> extractArtifacts(String response, AspectRatio ratio) {
        List<GeneratedArtifact> artifacts = new ArrayList<>();
        JsonNode root = jsonMapper.readTree(response);
        if (root == null || !root.path("data").isArray()) {
            return artifacts;
        }
        int segmentNo = 1;
        for (JsonNode item : root.path("data")) {
            Integer width = item.path("width").isNumber() ? item.path("width").asInt() : ratio.width();
            Integer height = item.path("height").isNumber() ? item.path("height").asInt() : ratio.height();
            String url = item.path("url").asText("");
            if (!url.isBlank()) {
                artifacts.add(GeneratedArtifact.image(segmentNo++, url, null, "image/png", width, height));
                continue;
            }
            String base64 = item.path("b64_json").asText("");
            if (!base64.isBlank()) {
                byte[] bytes = Base64.getDecoder().decode(base64);
                artifacts.add(GeneratedArtifact.image(segmentNo++, null, bytes, "image/png", width, height));
            }
        }
        return artifacts;
    }

    private String extractError(String errorBody) {
        try {
            JsonNode node = jsonMapper.readTree(errorBody);
            if (node != null) {
                String message = node.path("error").path("message").asText("");
                if (message.isBlank()) {
                    message = node.path("message").asText("");
                }
                if (!message.isBlank()) {
                    return message + "（原始响应：" + truncate(errorBody, 300) + "）";
                }
            }
        } catch (RuntimeException ignored) {
            // 非 JSON 响应直接展示原文
        }
        return errorBody;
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
        return truncate(sb.toString(), 600);
    }

    private String truncate(String text, int maxLength) {
        if (text == null) {
            return "";
        }
        return text.length() <= maxLength ? text : text.substring(0, maxLength);
    }
}
