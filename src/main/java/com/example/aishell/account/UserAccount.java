package com.example.aishell.account;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.LocalDateTime;

@Entity
@Table(name = "user_account")
public class UserAccount {

    /** 用户ID，与 user.id 一对一 */
    @Id
    @Column(name = "user_id")
    private Long userId;

    /** 积分余额（1 元 = 100 积分） */
    @Column(nullable = false, precision = 12, scale = 4)
    private BigDecimal balance = new BigDecimal("0.0000");

    /** 乐观锁版本 */
    @Column(nullable = false)
    private Integer version = 0;

    /** 余额最后更新时间 */
    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;

    @PrePersist
    void onCreate() {
        if (balance == null) {
            balance = new BigDecimal("0.0000");
        }
        if (version == null) {
            version = 0;
        }
        if (updatedAt == null) {
            updatedAt = LocalDateTime.now();
        }
    }

    @PreUpdate
    void onUpdate() {
        updatedAt = LocalDateTime.now();
    }

    public Long getUserId() {
        return userId;
    }

    public void setUserId(Long userId) {
        this.userId = userId;
    }

    public BigDecimal getBalance() {
        return balance;
    }

    public void setBalance(BigDecimal balance) {
        this.balance = balance;
    }

    public Integer getVersion() {
        return version;
    }

    public void setVersion(Integer version) {
        this.version = version;
    }

    public LocalDateTime getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(LocalDateTime updatedAt) {
        this.updatedAt = updatedAt;
    }
}
