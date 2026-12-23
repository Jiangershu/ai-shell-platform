package com.example.aishell.task;

import com.example.aishell.common.PageResponse;
import com.example.aishell.common.ResourceNotFoundException;
import com.example.aishell.record.GenerationRecord;
import com.example.aishell.record.GenerationRecordRepository;
import com.example.aishell.record.RecordView;
import com.example.aishell.storage.SignedUrlService;
import com.example.aishell.task.dto.TaskView;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 历史任务与产物查询：所有查询强制以当前 userId 过滤，并排除已移入回收站的任务与描述。
 */
@Service
public class TaskQueryService {

    private final AiTaskRepository aiTaskRepository;
    private final GenerationRecordRepository generationRecordRepository;
    private final SignedUrlService signedUrlService;

    public TaskQueryService(AiTaskRepository aiTaskRepository,
                            GenerationRecordRepository generationRecordRepository,
                            SignedUrlService signedUrlService) {
        this.aiTaskRepository = aiTaskRepository;
        this.generationRecordRepository = generationRecordRepository;
        this.signedUrlService = signedUrlService;
    }

    @Transactional(readOnly = true)
    public PageResponse<TaskView> list(Long userId, int page, int size) {
        int safePage = Math.max(0, page);
        int safeSize = Math.min(50, Math.max(1, size));
        Page<AiTask> tasks = aiTaskRepository.findByUserIdAndDeletedFalseOrderByCreatedAtDesc(
                userId, PageRequest.of(safePage, safeSize));
        List<Long> taskIds = tasks.getContent().stream().map(AiTask::getId).toList();
        String active = GenerationRecord.STATUS_ACTIVE;
        Map<Long, List<GenerationRecord>> recordsByTask = taskIds.isEmpty()
                ? Map.of()
                : generationRecordRepository.findByTaskIdInAndStatusOrderByTaskIdAscSegmentNoAsc(taskIds, active).stream()
                        .collect(Collectors.groupingBy(GenerationRecord::getTaskId, Collectors.toList()));
        return PageResponse.of(tasks, task -> toView(task, recordsByTask.getOrDefault(task.getId(), List.of())));
    }

    @Transactional(readOnly = true)
    public TaskView get(Long userId, Long taskId) {
        AiTask task = aiTaskRepository.findByIdAndUserIdAndDeletedFalse(taskId, userId)
                .orElseThrow(() -> new ResourceNotFoundException("任务不存在"));
        List<GenerationRecord> records = generationRecordRepository
                .findByTaskIdAndStatusOrderBySegmentNoAsc(taskId, GenerationRecord.STATUS_ACTIVE);
        return toView(task, records);
    }

    private TaskView toView(AiTask task, List<GenerationRecord> records) {
        List<RecordView> views = records.stream()
                .map(record -> RecordView.from(record, signedUrlService, task.getPrompt()))
                .toList();
        return new TaskView(
                task.getId(),
                task.getTaskType(),
                task.getModelId(),
                task.getModelVersion(),
                task.getDraftId(),
                task.getPrompt(),
                task.getDuration(),
                task.getAspectRatio(),
                task.getCostAmount(),
                task.getProviderTaskId(),
                task.getStatus() == null ? null : task.getStatus().name(),
                task.getErrorMessage(),
                task.getExtraJson(),
                task.getCreatedAt(),
                task.getStartedAt(),
                task.getFinishedAt(),
                views);
    }
}
