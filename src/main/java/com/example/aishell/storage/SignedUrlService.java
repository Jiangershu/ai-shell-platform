package com.example.aishell.storage;

import com.example.aishell.common.HmacSignUtil;
import com.example.aishell.config.StorageProperties;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * 产物访问签名服务。
 * <p>
 * /api/files/** 不再公开可访问：只有携带未过期 HMAC 签名（exp + sig）的链接才能取到文件，
 * 链接由登录态接口按需下发，避免公开直链被盗刷；有效期到期后前端重新拉取列表即可拿到新链接。
 */
@Component
public class SignedUrlService {

    private static final Logger log = LoggerFactory.getLogger(SignedUrlService.class);
    private static final String FILE_PATH = "/api/files/";
    private static final String DEV_SIGN_SECRET = "aishell-dev-artifact-sign-secret";

    private final String baseUrl;
    private final String secret;
    private final long ttlSeconds;

    public SignedUrlService(StorageProperties properties) {
        this.baseUrl = trimTrailingSlash(properties.getPublicBaseUrl());
        this.secret = properties.getSignSecret() == null ? "" : properties.getSignSecret();
        this.ttlSeconds = Math.max(60, properties.getSignedUrlTtlSeconds());
        if ("s3".equalsIgnoreCase(properties.getProvider())) {
            if (secret.isBlank() || DEV_SIGN_SECRET.equals(secret)) {
                log.warn("生产环境仍在使用默认产物签名密钥，存在链接伪造风险，请设置 STORAGE_SIGN_SECRET");
            }
            if (baseUrl.contains("localhost") || baseUrl.contains("127.0.0.1")) {
                log.warn("产物签名链接对外前缀仍为本机地址，请设置 STORAGE_PUBLIC_BASE_URL 为站点域名");
            }
        }
    }

    /** 生成带有效期的访问链接，签名内容为“对象键 + 过期时间”。 */
    public String signedUrl(String objectKey) {
        String key = normalize(objectKey);
        long expiresAt = Instant.now().getEpochSecond() + ttlSeconds;
        return baseUrl + FILE_PATH + key + "?exp=" + expiresAt + "&sig=" + sign(key, expiresAt);
    }

    /** 校验签名与有效期。 */
    public boolean verify(String objectKey, String expiresAt, String signature) {
        if (objectKey == null || objectKey.isBlank()
                || expiresAt == null || expiresAt.isBlank()
                || signature == null || signature.isBlank()) {
            return false;
        }
        long expires;
        try {
            expires = Long.parseLong(expiresAt.trim());
        } catch (NumberFormatException ex) {
            return false;
        }
        if (expires < Instant.now().getEpochSecond()) {
            return false;
        }
        byte[] expected = sign(normalize(objectKey), expires).getBytes(StandardCharsets.UTF_8);
        byte[] provided = signature.trim().toLowerCase().getBytes(StandardCharsets.UTF_8);
        return MessageDigest.isEqual(expected, provided);
    }

    private String sign(String objectKey, long expiresAt) {
        return HmacSignUtil.hmacHex(objectKey + "\n" + expiresAt, secret);
    }

    private static String normalize(String objectKey) {
        String key = objectKey == null ? "" : objectKey;
        while (key.startsWith("/") || key.startsWith("\\")) {
            key = key.substring(1);
        }
        return key;
    }

    private static String trimTrailingSlash(String value) {
        if (value == null || value.isBlank()) {
            return "";
        }
        return value.endsWith("/") ? value.substring(0, value.length() - 1) : value;
    }
}
