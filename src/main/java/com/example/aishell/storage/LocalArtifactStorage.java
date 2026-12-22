package com.example.aishell.storage;

import com.example.aishell.common.ResourceNotFoundException;
import com.example.aishell.config.StorageProperties;
import com.example.aishell.task.gateway.GeneratedArtifact;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Component;

/**
 * 本地磁盘对象存储（开发/演示默认实现），通过 /api/files/** 提供永久访问 URL。
 */
@Component
@ConditionalOnProperty(prefix = "app.storage", name = "provider", havingValue = "local", matchIfMissing = true)
public class LocalArtifactStorage implements ArtifactStorage {

    private static final Logger log = LoggerFactory.getLogger(LocalArtifactStorage.class);

    private final StorageProperties properties;
    private final Path root;

    public LocalArtifactStorage(StorageProperties properties) {
        this.properties = properties;
        this.root = Path.of(properties.getLocalDir()).toAbsolutePath().normalize();
    }

    @Override
    public StoredObject store(String keyPrefix, GeneratedArtifact artifact) {
        String extension = ContentTypes.extensionFor(artifact.contentType(), artifact.sourceUrl(), artifact.mediaType());
        String objectKey = sanitizeKey(keyPrefix) + "." + extension;
        byte[] bytes = ArtifactPayloads.load(artifact, properties.getMaxDownloadMb());
        Path target = resolve(objectKey);
        try {
            Files.createDirectories(target.getParent());
            Files.write(target, bytes, StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING);
        } catch (IOException ex) {
            throw new IllegalStateException("写入本地对象存储失败：" + objectKey, ex);
        }
        String base = trimTrailingSlash(properties.getPublicBaseUrl());
        log.debug("产物已转存本地对象存储 key={} bytes={}", objectKey, bytes.length);
        return new StoredObject(objectKey, base + "/api/files/" + objectKey);
    }

    @Override
    public Resource load(String objectKey) {
        if (objectKey == null || objectKey.isBlank()) {
            throw new ResourceNotFoundException("文件不存在");
        }
        String cleaned = stripLeadingSlash(objectKey);
        Path file = resolve(cleaned);
        if (!Files.isRegularFile(file)) {
            throw new ResourceNotFoundException("文件不存在或已被清理");
        }
        return new FileSystemResource(file);
    }

    @Override
    public String provider() {
        return "local";
    }

    private Path resolve(String objectKey) {
        Path resolved = root.resolve(objectKey).normalize();
        if (!resolved.startsWith(root)) {
            throw new ResourceNotFoundException("非法的对象键");
        }
        return resolved;
    }

    private String sanitizeKey(String keyPrefix) {
        String cleaned = stripLeadingSlash(keyPrefix).replaceAll("[^a-zA-Z0-9/_-]", "_");
        if (cleaned.isBlank()) {
            throw new IllegalArgumentException("对象键前缀不能为空");
        }
        return cleaned;
    }

    private String stripLeadingSlash(String value) {
        String result = value;
        while (result.startsWith("/") || result.startsWith("\\")) {
            result = result.substring(1);
        }
        return result;
    }

    private String trimTrailingSlash(String value) {
        if (value == null || value.isBlank()) {
            return "";
        }
        return value.endsWith("/") ? value.substring(0, value.length() - 1) : value;
    }
}
