package com.example.aishell.record;

import java.time.LocalDateTime;

public record RecordView(
        Long id,
        Long taskId,
        Integer segmentNo,
        MediaKind mediaType,
        String objectKey,
        String url,
        String thumbnailUrl,
        Integer duration,
        Integer width,
        Integer height,
        String status,
        LocalDateTime createdAt) {

    public static RecordView from(GenerationRecord record) {
        return new RecordView(
                record.getId(),
                record.getTaskId(),
                record.getSegmentNo(),
                record.getMediaType(),
                record.getObjectKey(),
                record.getUrl(),
                record.getThumbnailUrl(),
                record.getDuration(),
                record.getWidth(),
                record.getHeight(),
                record.getStatus(),
                record.getCreatedAt());
    }
}
