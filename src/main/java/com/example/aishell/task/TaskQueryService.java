package com.example.aishell.task;

import com.example.aishell.common.PageResponse;
import com.example.aishell.common.ResourceNotFoundException;
import com.example.aishell.record.GenerationRecord;
import com.example.aishell.record.GenerationRecordRepository;
import com.example.aishell.record.RecordView;
import com.example.aishell.task.dto.TaskView;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 历史任务与产物查询：所有查询强制以当前 userId 过滤，防止越权访问他人数据。
 */
@Service
public class TaskQueryService {

    private final AiTaskRepository aiTaskRepository;
    private final GenerationRecordRepository generationRecordRepository;

    public TaskQueryService(AiTaskRepository aiTaskRepository,
                            GenerationRecordRepository generationRecordRepository) {
        this.aiTaskRepository = aiTaskRepository;
        this.generationRecordRepository = generationRecordRepository;
    }

    @Transactional(readOnly = true)
    public PageResponse<TaskView> list(Long userId, int page, int size) {
        int safePage = Math.max(0, page);
        int safeSize = Math.min(50, Math.max(1, size));
        Page<AiTask> tasks = aiTaskRepository.findByUserIdOrderByCreatedAtDesc(userId, PageRequest.of(safePage, safeSize));
        List<Long> taskIds = tasks.getContent().stream().map(AiTask::getId).toList();
        Map<Long, List<RecordView>> recordsByTask = taskIds.isEmpty()
                ? Map.of()
                : generationRecordRepository.findByTaskIdInOrderByTaskIdAscSegmentNoAsc(taskIds).stream()
                        .collect(Collectors.groupingBy(
                                GenerationRecord::getTaskId,
                                Collectors.mapping(RecordView::from, Collectors.toList())));
        return PageResponse.of(tasks, task -> toView(task, recordsByTask.getOrDefault(task.getId(), List.of())));
    }

    @Transactional(readOnly = true)
    public TaskView get(Long userId, Long taskId) {
        AiTask task = aiTaskRepository.findByIdAndUserId(taskId, userId)
                .orElseThrow(() -> new ResourceNotFoundException("任务不存在"));
        List<RecordView> records = generationRecordRepository.findByTaskIdOrderBySegmentNoAsc(taskId).stream()
                .map(RecordView::from)
                .toList();
        return toView(task, records);
    }

    private TaskView toView(AiTask task, List<RecordView> records) {
        return new TaskView(
                task.getId(),
                task.getTaskType(),
                task.getModelId(),
                task.getModelVersion(),
                task.getDraftId(),
                task.getPrompt(),
                task.getDuration(),
                task.getCostAmount(),
                task.getProviderTaskId(),
                task.getStatus() == null ? null : task.getStatus().name(),
                task.getErrorMessage(),
                task.getExtraJson(),
                task.getCreatedAt(),
                task.getStartedAt(),
                task.getFinishedAt(),
                records);
    }
}
