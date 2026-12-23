package com.example.aishell.record;

import com.example.aishell.auth.UserContext;
import com.example.aishell.common.PageResponse;
import com.example.aishell.storage.SignedUrlService;
import com.example.aishell.task.AiTask;
import com.example.aishell.task.AiTaskRepository;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/records")
public class RecordController {

    private final GenerationRecordRepository generationRecordRepository;
    private final AiTaskRepository aiTaskRepository;
    private final RecordService recordService;
    private final SignedUrlService signedUrlService;

    public RecordController(GenerationRecordRepository generationRecordRepository,
                            AiTaskRepository aiTaskRepository,
                            RecordService recordService,
                            SignedUrlService signedUrlService) {
        this.generationRecordRepository = generationRecordRepository;
        this.aiTaskRepository = aiTaskRepository;
        this.recordService = recordService;
        this.signedUrlService = signedUrlService;
    }

    /** 历史列表：只返回未删除（ACTIVE）的记录。 */
    @GetMapping
    public PageResponse<RecordView> list(@RequestParam(defaultValue = "0") int page,
                                         @RequestParam(defaultValue = "20") int size,
                                         @RequestParam(required = false) Long taskId,
                                         @RequestParam(required = false) String mediaType) {
        Long userId = UserContext.require();
        int safePage = Math.max(0, page);
        int safeSize = Math.min(100, Math.max(1, size));
        Pageable pageable = PageRequest.of(safePage, safeSize);
        String active = GenerationRecord.STATUS_ACTIVE;
        Page<GenerationRecord> records;
        if (taskId != null) {
            records = generationRecordRepository
                    .findByUserIdAndStatusAndTaskIdOrderBySegmentNoAsc(userId, active, taskId, pageable);
        } else if (mediaType != null && !mediaType.isBlank()) {
            records = generationRecordRepository.findByUserIdAndStatusAndMediaTypeOrderByCreatedAtDesc(
                    userId, active, MediaKind.parse(mediaType), pageable);
        } else {
            records = generationRecordRepository.findByUserIdAndStatusOrderByCreatedAtDesc(userId, active, pageable);
        }
        Map<Long, String> prompts = aiTaskRepository.findAllById(records.getContent().stream()
                .map(GenerationRecord::getTaskId).toList()).stream()
                .collect(Collectors.toMap(AiTask::getId, AiTask::getPrompt, (a, b) -> a));
        return PageResponse.of(records, record -> RecordView.from(
                record, signedUrlService, prompts.get(record.getTaskId())));
    }

    /** 回收站列表：仅当前用户自己删除的记录（含任务描述）。 */
    @GetMapping("/trash")
    public PageResponse<RecordView> trash(@RequestParam(defaultValue = "0") int page,
                                          @RequestParam(defaultValue = "20") int size) {
        return recordService.listTrash(UserContext.require(), page, size);
    }

    /** 删除（移入回收站），不物理删除文件。 */
    @PostMapping("/{id}/trash")
    public RecordView moveToTrash(@PathVariable("id") Long id) {
        return recordService.moveToTrash(UserContext.require(), id);
    }

    /** 从回收站还原作品与任务描述。 */
    @PostMapping("/{id}/restore")
    public RecordView restore(@PathVariable("id") Long id) {
        return recordService.restore(UserContext.require(), id);
    }

    /** 在回收站中再次确认删除：物理删除记录并清理对象存储文件。 */
    @DeleteMapping("/{id}")
    public void purge(@PathVariable("id") Long id) {
        recordService.purge(UserContext.require(), id);
    }
}
