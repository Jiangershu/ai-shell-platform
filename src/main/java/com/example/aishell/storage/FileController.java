package com.example.aishell.storage;

import com.example.aishell.common.UnauthorizedException;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.io.InputStream;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.util.StreamUtils;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

/**
 * 产物访问入口：GET /api/files/{objectKey}?exp=..&sig=..。
 * 必须携带由登录态接口下发的签名链接，未签名、签名不匹配或已过期一律拒绝；
 * 响应全程流式输出并支持 HTTP Range 请求，便于视频拖动进度与断点续传。
 */
@RestController
public class FileController {

    private static final String PATH_PREFIX = "/api/files/";

    private final ArtifactStorage artifactStorage;
    private final SignedUrlService signedUrlService;

    public FileController(ArtifactStorage artifactStorage, SignedUrlService signedUrlService) {
        this.artifactStorage = artifactStorage;
        this.signedUrlService = signedUrlService;
    }

    @GetMapping("/api/files/**")
    public ResponseEntity<StreamingResponseBody> download(
            HttpServletRequest request,
            @RequestHeader(value = HttpHeaders.RANGE, required = false) String rangeHeader) {
        String uri = request.getRequestURI();
        int index = uri.indexOf(PATH_PREFIX);
        String rawKey = index >= 0 ? uri.substring(index + PATH_PREFIX.length()) : "";
        String key = URLDecoder.decode(rawKey, StandardCharsets.UTF_8).replaceFirst("^/+", "");
        if (!signedUrlService.verify(key, request.getParameter("exp"), request.getParameter("sig"))) {
            throw new UnauthorizedException("文件访问链接无效或已过期，请刷新页面后重试");
        }
        Resource resource = artifactStorage.load(key);
        MediaType mediaType = MediaType.parseMediaType(ContentTypes.contentTypeForKey(key));
        long length;
        try {
            length = resource.contentLength();
        } catch (IOException ex) {
            throw new IllegalStateException("读取产物长度失败：" + key, ex);
        }
        ResponseEntity.BodyBuilder builder = ResponseEntity.ok()
                .contentType(mediaType)
                .header(HttpHeaders.ACCEPT_RANGES, "bytes")
                .header(HttpHeaders.CACHE_CONTROL, "private, max-age=600");

        long start = 0;
        long count = length;
        if (rangeHeader != null && !rangeHeader.isBlank()) {
            long[] range = parseRange(rangeHeader, length);
            if (range == null) {
                return ResponseEntity.status(HttpStatus.REQUESTED_RANGE_NOT_SATISFIABLE)
                        .header(HttpHeaders.CONTENT_RANGE, "bytes */" + Math.max(0, length))
                        .build();
            }
            start = range[0];
            count = range[1] - start + 1;
            builder = ResponseEntity.status(HttpStatus.PARTIAL_CONTENT)
                    .contentType(mediaType)
                    .header(HttpHeaders.ACCEPT_RANGES, "bytes")
                    .header(HttpHeaders.CONTENT_RANGE, "bytes " + start + "-" + (start + count - 1) + "/" + length)
                    .header(HttpHeaders.CACHE_CONTROL, "private, max-age=600");
        }
        builder.header(HttpHeaders.CONTENT_LENGTH, Long.toString(count));

        // 本地磁盘资源整体打开后 skip 到区间起点；S3 则在 getObject 时透传 Range 只读所需字节
        final long byteCount = count;
        final boolean partial = byteCount < length;
        boolean serverRange = partial && resource instanceof RangeAwareStorageResource;
        Resource ranged = serverRange
                ? ((RangeAwareStorageResource) resource).range(start, start + byteCount - 1)
                : resource;
        long skip = serverRange ? 0 : start;
        StreamingResponseBody body = out -> {
            try (InputStream in = ranged.getInputStream()) {
                if (partial) {
                    StreamUtils.copyRange(in, out, skip, skip + byteCount);
                } else {
                    in.transferTo(out);
                }
            }
        };
        return builder.body(body);
    }

    /** 解析单段 bytes Range；非法或越界返回 null（由调用方回复 416）。 */
    private static long[] parseRange(String header, long length) {
        if (length <= 0 || header == null || !header.startsWith("bytes=")) {
            return null;
        }
        String spec = header.substring("bytes=".length()).trim();
        int dash = spec.indexOf('-');
        if (dash < 0 || spec.indexOf('-', dash + 1) >= 0) {
            return null;
        }
        String left = spec.substring(0, dash).trim();
        String right = spec.substring(dash + 1).trim();
        try {
            if (left.isEmpty()) {
                long suffix = Long.parseLong(right);
                if (suffix <= 0) {
                    return null;
                }
                return new long[]{Math.max(0, length - suffix), length - 1};
            }
            long start = Long.parseLong(left);
            long end = right.isEmpty() ? length - 1 : Math.min(Long.parseLong(right), length - 1);
            if (start < 0 || start >= length || start > end) {
                return null;
            }
            return new long[]{start, end};
        } catch (NumberFormatException ex) {
            return null;
        }
    }
}
