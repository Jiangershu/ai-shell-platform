package com.example.aishell.task.gateway;

import com.example.aishell.record.MediaKind;

/**
 * 模型产出的单个产物：content 有值表示网关已直接生成字节（如 Mock），否则通过 sourceUrl 下载后转存对象存储。
 */
public record GeneratedArtifact(
        int segmentNo,
        MediaKind mediaType,
        byte[] content,
        String sourceUrl,
        String contentType,
        Integer duration,
        Integer width,
        Integer height,
        String thumbnailUrl) {

    public static GeneratedArtifact image(int segmentNo, String sourceUrl, byte[] content, String contentType,
                                          Integer width, Integer height) {
        return new GeneratedArtifact(segmentNo, MediaKind.IMAGE, content, sourceUrl, contentType, null, width, height, null);
    }

    public static GeneratedArtifact video(int segmentNo, String sourceUrl, byte[] content, String contentType,
                                          Integer duration, Integer width, Integer height) {
        return new GeneratedArtifact(segmentNo, MediaKind.VIDEO, content, sourceUrl, contentType, duration, width, height, null);
    }
}
