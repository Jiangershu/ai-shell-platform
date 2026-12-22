package com.example.aishell.record;

import com.example.aishell.auth.UserContext;
import com.example.aishell.common.PageResponse;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/records")
public class RecordController {

    private final GenerationRecordRepository generationRecordRepository;

    public RecordController(GenerationRecordRepository generationRecordRepository) {
        this.generationRecordRepository = generationRecordRepository;
    }

    @GetMapping
    public PageResponse<RecordView> list(@RequestParam(defaultValue = "0") int page,
                                         @RequestParam(defaultValue = "20") int size,
                                         @RequestParam(required = false) Long taskId,
                                         @RequestParam(required = false) String mediaType) {
        Long userId = UserContext.require();
        int safePage = Math.max(0, page);
        int safeSize = Math.min(100, Math.max(1, size));
        Pageable pageable = PageRequest.of(safePage, safeSize);
        Page<GenerationRecord> records;
        if (taskId != null) {
            records = generationRecordRepository.findByUserIdAndTaskIdOrderBySegmentNoAsc(userId, taskId, pageable);
        } else if (mediaType != null && !mediaType.isBlank()) {
            records = generationRecordRepository.findByUserIdAndMediaTypeOrderByCreatedAtDesc(
                    userId, MediaKind.parse(mediaType), pageable);
        } else {
            records = generationRecordRepository.findByUserIdOrderByCreatedAtDesc(userId, pageable);
        }
        return PageResponse.of(records, RecordView::from);
    }
}
