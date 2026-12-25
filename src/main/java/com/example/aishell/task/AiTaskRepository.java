package com.example.aishell.task;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface AiTaskRepository extends JpaRepository<AiTask, Long> {

    Page<AiTask> findByUserIdAndDeletedFalseOrderByCreatedAtDesc(Long userId, Pageable pageable);

    Optional<AiTask> findByIdAndUserIdAndDeletedFalse(Long id, Long userId);

    /** 将任务连同描述一起移入回收站，仅影响当前用户未删除的任务。 */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update AiTask t set t.deleted = true where t.id = :id and t.userId = :userId and t.deleted = false")
    int markDeleted(@Param("id") Long id, @Param("userId") Long userId);

    /** 从回收站还原任务描述。 */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update AiTask t set t.deleted = false where t.id = :id and t.userId = :userId and t.deleted = true")
    int markRestored(@Param("id") Long id, @Param("userId") Long userId);

    List<AiTask> findByStatusOrderByIdAsc(TaskStatus status, Pageable pageable);

    long countByStatus(TaskStatus status);

    /** 条件更新 QUEUED → RUNNING，避免多实例重复提交同一任务。 */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
            update AiTask t
               set t.status = :running,
                   t.startedAt = :now
             where t.id = :id
               and t.status = :queued
            """)
    int claim(@Param("id") Long id,
              @Param("queued") TaskStatus queued,
              @Param("running") TaskStatus running,
              @Param("now") LocalDateTime now);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update AiTask t set t.providerTaskId = :providerTaskId where t.id = :id")
    int updateProviderTaskId(@Param("id") Long id, @Param("providerTaskId") String providerTaskId);

    /** 保存漫剧分镜执行进度与当前分镜的上游任务ID。 */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update AiTask t set t.extraJson = :extraJson, t.providerTaskId = :providerTaskId where t.id = :id")
    int updateComicProgress(@Param("id") Long id,
                            @Param("extraJson") String extraJson,
                            @Param("providerTaskId") String providerTaskId);

    /** 条件更新 RUNNING → 终态（SUCCEEDED / FAILED / CANCELED）。 */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
            update AiTask t
               set t.status = :target,
                   t.errorMessage = :errorMessage,
                   t.finishedAt = :now
             where t.id = :id
               and t.status = :running
            """)
    int markFinished(@Param("id") Long id,
                     @Param("running") TaskStatus running,
                     @Param("target") TaskStatus target,
                     @Param("errorMessage") String errorMessage,
                     @Param("now") LocalDateTime now);
}
