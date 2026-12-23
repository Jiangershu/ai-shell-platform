package com.example.aishell.record;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import java.time.LocalDateTime;

/**
 * 生成产物记录：任务成功后立即转存对象存储，这里保存永久 URL 与对象键。
 * 漫剧按分镜插入多条记录，使用 task_id + segment_no 关联排序。
 */
@Entity
@Table(name = "generation_record")
public class GenerationRecord {

    public static final String STATUS_ACTIVE = "ACTIVE";
    public static final String STATUS_DELETED = "DELETED";

    /** 生成记录ID，主键 */
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** 关联的任务ID（ai_task.id） */
    @Column(name = "task_id", nullable = false)
    private Long taskId;

    /** 所属用户ID */
    @Column(name = "user_id", nullable = false)
    private Long userId;

    /** 漫剧分镜序号，非漫剧为1 */
    @Column(name = "segment_no", nullable = false)
    private Integer segmentNo = 1;

    /** 产物媒体类型：IMAGE / VIDEO */
    @Enumerated(EnumType.STRING)
    @Column(name = "media_type", nullable = false, length = 16)
    private MediaKind mediaType;

    /** 对象存储键 */
    @Column(name = "object_key", nullable = false, length = 512)
    private String objectKey;

    /** 内部访问路径，下发接口时替换为带有效期的签名URL */
    @Column(nullable = false, length = 1024)
    private String url;

    /** 缩略图URL，无缩略图时为空 */
    @Column(name = "thumbnail_url", length = 1024)
    private String thumbnailUrl;

    /** 视频片段时长（秒） */
    @Column
    private Integer duration;

    /** 画面宽度（像素） */
    @Column
    private Integer width;

    /** 画面高度（像素） */
    @Column
    private Integer height;

    /** 记录状态：ACTIVE 正常 / DELETED 已移入回收站 */
    @Column(nullable = false, length = 16)
    private String status = STATUS_ACTIVE;

    /** 生成记录创建时间 */
    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    @PrePersist
    void onCreate() {
        if (createdAt == null) {
            createdAt = LocalDateTime.now();
        }
        if (segmentNo == null) {
            segmentNo = 1;
        }
        if (status == null) {
            status = STATUS_ACTIVE;
        }
    }

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public Long getTaskId() {
        return taskId;
    }

    public void setTaskId(Long taskId) {
        this.taskId = taskId;
    }

    public Long getUserId() {
        return userId;
    }

    public void setUserId(Long userId) {
        this.userId = userId;
    }

    public Integer getSegmentNo() {
        return segmentNo;
    }

    public void setSegmentNo(Integer segmentNo) {
        this.segmentNo = segmentNo;
    }

    public MediaKind getMediaType() {
        return mediaType;
    }

    public void setMediaType(MediaKind mediaType) {
        this.mediaType = mediaType;
    }

    public String getObjectKey() {
        return objectKey;
    }

    public void setObjectKey(String objectKey) {
        this.objectKey = objectKey;
    }

    public String getUrl() {
        return url;
    }

    public void setUrl(String url) {
        this.url = url;
    }

    public String getThumbnailUrl() {
        return thumbnailUrl;
    }

    public void setThumbnailUrl(String thumbnailUrl) {
        this.thumbnailUrl = thumbnailUrl;
    }

    public Integer getDuration() {
        return duration;
    }

    public void setDuration(Integer duration) {
        this.duration = duration;
    }

    public Integer getWidth() {
        return width;
    }

    public void setWidth(Integer width) {
        this.width = width;
    }

    public Integer getHeight() {
        return height;
    }

    public void setHeight(Integer height) {
        this.height = height;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(LocalDateTime createdAt) {
        this.createdAt = createdAt;
    }
}
