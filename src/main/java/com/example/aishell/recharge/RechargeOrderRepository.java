package com.example.aishell.recharge;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface RechargeOrderRepository extends JpaRepository<RechargeOrder, Long> {

    Optional<RechargeOrder> findByOrderNo(String orderNo);

    Page<RechargeOrder> findByUserIdOrderByCreatedAtDesc(Long userId, Pageable pageable);

    List<RechargeOrder> findByStatusAndCreatedAtBeforeOrderByCreatedAtAsc(Integer status, LocalDateTime before);

    /** 幂等关键：仅当订单仍为 PENDING 时更新为成功，影响行数为 1 才允许入账。 */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
            update RechargeOrder o
               set o.status = 1,
                   o.externalTradeNo = :tradeNo,
                   o.paidAt = :paidAt,
                   o.syncStatus = 1,
                   o.lastSyncAt = :paidAt,
                   o.updatedAt = :paidAt
             where o.orderNo = :orderNo
               and o.status = 0
            """)
    int markSuccess(@Param("orderNo") String orderNo,
                    @Param("tradeNo") String tradeNo,
                    @Param("paidAt") LocalDateTime paidAt);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
            update RechargeOrder o
               set o.status = :status,
                   o.updatedAt = :now
             where o.orderNo = :orderNo
               and o.status = 0
            """)
    int updateStatusIfPending(@Param("orderNo") String orderNo,
                              @Param("status") int status,
                              @Param("now") LocalDateTime now);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
            update RechargeOrder o
               set o.syncStatus = :syncStatus,
                   o.lastSyncAt = :now,
                   o.updatedAt = :now
             where o.orderNo = :orderNo
            """)
    int markSyncChecked(@Param("orderNo") String orderNo,
                        @Param("syncStatus") int syncStatus,
                        @Param("now") LocalDateTime now);
}
