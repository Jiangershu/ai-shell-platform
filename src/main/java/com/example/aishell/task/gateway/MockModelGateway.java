package com.example.aishell.task.gateway;

import com.example.aishell.config.AiProperties;
import com.example.aishell.model.AspectRatio;
import com.example.aishell.model.TaskType;
import com.example.aishell.record.MediaKind;
import com.example.aishell.task.AiTask;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 本地模拟模型网关：无需 ARK_API_KEY 即可跑通「提交 → 轮询 → 产物转存 → 历史记录」全流程。
 * 模拟产物为 SVG 预览图（视频/漫剧同样以 SVG 预览代替真实 MP4，便于本地直接展示）。
 */
@Component
@ConditionalOnProperty(prefix = "app.ai", name = "provider", havingValue = "mock", matchIfMissing = true)
public class MockModelGateway implements ModelGateway {

    private final AiProperties aiProperties;
    private final JsonMapper jsonMapper;
    private final Map<String, Long> submittedAt = new ConcurrentHashMap<>();

    public MockModelGateway(AiProperties aiProperties, JsonMapper jsonMapper) {
        this.aiProperties = aiProperties;
        this.jsonMapper = jsonMapper;
    }

    @Override
    public String name() {
        return "mock";
    }

    @Override
    public SubmitResult submit(AiTask task) {
        String providerTaskId = "mock-" + task.getTaskType().name().toLowerCase() + "-"
                + task.getId() + "-" + UUID.randomUUID().toString().substring(0, 8);
        submittedAt.put(providerTaskId, System.currentTimeMillis());
        return SubmitResult.async(providerTaskId);
    }

    @Override
    public PollResult poll(AiTask task) {
        String providerTaskId = task.getProviderTaskId();
        long startedAt = providerTaskId == null ? 0L : submittedAt.getOrDefault(providerTaskId, 0L);
        if (System.currentTimeMillis() - startedAt < aiProperties.getMockPollDelayMs()) {
            return PollResult.running();
        }
        if (providerTaskId != null) {
            submittedAt.remove(providerTaskId);
        }
        AspectRatio ratio = AspectRatio.from(task.getAspectRatio());
        List<GeneratedArtifact> artifacts = new ArrayList<>();
        switch (task.getTaskType()) {
            case IMAGE -> artifacts.add(GeneratedArtifact.image(
                    1, null, renderSvg(task, 1, 1, "image/svg+xml 占位预览"),
                    "image/svg+xml", ratio.width(), ratio.height()));
            case VIDEO -> artifacts.add(GeneratedArtifact.video(
                    1, null, renderSvg(task, 1, 1, "视频分镜预览"),
                    "image/svg+xml", task.getDuration(), ratio.width(), ratio.height()));
            case COMIC -> {
                int segments = comicSegments(task);
                int segmentDuration = comicSegmentDuration(task);
                for (int i = 1; i <= segments; i++) {
                    artifacts.add(GeneratedArtifact.video(
                            i, null, renderSvg(task, i, segments, "分镜视频片段预览"),
                            "image/svg+xml", segmentDuration, ratio.width(), ratio.height()));
                }
            }
        }
        return PollResult.succeeded(artifacts);
    }

    private int comicSegments(AiTask task) {
        JsonNode extra = readExtra(task);
        int segments = extra.path("segments").asInt(3);
        return Math.max(1, Math.min(8, segments));
    }

    private int comicSegmentDuration(AiTask task) {
        JsonNode extra = readExtra(task);
        int segmentDuration = extra.path("segmentDuration").asInt(5);
        return Math.max(2, Math.min(30, segmentDuration));
    }

    private JsonNode readExtra(AiTask task) {
        if (task.getExtraJson() == null || task.getExtraJson().isBlank()) {
            return jsonMapper.readTree("{}");
        }
        try {
            return jsonMapper.readTree(task.getExtraJson());
        } catch (RuntimeException ex) {
            return jsonMapper.readTree("{}");
        }
    }

    private byte[] renderSvg(AiTask task, int segmentNo, int segments, String subtitle) {
        boolean image = task.getTaskType() == TaskType.IMAGE;
        AspectRatio ratio = AspectRatio.from(task.getAspectRatio());
        int width = ratio.width();
        int height = ratio.height();
        int hue = (int) Math.floorMod(task.getId() * 47 + segmentNo * 70, 360);
        String title = switch (task.getTaskType()) {
            case IMAGE -> "Seedream 文生图片 · Mock 预览";
            case VIDEO -> "Seedance 文生视频 · Mock 预览";
            case COMIC -> "漫剧分镜 " + segmentNo + " / " + segments + " · Mock 预览";
        };
        String prompt = escapeXml(shorten(task.getPrompt(), 72));
        String timeLabel = task.getDuration() == null ? "" : " · 时长 " + task.getDuration() + " 秒";
        String meta = escapeXml(task.getModelVersion() + " / " + task.getModelId()
                + " · " + ratio.label() + " " + ratio.size() + timeLabel);
        String svg = """
                <svg xmlns="http://www.w3.org/2000/svg" width="%d" height="%d" viewBox="0 0 %d %d">
                  <defs>
                    <linearGradient id="bg" x1="0" y1="0" x2="1" y2="1">
                      <stop offset="0%%" stop-color="hsl(%d, 62%%, 16%%)"/>
                      <stop offset="0.55%%" stop-color="hsl(%d, 68%%, 30%%)"/>
                      <stop offset="1%%" stop-color="hsl(%d, 76%%, 46%%)"/>
                    </linearGradient>
                    <radialGradient id="glow" cx="0.78" cy="0.22" r="0.55">
                      <stop offset="0%%" stop-color="hsla(%d, 90%%, 72%%, 0.85)"/>
                      <stop offset="1%%" stop-color="hsla(%d, 90%%, 60%%, 0)"/>
                    </radialGradient>
                  </defs>
                  <rect width="100%%" height="100%%" fill="url(#bg)"/>
                  <rect width="100%%" height="100%%" fill="url(#glow)"/>
                  <circle cx="%d" cy="%d" r="%d" fill="hsla(%d, 85%%, 70%%, 0.16)"/>
                  <circle cx="%d" cy="%d" r="%d" fill="hsla(%d, 85%%, 78%%, 0.12)"/>
                  <rect x="56" y="56" width="%d" height="%d" rx="28" fill="rgba(2, 6, 23, 0.34)" stroke="rgba(226, 232, 240, 0.22)"/>
                  <text x="96" y="132" fill="#e2e8f0" font-size="34" font-family="'Microsoft YaHei', 'PingFang SC', sans-serif">%s</text>
                  <text x="96" y="%d" fill="#ffffff" font-size="46" font-weight="600" font-family="'Microsoft YaHei', 'PingFang SC', sans-serif">%s</text>
                  <text x="96" y="%d" fill="#cbd5e1" font-size="28" font-family="'Microsoft YaHei', 'PingFang SC', sans-serif">%s</text>
                  <text x="96" y="%d" fill="#94a3b8" font-size="26" font-family="'Microsoft YaHei', 'PingFang SC', sans-serif">%s · Mock 模拟产物，正式环境由火山方舟生成</text>
                  <text x="96" y="%d" fill="#5eead4" font-size="26" font-family="'Microsoft YaHei', 'PingFang SC', sans-serif">%s</text>
                </svg>
                """.formatted(
                width, height, width, height,
                hue, (hue + 40) % 360, (hue + 80) % 360, (hue + 60) % 360, (hue + 90) % 360,
                width - 220, 200, 220, hue,
                width - 520, height - 260, 180, (hue + 120) % 360,
                width - 112, height - 112,
                escapeXml(title),
                height - 380, prompt,
                height - 316, escapeXml(subtitle),
                height - 252, meta,
                height - 150, image ? "文生图片" : (task.getTaskType() == TaskType.COMIC ? "漫剧分镜 " + segmentNo : "文生视频"));
        return svg.getBytes(StandardCharsets.UTF_8);
    }

    private String shorten(String text, int maxLength) {
        if (text == null) {
            return "";
        }
        String singleLine = text.replaceAll("\\s+", " ").trim();
        return singleLine.length() <= maxLength ? singleLine : singleLine.substring(0, maxLength) + "…";
    }

    private String escapeXml(String text) {
        if (text == null) {
            return "";
        }
        return text.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;")
                .replace("'", "&apos;");
    }
}
