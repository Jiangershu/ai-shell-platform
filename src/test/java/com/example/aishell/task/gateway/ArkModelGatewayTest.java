package com.example.aishell.task.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.aishell.config.AiProperties;
import com.example.aishell.model.TaskType;
import com.example.aishell.task.AiTask;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class ArkModelGatewayTest {

    private final JsonMapper jsonMapper = new JsonMapper();

    @Test
    void submitsVideoWithOfficialApiV3PathAndRatioField() throws Exception {
        AtomicReference<String> capturedPath = new AtomicReference<>();
        AtomicReference<String> capturedBody = new AtomicReference<>();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/v3/contents/generations/tasks", exchange -> {
            if ("POST".equals(exchange.getRequestMethod())) {
                capturedPath.set(exchange.getRequestURI().getPath());
                capturedBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
                respond(exchange, "{\"id\":\"qvideo-123\"}");
            } else {
                respond(exchange, """
                        {"id":"qvideo-123","status":"succeeded",
                         "content":{"video_url":"https://example.com/generated.mp4"}}
                        """);
            }
        });
        server.start();
        try {
            AiTask task = new AiTask();
            task.setTaskType(TaskType.VIDEO);
            task.setModelId("doubao-seedance-2-0-260128");
            task.setPrompt("夜晚的赛博朋克城市街道");
            task.setDuration(5);
            task.setAspectRatio("9:16");

            ArkModelGateway gateway = gateway(server);
            SubmitResult submitted = gateway.submit(task);

            assertThat(submitted.providerTaskId()).isEqualTo("qvideo-123");
            assertThat(capturedPath.get()).isEqualTo("/api/v3/contents/generations/tasks");
            assertThat(capturedBody.get()).contains("\"ratio\":\"9:16\"", "\"duration\":5",
                    "doubao-seedance-2-0-260128");
            assertThat(capturedBody.get()).doesNotContain("画面比例：");

            task.setProviderTaskId(submitted.providerTaskId());
            PollResult polled = gateway.poll(task);
            assertThat(polled.status()).isEqualTo(GatewayStatus.SUCCEEDED);
            assertThat(polled.artifacts()).hasSize(1);
            assertThat(polled.artifacts().get(0).sourceUrl()).isEqualTo("https://example.com/generated.mp4");
        } finally {
            server.stop(0);
        }
    }

    @Test
    void surfacesUpstreamModelNotEnabledErrorForImageGeneration() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/v3/images/generations", exchange -> respond(exchange, """
                {"error":{"message":"downstream_error_code=agent.AgModelServiceImpl.getAgModelCall.model.notfound1:模型配置不存在",
                 "type":"internal_error","code":"404"}}
                """, 404));
        server.start();
        try {
            ArkModelGateway gateway = gateway(server);
            AiTask task = imageTask();

            Throwable thrown = org.assertj.core.api.Assertions.catchThrowable(() -> gateway.submit(task));

            assertThat(thrown).hasMessageContaining("模型配置不存在")
                    .hasMessageContaining("未开通图片模型")
                    .hasMessageContaining("AI_PROVIDER=mock");
        } finally {
            server.stop(0);
        }
    }

    @Test
    void explainsEmptyImageResponse() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/v3/images/generations", exchange -> respond(exchange, "{}", 200));
        server.start();
        try {
            ArkModelGateway gateway = gateway(server);
            PollResult result = gateway.submit(imageTask()).immediateResult();

            assertThat(result.status()).isEqualTo(GatewayStatus.FAILED);
            assertThat(result.errorMessage()).contains("未返回图片地址")
                    .contains("未开通图片模型");
        } finally {
            server.stop(0);
        }
    }

    private AiTask imageTask() {
        AiTask task = new AiTask();
        task.setId(17L);
        task.setTaskType(TaskType.IMAGE);
        task.setModelId("dola-seedream-5-0-pro-260628");
        task.setPrompt("夜晚的赛博朋克城市街道");
        task.setAspectRatio("16:9");
        return task;
    }

    private ArkModelGateway gateway(HttpServer server) {
        AiProperties properties = new AiProperties();
        properties.setApiKey("test-key");
        properties.setBaseUrl("http://127.0.0.1:" + server.getAddress().getPort());
        return new ArkModelGateway(properties, jsonMapper);
    }

    private void respond(com.sun.net.httpserver.HttpExchange exchange, String body) throws java.io.IOException {
        respond(exchange, body, 200);
    }

    private void respond(com.sun.net.httpserver.HttpExchange exchange, String body, int status) throws java.io.IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        try (var out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }
}
