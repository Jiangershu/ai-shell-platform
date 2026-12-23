package com.example.aishell.storage;

import java.io.InputStream;
import org.springframework.core.io.AbstractResource;
import org.springframework.core.io.Resource;
import software.amazon.awssdk.core.ResponseInputStream;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;

/**
 * S3 对象流式资源：只有在真正读取响应体时才发起 getObject，
 * 由 Spring MVC 边读边写响应，内存占用与文件大小无关。
 */
final class S3ObjectResource extends AbstractResource implements RangeAwareStorageResource {

    private final S3Client s3Client;
    private final String bucket;
    private final String objectKey;
    private final long totalLength;
    private final Long rangeStart;
    private final Long rangeEnd;
    private ResponseInputStream<GetObjectResponse> openedStream;

    S3ObjectResource(S3Client s3Client, String bucket, String objectKey, long contentLength) {
        this(s3Client, bucket, objectKey, contentLength, null, null);
    }

    private S3ObjectResource(S3Client s3Client, String bucket, String objectKey, long totalLength,
                             Long rangeStart, Long rangeEnd) {
        this.s3Client = s3Client;
        this.bucket = bucket;
        this.objectKey = objectKey;
        this.totalLength = totalLength;
        this.rangeStart = rangeStart;
        this.rangeEnd = rangeEnd;
    }

    @Override
    public Resource range(long start, long end) {
        return new S3ObjectResource(s3Client, bucket, objectKey, totalLength, start, end);
    }

    @Override
    public String getDescription() {
        return "S3 object [" + bucket + "/" + objectKey + "]";
    }

    @Override
    public InputStream getInputStream() {
        if (openedStream == null) {
            GetObjectRequest.Builder request = GetObjectRequest.builder()
                    .bucket(bucket)
                    .key(objectKey);
            if (rangeStart != null) {
                request.range("bytes=" + rangeStart + "-" + rangeEnd);
            }
            openedStream = s3Client.getObject(request.build());
        }
        return openedStream;
    }

    @Override
    public long contentLength() {
        return rangeStart == null ? totalLength : rangeEnd - rangeStart + 1;
    }

    @Override
    public String getFilename() {
        int slash = objectKey.lastIndexOf('/');
        return slash >= 0 ? objectKey.substring(slash + 1) : objectKey;
    }
}
