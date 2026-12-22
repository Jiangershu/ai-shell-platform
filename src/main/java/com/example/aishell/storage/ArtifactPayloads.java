package com.example.aishell.storage;

import com.example.aishell.task.gateway.GeneratedArtifact;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

final class ArtifactPayloads {

    private static final HttpClient HTTP_CLIENT = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(15))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();

    private ArtifactPayloads() {
    }

    /**
     * 获取产物字节：网关直接提供内容时直接返回；否则从模型返回的临时 URL 下载（需在 URL 过期前转存）。
     */
    static byte[] load(GeneratedArtifact artifact, int maxDownloadMb) {
        if (artifact.content() != null) {
            return artifact.content();
        }
        String sourceUrl = artifact.sourceUrl();
        if (sourceUrl == null || sourceUrl.isBlank()) {
            throw new IllegalStateException("产物既无内容也无下载地址");
        }
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(sourceUrl))
                    .timeout(Duration.ofSeconds(120))
                    .GET()
                    .build();
            HttpResponse<byte[]> response = HTTP_CLIENT.send(request, HttpResponse.BodyHandlers.ofByteArray());
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                throw new IllegalStateException("下载模型产物失败，HTTP 状态码：" + response.statusCode());
            }
            byte[] body = response.body();
            long maxBytes = (long) Math.max(1, maxDownloadMb) * 1024 * 1024;
            if (body.length > maxBytes) {
                throw new IllegalStateException("模型产物超过大小限制（" + maxDownloadMb + "MB）");
            }
            return body;
        } catch (IOException ex) {
            throw new IllegalStateException("下载模型产物失败：" + ex.getMessage(), ex);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("下载模型产物被中断", ex);
        }
    }

    static String truncateAscii(String text, int maxLength) {
        if (text == null) {
            return "";
        }
        return text.length() <= maxLength ? text : text.substring(0, maxLength);
    }

    static byte[] utf8(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }
}
