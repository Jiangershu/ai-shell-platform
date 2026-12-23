package com.example.aishell.prompt;

/**
 * 粗略 token 估算：仅在模型/网关未返回 usage 或本地 mock 模式下使用。
 * 中文按约 1.5 token/字、其余按约 0.3 token/字符估算，与常见中文分词口径接近。
 */
final class TokenEstimator {

    private TokenEstimator() {
    }

    static long estimate(String text) {
        if (text == null || text.isEmpty()) {
            return 0;
        }
        double tokens = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c >= '\u4e00' && c <= '\u9fff' || c >= '\u3400' && c <= '\u4dbf') {
                tokens += 1.5;
            } else {
                tokens += 0.3;
            }
        }
        return Math.max(1, (long) Math.ceil(tokens));
    }
}
