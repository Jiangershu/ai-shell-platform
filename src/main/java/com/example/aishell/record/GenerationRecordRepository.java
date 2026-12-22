package com.example.aishell.record;

import java.util.Collection;
import java.util.List;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

public interface GenerationRecordRepository extends JpaRepository<GenerationRecord, Long> {

    Page<GenerationRecord> findByUserIdOrderByCreatedAtDesc(Long userId, Pageable pageable);

    Page<GenerationRecord> findByUserIdAndMediaTypeOrderByCreatedAtDesc(Long userId, MediaKind mediaType, Pageable pageable);

    Page<GenerationRecord> findByUserIdAndTaskIdOrderBySegmentNoAsc(Long userId, Long taskId, Pageable pageable);

    List<GenerationRecord> findByTaskIdOrderBySegmentNoAsc(Long taskId);

    List<GenerationRecord> findByTaskIdInOrderByTaskIdAscSegmentNoAsc(Collection<Long> taskIds);
}
