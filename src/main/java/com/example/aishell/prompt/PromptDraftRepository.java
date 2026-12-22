package com.example.aishell.prompt;

import java.time.LocalDateTime;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface PromptDraftRepository extends JpaRepository<PromptDraft, Long> {

    List<PromptDraft> findByUserIdAndStatusOrderByCreatedAtDesc(Long userId, DraftStatus status);

    /** 用户继续修改时，旧的 DRAFT 全部置为 SUPERSEDED。 */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
            update PromptDraft d
               set d.status = :superseded,
                   d.updatedAt = :now
             where d.userId = :userId
               and d.status = :draft
            """)
    int supersedeDrafts(@Param("userId") Long userId,
                        @Param("draft") DraftStatus draft,
                        @Param("superseded") DraftStatus superseded,
                        @Param("now") LocalDateTime now);

    /** 确认草稿：仅 DRAFT 状态可变更为 CONFIRMED，防止重复确认创建多个任务。 */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
            update PromptDraft d
               set d.status = :confirmed,
                   d.updatedAt = :now
             where d.id = :id
               and d.userId = :userId
               and d.status = :draft
            """)
    int markConfirmed(@Param("id") Long id,
                      @Param("userId") Long userId,
                      @Param("draft") DraftStatus draft,
                      @Param("confirmed") DraftStatus confirmed,
                      @Param("now") LocalDateTime now);
}
