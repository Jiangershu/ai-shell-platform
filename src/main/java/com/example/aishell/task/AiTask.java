package com.example.aishell.task;

import com.example.aishell.model.TaskType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Lob;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.LocalDateTime;

@Entity
@Table(name = "ai_task")
public class AiTask {

    /** 任务ID，主键 */
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** 发起任务的用户ID */
    @Column(name = "user_id", nullable = false)
    private Long userId;

    /** 任务类型：IMAGE / VIDEO / COMIC */
    @Enumerated(EnumType.STRING)
    @Column(name = "task_type", nullable = false, length = 16)
    private TaskType taskType;

    /** 底层方舟模型ID（由 ModelCatalog 根据版本解析得到）。 */
    @Column(name = "model_id", nullable = false, length = 128)
    private String modelId;

    /** 前端选择的版本标识，例如 seedance-2.6。 */
    @Column(name = "model_version", length = 64)
    private String modelVersion;

    /** 确认的提示词草稿ID */
    @Column(name = "draft_id")
    private Long draftId;

    /** 最终生成提示词 */
    @Lob
    @Column(nullable = false)
    private String prompt;

    /** 视频/漫剧时长（秒） */
    @Column
    private Integer duration;

    /** 画面尺寸比例：1:1 / 4:3 / 3:4 / 16:9 / 9:16 / 21:9 */
    @Column(name = "aspect_ratio", nullable = false, length = 16)
    private String aspectRatio = "16:9";

    /** 预扣费用 */
    @Column(name = "cost_amount", nullable = false, precision = 12, scale = 4)
    private BigDecimal costAmount = BigDecimal.ZERO;

    /** 方舟侧任务ID */
    @Column(name = "provider_task_id", length = 128)
    private String providerTaskId;

    /** 任务状态：QUEUED / RUNNING / SUCCEEDED / FAILED / CANCELED */
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private TaskStatus status = TaskStatus.QUEUED;

    /** 任务失败或取消的原因 */
    @Column(name = "error_message", length = 512)
    private String errorMessage;

    /** 扩展信息 JSON，例如漫剧分镜配置 {"totalDuration":15,"segmentDuration":5,"segments":3}。 */
    @Column(name = "extra_json", length = 4000)
    private String extraJson;

    /** 是否已移入回收站：0否 1是（任务描述随产物一起进入回收站） */
    @Column(nullable = false)
    private boolean deleted = false;

    /** 任务创建时间 */
    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    /** 开始执行时间 */
    @Column(name = "started_at")
    private LocalDateTime startedAt;

    /** 结束时间（成功或失败均写入） */
    @Column(name = "finished_at")
    private LocalDateTime finishedAt;

    @PrePersist
    void onCreate() {
        LocalDateTime now = LocalDateTime.now();
        if (createdAt == null) {
            createdAt = now;
        }
        if (status == null) {
            status = TaskStatus.QUEUED;
        }
        if (costAmount == null) {
            costAmount = BigDecimal.ZERO;
        }
    }

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public Long getUserId() {
        return userId;
    }

    public void setUserId(Long userId) {
        this.userId = userId;
    }

    public TaskType getTaskType() {
        return taskType;
    }

    public void setTaskType(TaskType taskType) {
        this.taskType = taskType;
    }

    public String getModelId() {
        return modelId;
    }

    public void setModelId(String modelId) {
        this.modelId = modelId;
    }

    public String getModelVersion() {
        return modelVersion;
    }

    public void setModelVersion(String modelVersion) {
        this.modelVersion = modelVersion;
    }

    public Long getDraftId() {
        return draftId;
    }

    public void setDraftId(Long draftId) {
        this.draftId = draftId;
    }

    public String getPrompt() {
        return prompt;
    }

    public void setPrompt(String prompt) {
        this.prompt = prompt;
    }

    public Integer getDuration() {
        return duration;
    }

    public void setDuration(Integer duration) {
        this.duration = duration;
    }

    public String getAspectRatio() {
        return aspectRatio;
    }

    public void setAspectRatio(String aspectRatio) {
        this.aspectRatio = aspectRatio;
    }

    public BigDecimal getCostAmount() {
        return costAmount;
    }

    public void setCostAmount(BigDecimal costAmount) {
        this.costAmount = costAmount;
    }

    public String getProviderTaskId() {
        return providerTaskId;
    }

    public void setProviderTaskId(String providerTaskId) {
        this.providerTaskId = providerTaskId;
    }

    public TaskStatus getStatus() {
        return status;
    }

    public void setStatus(TaskStatus status) {
        this.status = status;
    }

    public String getErrorMessage() {
        return errorMessage;
    }

    public void setErrorMessage(String errorMessage) {
        this.errorMessage = errorMessage;
    }

    public String getExtraJson() {
        return extraJson;
    }

    public void setExtraJson(String extraJson) {
        this.extraJson = extraJson;
    }

    public boolean isDeleted() {
        return deleted;
    }

    public void setDeleted(boolean deleted) {
        this.deleted = deleted;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(LocalDateTime createdAt) {
        this.createdAt = createdAt;
    }

    public LocalDateTime getStartedAt() {
        return startedAt;
    }

    public void setStartedAt(LocalDateTime startedAt) {
        this.startedAt = startedAt;
    }

    public LocalDateTime getFinishedAt() {
        return finishedAt;
    }

    public void setFinishedAt(LocalDateTime finishedAt) {
        this.finishedAt = finishedAt;
    }
}
