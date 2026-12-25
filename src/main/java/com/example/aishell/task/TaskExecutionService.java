package com.example.aishell.task;

import com.example.aishell.account.BalanceService;
import com.example.aishell.config.AiProperties;
import com.example.aishell.config.TaskProperties;
import com.example.aishell.prompt.Storyboard;
import com.example.aishell.record.GenerationRecord;
import com.example.aishell.record.GenerationRecordRepository;
import com.example.aishell.storage.ArtifactStorage;
import com.example.aishell.storage.StoredObject;
import com.example.aishell.task.gateway.GeneratedArtifact;
import com.example.aishell.task.gateway.GatewayStatus;
import com.example.aishell.task.gateway.ModelGateway;
import com.example.aishell.task.gateway.PollResult;
import com.example.aishell.task.gateway.SubmitResult;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/**
 * 异步生成任务编排：
 * <ol>
 *   <li>dispatcher 定时认领 QUEUED 任务，提交模型网关并记录 providerTaskId（受最大并发数限制）</li>
 *   <li>poller 定时轮询 RUNNING 任务，成功后立即下载产物转存对象存储并写 generation_record</li>
 *   <li>漫剧按分镜表逐段提交 Seedance，每段独立轮询与转存，全部成功后任务完成；
 *       单段失败最多重试 1 次，最终失败时保留已成功分镜并按成功秒数折算退还积分</li>
 *   <li>失败或超过 30 分钟超时则标记 FAILED 并退还预扣积分</li>
 * </ol>
 * 网络调用与存储 IO 均放在数据库事务之外，状态落库使用条件更新保证并发安全。
 */
@Service
public class TaskExecutionService {

    private static final Logger log = LoggerFactory.getLogger(TaskExecutionService.class);

    /** 单段总尝试次数（首次提交 + 1 次自动重试）。 */
    private static final int MAX_SEGMENT_ATTEMPTS = 2;

    private final AiTaskRepository aiTaskRepository;
    private final GenerationRecordRepository generationRecordRepository;
    private final ModelGateway modelGateway;
    private final ArtifactStorage artifactStorage;
    private final BalanceService balanceService;
    private final TaskProperties taskProperties;
    private final AiProperties aiProperties;
    private final TransactionTemplate transactionTemplate;
    private final JsonMapper jsonMapper;

    public TaskExecutionService(AiTaskRepository aiTaskRepository,
                                GenerationRecordRepository generationRecordRepository,
                                ModelGateway modelGateway,
                                ArtifactStorage artifactStorage,
                                BalanceService balanceService,
                                TaskProperties taskProperties,
                                AiProperties aiProperties,
                                TransactionTemplate transactionTemplate,
                                JsonMapper jsonMapper) {
        this.aiTaskRepository = aiTaskRepository;
        this.generationRecordRepository = generationRecordRepository;
        this.modelGateway = modelGateway;
        this.artifactStorage = artifactStorage;
        this.balanceService = balanceService;
        this.taskProperties = taskProperties;
        this.aiProperties = aiProperties;
        this.transactionTemplate = transactionTemplate;
        this.jsonMapper = jsonMapper;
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
                AiTask current = aiTaskRepository.findById(candidate.getId()).orElse(null);
                Storyboard.ExecutionPlan plan = comicPlan(current);
                if (current != null && plan != null) {
                    Storyboard.ExecutionPlan.Item item = plan.runningItem() != null
                            ? plan.runningItem() : plan.pendingItem();
                    if (item != null) {
                        segmentFailure(current, plan, plan.items.indexOf(item),
                                "提交生成任务失败：" + rootMessage(ex));
                        continue;
                    }
                }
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
        Storyboard.ExecutionPlan plan = comicPlan(task);
        if (plan != null) {
            dispatchNextSegment(task, plan);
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
                Storyboard.ExecutionPlan plan = comicPlan(task);
                if (plan != null) {
                    pollComicSegment(task, plan);
                    continue;
                }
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

    private Storyboard.ExecutionPlan comicPlan(AiTask task) {
        return task == null ? null : Storyboard.ExecutionPlan.parse(task.getExtraJson(), jsonMapper);
    }

    /** 提交漫剧的下一个待执行分镜（每个分镜 = 一次独立的 Seedance 任务）。 */
    private void dispatchNextSegment(AiTask task, Storyboard.ExecutionPlan plan) {
        Storyboard.ExecutionPlan.Item item = plan.pendingItem();
        if (item == null) {
            return;
        }
        int index = plan.items.indexOf(item);
        AiTask segmentTask = buildSegmentTask(task, plan, index);
        item.attempts++;
        log.info("提交漫剧分镜 taskId={} segmentNo={}/{} duration={}s attempt={}",
                task.getId(), item.no, plan.items.size(), item.duration, item.attempts);
        try {
            SubmitResult submit = modelGateway.submit(segmentTask);
            if (submit.immediateResult() != null) {
                handleSegmentResult(task, plan, index, submit.immediateResult());
                return;
            }
            String providerTaskId = submit.providerTaskId();
            if (providerTaskId != null && !providerTaskId.isBlank()) {
                item.status = "RUNNING";
                item.providerTaskId = providerTaskId;
                item.startedAt = System.currentTimeMillis();
                transactionTemplate.executeWithoutResult(tx ->
                        aiTaskRepository.updateComicProgress(task.getId(), plan.toJson(jsonMapper), providerTaskId));
            }
        } catch (RuntimeException ex) {
            segmentFailure(task, plan, index, "提交分镜失败：" + rootMessage(ex));
        }
    }

    /** 轮询当前运行中的分镜。 */
    private void pollComicSegment(AiTask task, Storyboard.ExecutionPlan plan) {
        Storyboard.ExecutionPlan.Item item = plan.runningItem();
        if (item == null) {
            // 上一轮分镜失败并已重置为 PENDING，在下一次轮询中继续重试
            if (plan.pendingItem() != null) {
                dispatchNextSegment(task, plan);
            }
            return;
        }
        int index = plan.items.indexOf(item);
        long timeoutMs = Math.max(5L, aiProperties.getTaskTimeoutSeconds()) * 1000L;
        if (item.startedAt > 0 && System.currentTimeMillis() - item.startedAt > timeoutMs) {
            segmentFailure(task, plan, index,
                    "分镜生成超时（超过 " + aiProperties.getTaskTimeoutSeconds() + " 秒）");
            return;
        }
        AiTask segmentTask = buildSegmentTask(task, plan, index);
        PollResult result = modelGateway.poll(segmentTask);
        if (result == null || result.status() == null || result.status() == GatewayStatus.RUNNING) {
            return;
        }
        if (result.status() == GatewayStatus.FAILED) {
            segmentFailure(task, plan, index,
                    result.errorMessage() == null ? "模型生成失败" : result.errorMessage());
            return;
        }
        if (result.status() != GatewayStatus.SUCCEEDED) {
            return;
        }
        if (result.artifacts().isEmpty()) {
            segmentFailure(task, plan, index, "模型未返回任何生成产物");
            return;
        }
        handleSegmentResult(task, plan, index, result);
    }

    /** 构造单次分镜调用所需的任务参数：本镜时长、本镜提示词（含全局锚点与上一镜摘要）。 */
    private AiTask buildSegmentTask(AiTask task, Storyboard.ExecutionPlan plan, int index) {
        Storyboard.ExecutionPlan.Item item = plan.items.get(index);
        List<Storyboard.Segment> segments = new ArrayList<>();
        for (Storyboard.ExecutionPlan.Item planItem : plan.items) {
            segments.add(new Storyboard.Segment(planItem.no, planItem.duration, planItem.prompt));
        }
        AiTask segmentTask = new AiTask();
        segmentTask.setId(task.getId());
        segmentTask.setUserId(task.getUserId());
        segmentTask.setTaskType(task.getTaskType());
        segmentTask.setModelId(task.getModelId());
        segmentTask.setModelVersion(task.getModelVersion());
        segmentTask.setAspectRatio(task.getAspectRatio());
        segmentTask.setDuration(item.duration);
        segmentTask.setPrompt(Storyboard.composePrompt(task.getPrompt(), segments, index));
        segmentTask.setProviderTaskId(item.providerTaskId);
        // MockModelGateway 据此只生成 1 个分镜预览；真实网关不读取 extraJson
        segmentTask.setExtraJson("{\"segments\":1,\"segmentDuration\":" + item.duration + "}");
        return segmentTask;
    }

    /** 单个分镜成功：转存产物并落 generation_record，随后推进下一段或完成任务。 */
    private void handleSegmentResult(AiTask task, Storyboard.ExecutionPlan plan,
                                     int index, PollResult result) {
        Storyboard.ExecutionPlan.Item item = plan.items.get(index);
        item.status = "SUCCEEDED";
        item.providerTaskId = "";
        item.startedAt = 0L;
        item.errorMessage = null;
        boolean allSucceeded = plan.allSucceeded();

        List<StoredArtifact> storedArtifacts = new ArrayList<>();
        try {
            for (GeneratedArtifact artifact : result.artifacts()) {
                String keyPrefix = "tasks/" + task.getId() + "/seg-" + item.no;
                StoredObject stored = artifactStorage.store(keyPrefix, artifact);
                storedArtifacts.add(new StoredArtifact(artifact, stored, item.no));
            }
            boolean committed = Boolean.TRUE.equals(transactionTemplate.execute(tx -> {
                AiTask current = aiTaskRepository.findById(task.getId()).orElse(null);
                if (current == null || current.getStatus() != TaskStatus.RUNNING) {
                    return false;
                }
                for (StoredArtifact storedItem : storedArtifacts) {
                    GeneratedArtifact artifact = storedItem.artifact();
                    StoredObject stored = storedItem.stored();
                    GenerationRecord record = new GenerationRecord();
                    record.setTaskId(task.getId());
                    record.setUserId(current.getUserId());
                    record.setSegmentNo(storedItem.segmentNo());
                    record.setMediaType(artifact.mediaType());
                    record.setObjectKey(stored.objectKey());
                    record.setUrl(stored.url());
                    record.setThumbnailUrl(artifact.thumbnailUrl());
                    record.setDuration(item.duration);
                    record.setWidth(artifact.width());
                    record.setHeight(artifact.height());
                    record.setStatus(GenerationRecord.STATUS_ACTIVE);
                    generationRecordRepository.save(record);
                }
                aiTaskRepository.updateComicProgress(task.getId(), plan.toJson(jsonMapper), "");
                if (allSucceeded) {
                    return aiTaskRepository.markFinished(task.getId(), TaskStatus.RUNNING,
                            TaskStatus.SUCCEEDED, null, LocalDateTime.now()) == 1;
                }
                return true;
            }));
            if (!committed) {
                log.warn("任务状态已变更，回滚已转存产物 taskId={} segmentNo={}", task.getId(), item.no);
                deleteStoredArtifacts(storedArtifacts);
                return;
            }
            log.info("漫剧分镜完成 taskId={} segmentNo={}/{} duration={}s allSucceeded={}",
                    task.getId(), item.no, plan.items.size(), item.duration, allSucceeded);
            if (!allSucceeded) {
                AiTask refreshed = aiTaskRepository.findById(task.getId()).orElse(null);
                Storyboard.ExecutionPlan refreshedPlan = comicPlan(refreshed);
                if (refreshed != null && refreshed.getStatus() == TaskStatus.RUNNING && refreshedPlan != null) {
                    dispatchNextSegment(refreshed, refreshedPlan);
                }
            }
        } catch (RuntimeException ex) {
            deleteStoredArtifacts(storedArtifacts);
            throw ex;
        }
    }

    /** 单段失败：允许自动重试一次；重试耗尽则任务失败，保留成功片段并按成功秒数折算退款。 */
    private void segmentFailure(AiTask task, Storyboard.ExecutionPlan plan,
                                int index, String errorMessage) {
        Storyboard.ExecutionPlan.Item item = plan.items.get(index);
        item.errorMessage = truncate(errorMessage, 200);
        if (item.attempts < MAX_SEGMENT_ATTEMPTS) {
            item.status = "PENDING";
            item.providerTaskId = "";
            item.startedAt = 0L;
            aiTaskRepository.updateComicProgress(task.getId(), plan.toJson(jsonMapper), "");
            log.warn("漫剧分镜生成失败，准备重试 taskId={} segmentNo={} attempt={} reason={}",
                    task.getId(), item.no, item.attempts, item.errorMessage);
            return;
        }
        item.status = "FAILED";
        item.providerTaskId = "";
        item.startedAt = 0L;
        int successfulSeconds = plan.successfulSeconds();
        BigDecimal refund = task.getCostAmount();
        if (successfulSeconds > 0 && plan.totalDuration > 0) {
            refund = task.getCostAmount()
                    .multiply(BigDecimal.valueOf(successfulSeconds))
                    .divide(BigDecimal.valueOf(plan.totalDuration), 4, RoundingMode.HALF_UP);
        }
        BigDecimal finalRefund = refund;
        String message = "第 " + item.no + " 个分镜生成失败：" + truncate(errorMessage, 300);
        log.warn("漫剧任务失败 taskId={} segmentNo={} successfulSeconds={}/{} refund={} reason={}",
                task.getId(), item.no, successfulSeconds, plan.totalDuration, finalRefund, message);
        transactionTemplate.executeWithoutResult(tx -> {
            int updated = aiTaskRepository.markFinished(task.getId(), TaskStatus.RUNNING,
                    TaskStatus.FAILED, truncate(message, 500), LocalDateTime.now());
            if (updated == 1) {
                aiTaskRepository.updateComicProgress(task.getId(), plan.toJson(jsonMapper), "");
                balanceService.refund(task.getUserId(), "TASK-" + task.getId(), finalRefund,
                        "漫剧分镜失败，退还" + successfulSeconds + "/" + plan.totalDuration + "秒对应积分");
            }
        });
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
                storedArtifacts.add(new StoredArtifact(artifact, stored, artifact.segmentNo()));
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
                    record.setSegmentNo(item.segmentNo());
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

    private record StoredArtifact(GeneratedArtifact artifact, StoredObject stored, int segmentNo) {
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
