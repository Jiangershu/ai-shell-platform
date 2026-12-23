package com.example.aishell.record;

import com.example.aishell.storage.SignedUrlService;
import java.time.LocalDateTime;

/**
 * 生成记录视图：url 为按需生成的有效期签名链接，不直接暴露对象存储地址；
 * prompt 为所属任务的描述，便于回收站中确认要彻底删除的内容。
 */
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
        String prompt,
        LocalDateTime createdAt) {

    public static RecordView from(GenerationRecord record, SignedUrlService signedUrlService, String prompt) {
        return new RecordView(
                record.getId(),
                record.getTaskId(),
                record.getSegmentNo(),
                record.getMediaType(),
                record.getObjectKey(),
                signedUrlService.signedUrl(record.getObjectKey()),
                record.getThumbnailUrl(),
                record.getDuration(),
                record.getWidth(),
                record.getHeight(),
                record.getStatus(),
                prompt,
                record.getCreatedAt());
    }
}
