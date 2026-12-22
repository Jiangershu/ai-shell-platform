package com.example.aishell.common;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Map;
import java.util.TreeMap;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * 外部充值接口回调/请求签名工具：参数按 key 字典序拼接后做 HMAC-SHA256，输出小写十六进制。
 * 实际对接时如外部接口使用其他签名算法，只需替换 {@code ExternalRechargeClient#verifyNotify} 实现。
 */
public final class HmacSignUtil {

    private static final String ALGORITHM = "HmacSHA256";

    private HmacSignUtil() {
    }

    public static String sign(Map<String, String> params, String secret) {
        TreeMap<String, String> sorted = new TreeMap<>();
        params.forEach((key, value) -> {
            if (key != null && value != null && !"sign".equalsIgnoreCase(key)) {
                sorted.put(key, value);
            }
        });
        StringBuilder content = new StringBuilder();
        for (Map.Entry<String, String> entry : sorted.entrySet()) {
            if (!content.isEmpty()) {
                content.append('&');
            }
            content.append(entry.getKey()).append('=').append(entry.getValue());
        }
        return hmacHex(content.toString(), secret);
    }

    public static boolean verify(Map<String, String> params, String secret) {
        String provided = params.get("sign");
        if (provided == null || provided.isBlank()) {
            return false;
        }
        String expected = sign(params, secret);
        return MessageDigest.isEqual(
                expected.getBytes(StandardCharsets.UTF_8),
                provided.toLowerCase().getBytes(StandardCharsets.UTF_8));
    }

    public static String hmacHex(String content, String secret) {
        try {
            Mac mac = Mac.getInstance(ALGORITHM);
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), ALGORITHM));
            return HexFormat.of().formatHex(mac.doFinal(content.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception ex) {
            throw new IllegalStateException("HMAC 签名失败", ex);
        }
    }
}
