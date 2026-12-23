package com.example.aishell.model;

import com.example.aishell.common.BusinessException;
import java.util.Arrays;
import java.util.stream.Collectors;

/** 画面尺寸比例：图片、视频、漫剧通用，同时提供像素规格供模型网关与模拟预览使用。 */
public enum AspectRatio {

    RATIO_1_1("1:1", 1024, 1024),
    RATIO_4_3("4:3", 1024, 768),
    RATIO_3_4("3:4", 768, 1024),
    RATIO_16_9("16:9", 1280, 720),
    RATIO_9_16("9:16", 720, 1280),
    RATIO_21_9("21:9", 1680, 720);

    private final String label;
    private final int width;
    private final int height;

    AspectRatio(String label, int width, int height) {
        this.label = label;
        this.width = width;
        this.height = height;
    }

    public String label() {
        return label;
    }

    public int width() {
        return width;
    }

    public int height() {
        return height;
    }

    /** 方舟图片接口 size 参数格式，例如 1280x720。 */
    public String size() {
        return width + "x" + height;
    }

    public static AspectRatio from(String value) {
        if (value == null || value.isBlank()) {
            return RATIO_16_9;
        }
        String normalized = value.trim();
        return Arrays.stream(values())
                .filter(ratio -> ratio.label.equalsIgnoreCase(normalized))
                .findFirst()
                .orElseThrow(() -> new BusinessException("不支持的尺寸比例："
                        + normalized + "，可选：" + Arrays.stream(values())
                        .map(AspectRatio::label).collect(Collectors.joining("、"))));
    }
}
