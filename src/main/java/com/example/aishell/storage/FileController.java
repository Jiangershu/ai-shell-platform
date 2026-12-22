package com.example.aishell.storage;

import jakarta.servlet.http.HttpServletRequest;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 本地对象存储的永久访问入口：GET /api/files/{objectKey}（S3 模式由对象存储/CDN 直接提供 URL）。
 */
@RestController
public class FileController {

    private static final String PATH_PREFIX = "/api/files/";

    private final ArtifactStorage artifactStorage;

    public FileController(ArtifactStorage artifactStorage) {
        this.artifactStorage = artifactStorage;
    }

    @GetMapping("/api/files/**")
    public ResponseEntity<Resource> download(HttpServletRequest request) {
        String uri = request.getRequestURI();
        int index = uri.indexOf(PATH_PREFIX);
        String rawKey = index >= 0 ? uri.substring(index + PATH_PREFIX.length()) : "";
        String key = URLDecoder.decode(rawKey, StandardCharsets.UTF_8).replaceFirst("^/+", "");
        Resource resource = artifactStorage.load(key);
        MediaType mediaType = MediaType.parseMediaType(ContentTypes.contentTypeForKey(key));
        return ResponseEntity.ok()
                .contentType(mediaType)
                .header(HttpHeaders.CACHE_CONTROL, "public, max-age=86400")
                .body(resource);
    }
}
