package com.example.aishell.task.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.aishell.config.AiProperties;
import com.example.aishell.model.TaskType;
import com.example.aishell.task.AiTask;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class DelegatingImageModelGatewayTest {

    private final JsonMapper jsonMapper = new JsonMapper();

    @Test
    void routesImageToStandaloneGatewayAndVideoToArk() throws Exception {
        AtomicReference<String> imageBody = new AtomicReference<>();
        AtomicReference<String> imageAuth = new AtomicReference<>();
        HttpServer imageServer = server("/images/generations", exchange -> {
            imageBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            imageAuth.set(exchange.getRequestHeaders().getFirst("Authorization"));
            return "{\"created\":1798017600,\"data\":[{\"url\":\"https://example.com/a.png\","
                    + "\"width\":1280,\"height\":720}]}";
        });
        HttpServer arkServer = server("/api/v3/contents/generations/tasks", exchange -> "{\"id\":\"qvideo-1\"}");
        imageServer.start();
        arkServer.start();
        try {
            DelegatingImageModelGateway gateway = gateway(imageServer, arkServer);

            PollResult image = gateway.submit(imageTask()).immediateResult();
            assertThat(image.status()).isEqualTo(GatewayStatus.SUCCEEDED);
            assertThat(image.artifacts()).hasSize(1);
            assertThat(image.artifacts().get(0).sourceUrl()).isEqualTo("https://example.com/a.png");
            assertThat(image.artifacts().get(0).width()).isEqualTo(1280);
            assertThat(image.artifacts().get(0).height()).isEqualTo(720);
            assertThat(imageAuth.get()).isEqualTo("Bearer test-image-key");
            assertThat(imageBody.get()).contains("\"model\":\"gpt-image-2\"",
                    "\"response_format\":\"url\"", "\"size\":\"1280x720\"");

            AiTask video = new AiTask();
            video.setTaskType(TaskType.VIDEO);
            video.setModelId("doubao-seedance-2-0-260128");
            video.setPrompt("海边的日落");
            video.setAspectRatio("9:16");
            video.setDuration(5);
            SubmitResult submitted = gateway.submit(video);
            assertThat(submitted.providerTaskId()).isEqualTo("qvideo-1");
        } finally {
            imageServer.stop(0);
            arkServer.stop(0);
        }
    }

    @Test
    void supportsBase64ImageResponse() throws Exception {
        byte[] png = "fake-png-content".getBytes(StandardCharsets.UTF_8);
        String encoded = Base64.getEncoder().encodeToString(png);
        HttpServer imageServer = server("/images/generations", exchange ->
                "{\"data\":[{\"b64_json\":\"" + encoded + "\",\"width\":1024,\"height\":1024}]}");
        HttpServer arkServer = server("/api/v3/contents/generations/tasks", exchange -> "{}");
        imageServer.start();
        arkServer.start();
        try {
            PollResult result = gateway(imageServer, arkServer).submit(imageTask()).immediateResult();
            assertThat(result.status()).isEqualTo(GatewayStatus.SUCCEEDED);
            assertThat(result.artifacts()).hasSize(1);
            assertThat(result.artifacts().get(0).sourceUrl()).isNull();
            assertThat(result.artifacts().get(0).content()).isEqualTo(png);
            assertThat(result.artifacts().get(0).contentType()).isEqualTo("image/png");
        } finally {
            imageServer.stop(0);
            arkServer.stop(0);
        }
    }

    @Test
    void fallsBackToArkWhenImageGatewayNotConfigured() throws Exception {
        AtomicReference<String> arkImageBody = new AtomicReference<>();
        HttpServer imageServer = server("/images/generations", exchange -> "{}");
        HttpServer arkServer = server("/api/v3/images/generations", exchange -> {
            arkImageBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            return "{\"data\":[{\"url\":\"https://example.com/ark.png\"}]}";
        });
        imageServer.start();
        arkServer.start();
        try {
            AiProperties properties = new AiProperties();
            properties.setApiKey("ark-key");
            properties.setBaseUrl("http://127.0.0.1:" + arkServer.getAddress().getPort());
            ArkModelGateway ark = new ArkModelGateway(properties, jsonMapper);
            DelegatingImageModelGateway gateway = new DelegatingImageModelGateway(properties, jsonMapper, ark);
            assertThat(gateway.name()).isEqualTo("ark");

            PollResult result = gateway.submit(imageTask()).immediateResult();
            assertThat(result.status()).isEqualTo(GatewayStatus.SUCCEEDED);
            assertThat(result.artifacts().get(0).sourceUrl()).isEqualTo("https://example.com/ark.png");
            assertThat(arkImageBody.get()).contains("dola-seedream-5-0-pro-260628");
        } finally {
            imageServer.stop(0);
            arkServer.stop(0);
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

    private DelegatingImageModelGateway gateway(HttpServer imageServer, HttpServer arkServer) {
        AiProperties properties = new AiProperties();
        properties.setApiKey("ark-key");
        properties.setBaseUrl("http://127.0.0.1:" + arkServer.getAddress().getPort());
        AiProperties.Image image = new AiProperties.Image();
        image.setBaseUrl("http://127.0.0.1:" + imageServer.getAddress().getPort());
        image.setApiKey("test-image-key");
        image.setModel("gpt-image-2");
        properties.setImage(image);
        return new DelegatingImageModelGateway(properties, jsonMapper,
                new ArkModelGateway(properties, jsonMapper));
    }

    @FunctionalInterface
    private interface Responder {
        String respond(HttpExchange exchange) throws java.io.IOException;
    }

    private HttpServer server(String path, Responder responder) throws java.io.IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext(path, exchange -> {
            try {
                String body = responder.respond(exchange);
                respond(exchange, body, 200);
            } catch (java.io.IOException ex) {
                exchange.sendResponseHeaders(500, -1);
                exchange.close();
            }
        });
        return server;
    }

    private void respond(HttpExchange exchange, String body, int status) throws java.io.IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        try (var out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }
}
