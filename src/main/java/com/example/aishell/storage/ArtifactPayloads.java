package com.example.aishell.storage;

import com.example.aishell.task.gateway.GeneratedArtifact;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;

/**
 * 产物内容暂存工具：无论网关直接返回内容还是远端临时 URL，都边收边写临时文件，
 * 内存占用与文件大小无关；下载失败时重新开流重试，调用方负责在用完后删除临时文件。
 */
final class ArtifactPayloads {

    private static final HttpClient HTTP_CLIENT = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(15))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();

    private static final int MAX_ATTEMPTS = 3;

    private ArtifactPayloads() {
    }

    /**
     * 把产物暂存为临时文件。
     *
     * @param tempDirectory 临时文件目录：本地存储传入目标目录以便后续直接移动，S3 传入应用数据盘暂存目录
     * @return 已写入完整内容的临时文件，由调用方负责删除
     */
    static Path stage(GeneratedArtifact artifact, int maxDownloadMb, Path tempDirectory) {
        long maxBytes = Math.max(1, maxDownloadMb) * 1024L * 1024L;
        if (artifact.content() != null) {
            return writeContent(artifact.content(), maxBytes, tempDirectory);
        }
        String sourceUrl = artifact.sourceUrl();
        if (sourceUrl == null || sourceUrl.isBlank()) {
            throw new IllegalStateException("产物既无内容也无下载地址");
        }
        IllegalStateException lastError = null;
        for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
            Path temp = null;
            try {
                temp = createTempFile(tempDirectory);
                HttpRequest request = HttpRequest.newBuilder(URI.create(sourceUrl))
                        .timeout(Duration.ofSeconds(120))
                        .GET()
                        .build();
                HttpResponse<Path> response = HTTP_CLIENT.send(request,
                        HttpResponse.BodyHandlers.ofFile(temp,
                                StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING));
                int status = response.statusCode();
                if (status >= 200 && status < 300) {
                    long size = Files.size(temp);
                    if (size > maxBytes) {
                        deleteQuietly(temp);
                        throw new IllegalStateException("模型产物超过大小限制（" + maxDownloadMb + "MB）");
                    }
                    return temp;
                }
                deleteQuietly(temp);
                lastError = new IllegalStateException("下载模型产物失败，HTTP 状态码：" + status);
                if (status < 500) {
                    throw lastError;
                }
            } catch (IOException ex) {
                deleteQuietly(temp);
                lastError = new IllegalStateException("下载模型产物失败：" + ex.getMessage(), ex);
            } catch (InterruptedException ex) {
                deleteQuietly(temp);
                Thread.currentThread().interrupt();
                throw new IllegalStateException("下载模型产物被中断", ex);
            }
            sleepBeforeRetry(attempt);
        }
        throw lastError == null ? new IllegalStateException("下载模型产物失败") : lastError;
    }

    private static Path writeContent(byte[] content, long maxBytes, Path tempDirectory) {
        if (content.length > maxBytes) {
            throw new IllegalStateException("模型产物超过大小限制（" + (maxBytes / 1024 / 1024) + "MB）");
        }
        Path temp = null;
        try {
            temp = createTempFile(tempDirectory);
            Files.write(temp, content, StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING);
            return temp;
        } catch (IOException ex) {
            deleteQuietly(temp);
            throw new IllegalStateException("写入模型产物失败：" + ex.getMessage(), ex);
        }
    }

    private static Path createTempFile(Path tempDirectory) throws IOException {
        return tempDirectory == null
                ? Files.createTempFile("artifact-", ".part")
                : Files.createTempFile(tempDirectory, "artifact-", ".part");
    }

    private static void deleteQuietly(Path path) {
        if (path == null) {
            return;
        }
        try {
            Files.deleteIfExists(path);
        } catch (IOException ignored) {
            // 临时文件清理失败不影响主流程
        }
    }

    private static void sleepBeforeRetry(int attempt) {
        if (attempt >= MAX_ATTEMPTS) {
            return;
        }
        try {
            Thread.sleep(300L * attempt);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("下载模型产物被中断", ex);
        }
    }
}
