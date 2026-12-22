package com.example.aishell.record;

import com.example.aishell.common.BusinessException;
import java.util.Locale;

public enum MediaKind {
    IMAGE,
    VIDEO;

    public static MediaKind parse(String value) {
        if (value == null || value.isBlank()) {
            throw new BusinessException("mediaType 不能为空");
        }
        try {
            return MediaKind.valueOf(value.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            throw new BusinessException("mediaType 仅支持 IMAGE 或 VIDEO");
        }
    }
}
