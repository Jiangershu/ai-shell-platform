package com.example.aishell.storage;

import com.example.aishell.common.ResourceNotFoundException;
import com.example.aishell.config.StorageProperties;
import com.example.aishell.task.gateway.GeneratedArtifact;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Component;

/**
 * 本地磁盘对象存储（开发/演示兜底实现），文件由 /api/files/** 校验签名后流式输出。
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
        Path target = resolve(objectKey);
        Path staged = null;
        try {
            Files.createDirectories(target.getParent());
            // 临时文件与目标同目录：正常情况下直接移动，避免二次拷贝
            staged = ArtifactPayloads.stage(artifact, properties.getMaxDownloadMb(), target.getParent());
            try {
                Files.move(staged, target, StandardCopyOption.REPLACE_EXISTING);
            } catch (IOException moveError) {
                Files.copy(staged, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException ex) {
            throw new IllegalStateException("写入本地对象存储失败：" + objectKey, ex);
        } finally {
            deleteQuietly(staged);
        }
        log.debug("产物已转存本地对象存储 key={}", objectKey);
        return new StoredObject(objectKey, "/api/files/" + objectKey);
    }

    @Override
    public Resource load(String objectKey) {
        Path file = resolveExisting(objectKey);
        return new FileSystemResource(file);
    }

    @Override
    public void delete(String objectKey) {
        if (objectKey == null || objectKey.isBlank()) {
            return;
        }
        try {
            Files.deleteIfExists(resolve(stripLeadingSlash(objectKey)));
        } catch (IOException ex) {
            throw new IllegalStateException("删除本地对象存储文件失败：" + objectKey, ex);
        }
    }

    @Override
    public String provider() {
        return "local";
    }

    private Path resolveExisting(String objectKey) {
        if (objectKey == null || objectKey.isBlank()) {
            throw new ResourceNotFoundException("文件不存在");
        }
        Path file = resolve(stripLeadingSlash(objectKey));
        if (!Files.isRegularFile(file)) {
            throw new ResourceNotFoundException("文件不存在或已被清理");
        }
        return file;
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

    private void deleteQuietly(Path path) {
        if (path == null) {
            return;
        }
        try {
            Files.deleteIfExists(path);
        } catch (IOException ignored) {
            // 临时文件清理失败不影响主流程
        }
    }
}
