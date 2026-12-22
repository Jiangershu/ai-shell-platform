package com.example.aishell.account;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface UserAccountRepository extends JpaRepository<UserAccount, Long> {

    /** 原子预扣：仅当余额充足时扣减成功，返回影响行数。 */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
            update UserAccount a
               set a.balance = a.balance - :amount,
                   a.version = a.version + 1,
                   a.updatedAt = :now
             where a.userId = :userId
               and a.balance >= :amount
            """)
    int deduct(@Param("userId") Long userId, @Param("amount") BigDecimal amount, @Param("now") LocalDateTime now);

    /** 原子入账：充值/退款增加余额。 */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
            update UserAccount a
               set a.balance = a.balance + :amount,
                   a.version = a.version + 1,
                   a.updatedAt = :now
             where a.userId = :userId
            """)
    int credit(@Param("userId") Long userId, @Param("amount") BigDecimal amount, @Param("now") LocalDateTime now);
}
