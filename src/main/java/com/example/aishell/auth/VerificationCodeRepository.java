package com.example.aishell.auth;

import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface VerificationCodeRepository extends JpaRepository<VerificationCode, Long> {

    Optional<VerificationCode> findTopByTargetAndTargetTypeAndSceneAndUsedOrderByCreatedAtDesc(
            String target, String targetType, String scene, Integer used);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update VerificationCode c set c.used = 1 where c.id = :id and c.used = 0")
    int markUsed(@Param("id") Long id);
}
