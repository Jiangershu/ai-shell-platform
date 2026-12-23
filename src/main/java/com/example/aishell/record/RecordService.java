package com.example.aishell.record;

import com.example.aishell.common.BusinessException;
import com.example.aishell.common.PageResponse;
import com.example.aishell.common.ResourceNotFoundException;
import com.example.aishell.storage.ArtifactStorage;
import com.example.aishell.storage.SignedUrlService;
import com.example.aishell.task.AiTask;
import com.example.aishell.task.AiTaskRepository;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * 生成记录删除流程：先移入回收站（产物与任务描述一并置为已删除），
 * 在回收站再次确认后才物理删除记录、任务描述与对象存储文件。
 * 所有操作都以当前登录用户为条件，无法操作他人内容；不做任何定时清理。
 */
@Service
public class RecordService {

    private static final Logger log = LoggerFactory.getLogger(RecordService.class);

    private final GenerationRecordRepository generationRecordRepository;
    private final AiTaskRepository aiTaskRepository;
    private final ArtifactStorage artifactStorage;
    private final SignedUrlService signedUrlService;

    public RecordService(GenerationRecordRepository generationRecordRepository,
                         AiTaskRepository aiTaskRepository,
                         ArtifactStorage artifactStorage,
                         SignedUrlService signedUrlService) {
        this.generationRecordRepository = generationRecordRepository;
        this.aiTaskRepository = aiTaskRepository;
        this.artifactStorage = artifactStorage;
        this.signedUrlService = signedUrlService;
    }

    /** 移入回收站：仅修改状态，文件继续保留。该任务下产物全部移入回收站时，任务描述一并移入。 */
    @Transactional
    public RecordView moveToTrash(Long userId, Long recordId) {
        GenerationRecord record = requireOwned(userId, recordId);
        if (!GenerationRecord.STATUS_DELETED.equals(record.getStatus())) {
            record.setStatus(GenerationRecord.STATUS_DELETED);
            generationRecordRepository.save(record);
            if (generationRecordRepository.countByTaskIdAndStatus(record.getTaskId(), GenerationRecord.STATUS_ACTIVE) == 0) {
                aiTaskRepository.markDeleted(record.getTaskId(), userId);
            }
        }
        return RecordView.from(record, signedUrlService, promptOf(record.getTaskId()));
    }

    /** 从回收站还原：产物恢复 ACTIVE，任务描述同步恢复，文件本来未删除。 */
    @Transactional
    public RecordView restore(Long userId, Long recordId) {
        GenerationRecord record = requireOwned(userId, recordId);
        if (!GenerationRecord.STATUS_DELETED.equals(record.getStatus())) {
            throw new BusinessException("该作品不在回收站中，无需还原");
        }
        record.setStatus(GenerationRecord.STATUS_ACTIVE);
        generationRecordRepository.save(record);
        aiTaskRepository.markRestored(record.getTaskId(), userId);
        return RecordView.from(record, signedUrlService, promptOf(record.getTaskId()));
    }

    /** 删除整个任务：该任务下所有产物与任务描述一起移入回收站，文件暂不清理。 */
    @Transactional
    public void moveTaskToTrash(Long userId, Long taskId) {
        AiTask task = aiTaskRepository.findByIdAndUserIdAndDeletedFalse(taskId, userId)
                .orElseThrow(() -> new ResourceNotFoundException("任务不存在"));
        List<GenerationRecord> active = generationRecordRepository
                .findByTaskIdAndStatus(taskId, GenerationRecord.STATUS_ACTIVE);
        if (active.isEmpty() && generationRecordRepository.countByTaskId(taskId) == 0) {
            // 无产物、无回收站条目的任务（如失败任务）：直接清除描述，避免留下无法在回收站彻底删除的残留
            aiTaskRepository.delete(task);
            return;
        }
        active.forEach(record -> record.setStatus(GenerationRecord.STATUS_DELETED));
        generationRecordRepository.saveAll(active);
        task.setDeleted(true);
        aiTaskRepository.save(task);
    }

    /**
     * 彻底删除：仅允许删除回收站中的记录。
     * 先提交数据库删除，再在事务提交后清理对象存储，避免数据库回滚后出现“记录还在、文件已没”的不一致。
     * 若任务描述已随产物进入回收站且该任务不再有任何记录，则一并物理删除任务描述。
     */
    @Transactional
    public void purge(Long userId, Long recordId) {
        GenerationRecord record = requireOwned(userId, recordId);
        if (!GenerationRecord.STATUS_DELETED.equals(record.getStatus())) {
            throw new BusinessException("请先将作品移入回收站，再执行彻底删除");
        }
        Long taskId = record.getTaskId();
        String objectKey = record.getObjectKey();
        generationRecordRepository.delete(record);
        generationRecordRepository.flush();
        aiTaskRepository.findById(taskId).ifPresent(task -> {
            if (task.isDeleted() && generationRecordRepository.countByTaskId(taskId) == 0) {
                aiTaskRepository.delete(task);
            }
        });
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                try {
                    artifactStorage.delete(objectKey);
                } catch (RuntimeException ex) {
                    log.error("彻底删除记录后清理对象存储失败 objectKey={}", objectKey, ex);
                }
            }
        });
    }

    @Transactional(readOnly = true)
    public PageResponse<RecordView> listTrash(Long userId, int page, int size) {
        Pageable pageable = PageRequest.of(Math.max(0, page), Math.min(100, Math.max(1, size)));
        Page<GenerationRecord> records = generationRecordRepository
                .findByUserIdAndStatusOrderByCreatedAtDesc(userId, GenerationRecord.STATUS_DELETED, pageable);
        Map<Long, String> prompts = promptMap(records.getContent().stream()
                .map(GenerationRecord::getTaskId).toList());
        return PageResponse.of(records, record -> RecordView.from(
                record, signedUrlService, prompts.get(record.getTaskId())));
    }

    private GenerationRecord requireOwned(Long userId, Long recordId) {
        return generationRecordRepository.findByIdAndUserId(recordId, userId)
                .orElseThrow(() -> new ResourceNotFoundException("生成记录不存在"));
    }

    private String promptOf(Long taskId) {
        return aiTaskRepository.findById(taskId).map(AiTask::getPrompt).orElse(null);
    }

    private Map<Long, String> promptMap(List<Long> taskIds) {
        if (taskIds.isEmpty()) {
            return Map.of();
        }
        return aiTaskRepository.findAllById(taskIds).stream()
                .collect(Collectors.toMap(AiTask::getId, AiTask::getPrompt, (a, b) -> a));
    }
}
