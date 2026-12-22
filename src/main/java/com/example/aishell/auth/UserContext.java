package com.example.aishell.auth;

import com.example.aishell.common.UnauthorizedException;

/**
 * 当前请求登录用户上下文，由 {@link AuthInterceptor} 写入并在请求结束后清理。
 */
public final class UserContext {

    private static final ThreadLocal<Long> HOLDER = new ThreadLocal<>();

    private UserContext() {
    }

    public static void set(Long userId) {
        HOLDER.set(userId);
    }

    public static Long get() {
        return HOLDER.get();
    }

    public static Long require() {
        Long userId = HOLDER.get();
        if (userId == null) {
            throw new UnauthorizedException("请先登录");
        }
        return userId;
    }

    public static void clear() {
        HOLDER.remove();
    }
}
