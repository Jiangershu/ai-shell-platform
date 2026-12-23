package com.example.aishell.record;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

public interface GenerationRecordRepository extends JpaRepository<GenerationRecord, Long> {

    Optional<GenerationRecord> findByIdAndUserId(Long id, Long userId);

    Page<GenerationRecord> findByUserIdAndStatusOrderByCreatedAtDesc(Long userId, String status, Pageable pageable);

    Page<GenerationRecord> findByUserIdAndStatusAndMediaTypeOrderByCreatedAtDesc(
            Long userId, String status, MediaKind mediaType, Pageable pageable);

    Page<GenerationRecord> findByUserIdAndStatusAndTaskIdOrderBySegmentNoAsc(
            Long userId, String status, Long taskId, Pageable pageable);

    List<GenerationRecord> findByTaskIdAndStatusOrderBySegmentNoAsc(Long taskId, String status);

    List<GenerationRecord> findByTaskIdAndStatus(Long taskId, String status);

    List<GenerationRecord> findByTaskIdInAndStatusOrderByTaskIdAscSegmentNoAsc(Collection<Long> taskIds, String status);

    long countByTaskIdAndStatus(Long taskId, String status);

    long countByTaskId(Long taskId);
}
