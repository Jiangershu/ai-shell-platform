package com.example.aishell.task;

import com.example.aishell.account.BalanceService;
import com.example.aishell.config.AiProperties;
import com.example.aishell.config.TaskProperties;
import com.example.aishell.record.GenerationRecord;
import com.example.aishell.record.GenerationRecordRepository;
import com.example.aishell.storage.ArtifactStorage;
import com.example.aishell.storage.StoredObject;
import com.example.aishell.task.gateway.GeneratedArtifact;
import com.example.aishell.task.gateway.GatewayStatus;
import com.example.aishell.task.gateway.ModelGateway;
import com.example.aishell.task.gateway.PollResult;
import com.example.aishell.task.gateway.SubmitResult;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 异步生成任务编排：
 * <ol>
 *   <li>dispatcher 定时认领 QUEUED 任务，提交模型网关并记录 providerTaskId（受最大并发数限制）</li>
 *   <li>poller 定时轮询 RUNNING 任务，成功后立即下载产物转存对象存储并写 generation_record</li>
 *   <li>失败或超过 30 分钟超时则标记 FAILED 并退还预扣积分</li>
 * </ol>
 * 网络调用与存储 IO 均放在数据库事务之外，状态落库使用条件更新保证并发安全。
 */
@Service
public class TaskExecutionService {

    private static final Logger log = LoggerFactory.getLogger(TaskExecutionService.class);

    private final AiTaskRepository aiTaskRepository;
    private final GenerationRecordRepository generationRecordRepository;
    private final ModelGateway modelGateway;
    private final ArtifactStorage artifactStorage;
    private final BalanceService balanceService;
    private final TaskProperties taskProperties;
    private final AiProperties aiProperties;
    private final TransactionTemplate transactionTemplate;

    public TaskExecutionService(AiTaskRepository aiTaskRepository,
                                GenerationRecordRepository generationRecordRepository,
                                ModelGateway modelGateway,
                                ArtifactStorage artifactStorage,
                                BalanceService balanceService,
                                TaskProperties taskProperties,
                                AiProperties aiProperties,
                                TransactionTemplate transactionTemplate) {
        this.aiTaskRepository = aiTaskRepository;
        this.generationRecordRepository = generationRecordRepository;
        this.modelGateway = modelGateway;
        this.artifactStorage = artifactStorage;
        this.balanceService = balanceService;
        this.taskProperties = taskProperties;
        this.aiProperties = aiProperties;
        this.transactionTemplate = transactionTemplate;
    }

    @Scheduled(fixedDelayString = "${app.task.dispatch-interval-ms:3000}",
            initialDelayString = "${app.task.initial-delay-ms:3000}")
    public void scheduledDispatch() {
        try {
            dispatchQueued();
        } catch (RuntimeException ex) {
            log.error("生成任务调度异常", ex);
        }
    }

    @Scheduled(fixedDelayString = "${app.task.poll-interval-ms:10000}",
            initialDelayString = "${app.task.initial-delay-ms:3000}")
    public void scheduledPoll() {
        try {
            pollRunning();
        } catch (RuntimeException ex) {
            log.error("生成任务轮询异常", ex);
        }
    }

    /** 认领并提交队列中的任务，最多同时运行 max-concurrent 个。 */
    public void dispatchQueued() {
        long running = aiTaskRepository.countByStatus(TaskStatus.RUNNING);
        int capacity = (int) Math.max(0, taskProperties.getMaxConcurrent() - running);
        if (capacity <= 0) {
            return;
        }
        List<AiTask> queued = aiTaskRepository.findByStatusOrderByIdAsc(TaskStatus.QUEUED, PageRequest.of(0, capacity));
        for (AiTask candidate : queued) {
            try {
                dispatchOne(candidate.getId());
            } catch (RuntimeException ex) {
                log.error("提交生成任务失败 taskId={}: {}", candidate.getId(), ex.getMessage());
                failTask(candidate.getId(), "提交生成任务失败：" + rootMessage(ex));
            }
        }
    }

    private void dispatchOne(Long taskId) {
        Boolean claimed = transactionTemplate.execute(tx ->
                aiTaskRepository.claim(taskId, TaskStatus.QUEUED, TaskStatus.RUNNING, LocalDateTime.now()) == 1);
        if (!Boolean.TRUE.equals(claimed)) {
            return;
        }
        AiTask task = aiTaskRepository.findById(taskId).orElse(null);
        if (task == null) {
            return;
        }
        SubmitResult submitResult = modelGateway.submit(task);
        if (submitResult.immediateResult() != null) {
            handlePollResult(taskId, submitResult.immediateResult());
            return;
        }
        String providerTaskId = submitResult.providerTaskId();
        if (providerTaskId != null && !providerTaskId.isBlank()) {
            transactionTemplate.executeWithoutResult(tx ->
                    aiTaskRepository.updateProviderTaskId(taskId, providerTaskId));
        }
    }

    /** 轮询所有 RUNNING 任务：处理完成、失败与超时。 */
    public void pollRunning() {
        List<AiTask> runningTasks = aiTaskRepository.findByStatusOrderByIdAsc(TaskStatus.RUNNING, PageRequest.of(0, 50));
        for (AiTask task : runningTasks) {
            try {
                LocalDateTime deadline = task.getStartedAt() == null
                        ? null
                        : task.getStartedAt().plusSeconds(aiProperties.getTaskTimeoutSeconds());
                if (deadline != null && deadline.isBefore(LocalDateTime.now())) {
                    log.warn("生成任务轮询超时 taskId={} providerTaskId={}", task.getId(), task.getProviderTaskId());
                    failTask(task.getId(), "生成任务超时（超过 " + aiProperties.getTaskTimeoutSeconds() + " 秒）");
                    continue;
                }
                PollResult result = modelGateway.poll(task);
                if (result == null || result.status() == null || result.status() == GatewayStatus.RUNNING) {
                    continue;
                }
                handlePollResult(task.getId(), result);
            } catch (RuntimeException ex) {
                // 网络异常等临时错误不立即失败，等待下次轮询重试，直至超时
                log.warn("轮询生成任务失败，稍后重试 taskId={}: {}", task.getId(), ex.getMessage());
            }
        }
    }

    private void handlePollResult(Long taskId, PollResult result) {
        if (result.status() == GatewayStatus.FAILED) {
            failTask(taskId, result.errorMessage() == null ? "模型生成失败" : result.errorMessage());
            return;
        }
        if (result.status() != GatewayStatus.SUCCEEDED) {
            return;
        }
        if (result.artifacts().isEmpty()) {
            failTask(taskId, "模型未返回任何生成产物");
            return;
        }
        AiTask task = aiTaskRepository.findById(taskId).orElse(null);
        if (task == null || task.getStatus() != TaskStatus.RUNNING) {
            return;
        }

        // 大文件下载与上传放在事务外，避免转存期间长时间占用数据库连接；
        // 记录落库用独立短事务，若状态已变化或写入失败则清理刚上传的对象，防止产生孤儿文件。
        List<StoredArtifact> storedArtifacts = new ArrayList<>();
        try {
            for (GeneratedArtifact artifact : result.artifacts()) {
                String keyPrefix = "tasks/" + taskId + "/seg-" + artifact.segmentNo();
                StoredObject stored = artifactStorage.store(keyPrefix, artifact);
                storedArtifacts.add(new StoredArtifact(artifact, stored));
            }
            boolean committed = Boolean.TRUE.equals(transactionTemplate.execute(tx -> {
                int updated = aiTaskRepository.markFinished(
                        taskId, TaskStatus.RUNNING, TaskStatus.SUCCEEDED, null, LocalDateTime.now());
                if (updated != 1) {
                    return false;
                }
                AiTask current = aiTaskRepository.findById(taskId).orElse(null);
                if (current == null) {
                    return false;
                }
                for (StoredArtifact item : storedArtifacts) {
                    GeneratedArtifact artifact = item.artifact();
                    StoredObject stored = item.stored();
                    GenerationRecord record = new GenerationRecord();
                    record.setTaskId(taskId);
                    record.setUserId(current.getUserId());
                    record.setSegmentNo(artifact.segmentNo());
                    record.setMediaType(artifact.mediaType());
                    record.setObjectKey(stored.objectKey());
                    record.setUrl(stored.url());
                    record.setThumbnailUrl(artifact.thumbnailUrl());
                    record.setDuration(artifact.duration());
                    record.setWidth(artifact.width());
                    record.setHeight(artifact.height());
                    record.setStatus(GenerationRecord.STATUS_ACTIVE);
                    generationRecordRepository.save(record);
                }
                return true;
            }));
            if (!committed) {
                log.warn("任务状态已变更，回滚已转存产物 taskId={}", taskId);
                deleteStoredArtifacts(storedArtifacts);
            }
        } catch (RuntimeException ex) {
            deleteStoredArtifacts(storedArtifacts);
            throw ex;
        }
    }

    private void deleteStoredArtifacts(List<StoredArtifact> storedArtifacts) {
        for (StoredArtifact item : storedArtifacts) {
            try {
                artifactStorage.delete(item.stored().objectKey());
            } catch (RuntimeException cleanupError) {
                log.warn("清理未落库产物失败 objectKey={}: {}", item.stored().objectKey(), cleanupError.getMessage());
            }
        }
    }

    private record StoredArtifact(GeneratedArtifact artifact, StoredObject stored) {
    }

    /** 标记任务失败并在同一事务内退还预扣积分、写入退款流水。 */
    private void failTask(Long taskId, String errorMessage) {
        transactionTemplate.executeWithoutResult(tx -> {
            AiTask task = aiTaskRepository.findById(taskId).orElse(null);
            if (task == null) {
                return;
            }
            int updated = aiTaskRepository.markFinished(
                    taskId, TaskStatus.RUNNING, TaskStatus.FAILED, truncate(errorMessage, 500), LocalDateTime.now());
            if (updated == 1) {
                balanceService.refund(task.getUserId(), "TASK-" + task.getId(), task.getCostAmount(),
                        "生成任务失败，退还预扣积分");
                log.info("生成任务失败已退积分 taskId={} userId={} points={}", taskId, task.getUserId(), task.getCostAmount());
            }
        });
    }

    private String rootMessage(Throwable ex) {
        Throwable current = ex;
        while (current.getCause() != null && current.getCause() != current) {
            current = current.getCause();
        }
        return current.getMessage() == null ? current.getClass().getSimpleName() : current.getMessage();
    }

    private String truncate(String text, int maxLength) {
        if (text == null || text.length() <= maxLength) {
            return text;
        }
        return text.substring(0, maxLength);
    }
}
