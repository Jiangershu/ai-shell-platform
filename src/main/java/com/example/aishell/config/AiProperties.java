package com.example.aishell.config;

import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "app.ai")
public class AiProperties {

    /** mock：本地模拟生成；ark：火山方舟真实模型网关。 */
    private String provider = "mock";
    /** 提示词优化器单独开关：为空时跟随 provider，可设为 ark 让优化走 AI 而生成仍用 mock。 */
    private String optimizerProvider = "";
    private String apiKey = "";
    private String baseUrl = "https://token.soar.qjclouds.cn/laserStreamEr/00000000";
    private String textModel = "";
    /** 兼容旧配置：漫剧现按所选版本统一走 app.ai.models 映射，此字段不再决定实际调用模型。 */
    private String comicModelId = "doubao-seedance-2-5-260628";
    private int timeoutSeconds = 60;
    /** 异步生成任务总超时时间（秒），默认 30 分钟。 */
    private long taskTimeoutSeconds = 1800;
    /** mock 模式模拟生成耗时，便于前端观察 QUEUED → RUNNING → SUCCEEDED。 */
    private long mockPollDelayMs = 1500;
    /** 版本标识 → 真实模型ID 覆盖配置。 */
    private Map<String, String> models = new LinkedHashMap<>();
    /** 千星官方端点路径，便于网关路径差异时覆盖。 */
    private String chatPath = "/v1/chat/completions";
    private String imagePath = "/api/v3/images/generations";
    private String videoPath = "/api/v3/contents/generations/tasks";
    /** 文字生成图片专用网关：与视频/漫剧、优化模型分离，留空时仍走千星图片接口。 */
    private Image image = new Image();

    public String getProvider() {
        return provider;
    }

    public void setProvider(String provider) {
        this.provider = provider;
    }

    public String getOptimizerProvider() {
        return optimizerProvider;
    }

    public void setOptimizerProvider(String optimizerProvider) {
        this.optimizerProvider = optimizerProvider;
    }

    public String getApiKey() {
        return apiKey;
    }

    public void setApiKey(String apiKey) {
        this.apiKey = apiKey;
    }

    public String getBaseUrl() {
        return baseUrl;
    }

    public void setBaseUrl(String baseUrl) {
        this.baseUrl = baseUrl;
    }

    public String getTextModel() {
        return textModel;
    }

    public void setTextModel(String textModel) {
        this.textModel = textModel;
    }

    public String getComicModelId() {
        return comicModelId;
    }

    public void setComicModelId(String comicModelId) {
        this.comicModelId = comicModelId;
    }

    public int getTimeoutSeconds() {
        return timeoutSeconds;
    }

    public void setTimeoutSeconds(int timeoutSeconds) {
        this.timeoutSeconds = timeoutSeconds;
    }

    public long getTaskTimeoutSeconds() {
        return taskTimeoutSeconds;
    }

    public void setTaskTimeoutSeconds(long taskTimeoutSeconds) {
        this.taskTimeoutSeconds = taskTimeoutSeconds;
    }

    public long getMockPollDelayMs() {
        return mockPollDelayMs;
    }

    public void setMockPollDelayMs(long mockPollDelayMs) {
        this.mockPollDelayMs = mockPollDelayMs;
    }

    public Map<String, String> getModels() {
        return models;
    }

    public void setModels(Map<String, String> models) {
        this.models = models;
    }

    public String getChatPath() {
        return chatPath;
    }

    public void setChatPath(String chatPath) {
        this.chatPath = chatPath;
    }

    public String getImagePath() {
        return imagePath;
    }

    public void setImagePath(String imagePath) {
        this.imagePath = imagePath;
    }

    public String getVideoPath() {
        return videoPath;
    }

    public void setVideoPath(String videoPath) {
        this.videoPath = videoPath;
    }

    public Image getImage() {
        return image;
    }

    public void setImage(Image image) {
        this.image = image;
    }

    /** 文字生成图片独立配置（OpenAI 兼容 /images/generations，支持 url 与 b64_json）。 */
    public static class Image {

        private String baseUrl = "";
        private String apiKey = "";
        private String model = "gpt-image-2";
        private String path = "/images/generations";

        public boolean isEnabled() {
            return baseUrl != null && !baseUrl.isBlank() && apiKey != null && !apiKey.isBlank();
        }

        public String getBaseUrl() {
            return baseUrl;
        }

        public void setBaseUrl(String baseUrl) {
            this.baseUrl = baseUrl;
        }

        public String getApiKey() {
            return apiKey;
        }

        public void setApiKey(String apiKey) {
            this.apiKey = apiKey;
        }

        public String getModel() {
            return model;
        }

        public void setModel(String model) {
            this.model = model;
        }

        public String getPath() {
            return path;
        }

        public void setPath(String path) {
            this.path = path;
        }
    }
}
