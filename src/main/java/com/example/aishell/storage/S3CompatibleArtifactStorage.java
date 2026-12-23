package com.example.aishell.storage;

import com.example.aishell.common.ResourceNotFoundException;
import com.example.aishell.config.StorageProperties;
import com.example.aishell.task.gateway.GeneratedArtifact;
import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.HeadObjectRequest;
import software.amazon.awssdk.services.s3.model.HeadObjectResponse;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.S3Exception;

/**
 * 基于 S3 兼容协议的对象存储实现，可对接火山 TOS、阿里 OSS、MinIO 等支持 S3 兼容访问的存储服务。
 * 启用方式：app.storage.provider=s3，并配置 app.storage.s3.*。
 * 产物转存与读取均以流式进行：上传走临时文件，下载走 {@link S3ObjectResource}，内存占用为常量级。
 */
@Component
@ConditionalOnProperty(prefix = "app.storage", name = "provider", havingValue = "s3")
public class S3CompatibleArtifactStorage implements ArtifactStorage {

    private final StorageProperties properties;
    private final S3Client s3Client;

    public S3CompatibleArtifactStorage(StorageProperties properties) {
        this.properties = properties;
        StorageProperties.S3 s3 = properties.getS3();
        if (isBlank(s3.getEndpoint()) || isBlank(s3.getBucket())
                || isBlank(s3.getAccessKey()) || isBlank(s3.getSecretKey())) {
            throw new IllegalStateException("已启用 S3 对象存储，请配置 app.storage.s3.endpoint/bucket/access-key/secret-key");
        }
        this.s3Client = S3Client.builder()
                .endpointOverride(URI.create(trimTrailingSlash(s3.getEndpoint())))
                .region(Region.of(s3.getRegion()))
                .credentialsProvider(StaticCredentialsProvider.create(
                        AwsBasicCredentials.create(s3.getAccessKey(), s3.getSecretKey())))
                .forcePathStyle(true)
                .build();
    }

    @Override
    public StoredObject store(String keyPrefix, GeneratedArtifact artifact) {
        String extension = ContentTypes.extensionFor(artifact.contentType(), artifact.sourceUrl(), artifact.mediaType());
        String objectKey = sanitizeKey(keyPrefix) + "." + extension;
        StorageProperties.S3 s3 = properties.getS3();
        PutObjectRequest request = PutObjectRequest.builder()
                .bucket(s3.getBucket())
                .key(objectKey)
                .contentType(ContentTypes.contentTypeForKey(objectKey))
                .build();
        // 暂存目录放在应用数据盘而非系统临时目录，避免大文件占满系统盘；上传完成后立即清理
        Path stagingDir = Path.of(properties.getLocalDir()).resolve("tmp");
        try {
            Files.createDirectories(stagingDir);
        } catch (IOException ex) {
            throw new IllegalStateException("准备 S3 上传暂存目录失败：" + stagingDir, ex);
        }
        Path staged = ArtifactPayloads.stage(artifact, properties.getMaxDownloadMb(), stagingDir);
        try {
            s3Client.putObject(request, RequestBody.fromFile(staged));
        } finally {
            deleteQuietly(staged);
        }
        return new StoredObject(objectKey, "/api/files/" + objectKey);
    }

    @Override
    public Resource load(String objectKey) {
        String cleaned = normalizeKey(objectKey);
        if (cleaned.isBlank()) {
            throw new ResourceNotFoundException("文件不存在");
        }
        try {
            HeadObjectResponse head = s3Client.headObject(HeadObjectRequest.builder()
                    .bucket(properties.getS3().getBucket())
                    .key(cleaned)
                    .build());
            return new S3ObjectResource(s3Client, properties.getS3().getBucket(), cleaned, head.contentLength());
        } catch (NoSuchKeyException ex) {
            throw new ResourceNotFoundException("文件不存在或已被清理");
        } catch (S3Exception ex) {
            if (ex.statusCode() == 404) {
                throw new ResourceNotFoundException("文件不存在或已被清理");
            }
            throw new IllegalStateException("读取对象存储失败：" + ex.getMessage(), ex);
        }
    }

    @Override
    public void delete(String objectKey) {
        String cleaned = normalizeKey(objectKey);
        if (cleaned.isBlank()) {
            return;
        }
        try {
            s3Client.deleteObject(DeleteObjectRequest.builder()
                    .bucket(properties.getS3().getBucket())
                    .key(cleaned)
                    .build());
        } catch (S3Exception ex) {
            if (ex.statusCode() != 404) {
                throw new IllegalStateException("删除对象存储文件失败：" + ex.getMessage(), ex);
            }
        }
    }

    @Override
    public String provider() {
        return "s3";
    }

    private String sanitizeKey(String keyPrefix) {
        String cleaned = keyPrefix.replaceFirst("^/+", "").replaceAll("[^a-zA-Z0-9/_-]", "_");
        if (cleaned.isBlank()) {
            throw new IllegalArgumentException("对象键前缀不能为空");
        }
        return cleaned;
    }

    private String normalizeKey(String objectKey) {
        return objectKey == null ? "" : objectKey.replaceFirst("^/+", "");
    }

    private void deleteQuietly(Path path) {
        try {
            Files.deleteIfExists(path);
        } catch (IOException ignored) {
            // 临时文件清理失败不影响主流程
        }
    }

    private boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    private String trimTrailingSlash(String value) {
        return value.endsWith("/") ? value.substring(0, value.length() - 1) : value;
    }
}
