package com.example.aishell.auth;

import com.example.aishell.common.UnauthorizedException;
import com.example.aishell.config.JwtProperties;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 轻量 JWT（HS256）实现：payload 仅包含 userId(sub) 与签发/过期时间。
 */
@Component
public class JwtService {

    private static final String ALGORITHM = "HmacSHA256";
    private static final String HEADER = Base64.getUrlEncoder().withoutPadding()
            .encodeToString("{\"alg\":\"HS256\",\"typ\":\"JWT\"}".getBytes(StandardCharsets.UTF_8));

    private final JwtProperties properties;
    private final JsonMapper jsonMapper;
    private final Base64.Encoder encoder = Base64.getUrlEncoder().withoutPadding();
    private final Base64.Decoder decoder = Base64.getUrlDecoder();

    public JwtService(JwtProperties properties, JsonMapper jsonMapper) {
        this.properties = properties;
        this.jsonMapper = jsonMapper;
    }

    public String issue(Long userId) {
        long now = Instant.now().getEpochSecond();
        long exp = now + expireSeconds();
        Map<String, Object> claims = new LinkedHashMap<>();
        claims.put("sub", String.valueOf(userId));
        claims.put("iat", now);
        claims.put("exp", exp);
        String payload = encoder.encodeToString(jsonMapper.writeValueAsBytes(claims));
        String signingInput = HEADER + "." + payload;
        return signingInput + "." + encoder.encodeToString(hmac(signingInput));
    }

    public Long parseUserId(String token) {
        if (token == null || token.isBlank()) {
            throw new UnauthorizedException("请先登录");
        }
        String[] parts = token.split("\\.");
        if (parts.length != 3) {
            throw new UnauthorizedException("登录凭证格式不正确");
        }
        byte[] expected = encoder.encodeToString(hmac(parts[0] + "." + parts[1])).getBytes(StandardCharsets.UTF_8);
        if (!MessageDigest.isEqual(expected, parts[2].getBytes(StandardCharsets.UTF_8))) {
            throw new UnauthorizedException("登录凭证签名无效");
        }
        try {
            JsonNode payload = jsonMapper.readTree(decoder.decode(parts[1]));
            long exp = payload.path("exp").asLong(0L);
            if (exp <= Instant.now().getEpochSecond()) {
                throw new UnauthorizedException("登录已过期，请重新登录");
            }
            return Long.parseLong(payload.path("sub").asText(""));
        } catch (UnauthorizedException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new UnauthorizedException("登录凭证无效，请重新登录");
        }
    }

    public long expireSeconds() {
        return properties.getExpireHours() * 3600;
    }

    private byte[] hmac(String content) {
        try {
            Mac mac = Mac.getInstance(ALGORITHM);
            mac.init(new SecretKeySpec(properties.getSecret().getBytes(StandardCharsets.UTF_8), ALGORITHM));
            return mac.doFinal(content.getBytes(StandardCharsets.UTF_8));
        } catch (Exception ex) {
            throw new IllegalStateException("JWT 签名失败，请检查 app.jwt.secret 配置", ex);
        }
    }
}
