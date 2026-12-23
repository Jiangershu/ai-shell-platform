package com.example.aishell.recharge;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Lob;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import java.time.LocalDateTime;

@Entity
@Table(name = "recharge_notify_log")
public class RechargeNotifyLog {

    /** 回调日志ID，主键 */
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** 商户订单号，报文解析失败时为空 */
    @Column(name = "order_no", length = 64)
    private String orderNo;

    /** 原始回调报文 */
    @Lob
    @Column(name = "raw_body", nullable = false)
    private String rawBody;

    /** 验签结果：0失败 1成功 */
    @Column(name = "verify_result", nullable = false)
    private Integer verifyResult = 0;

    /** 处理结果：SUCCESS / DUPLICATE / AMOUNT_MISMATCH / FAIL */
    @Column(name = "process_result", length = 32)
    private String processResult;

    /** 验签或处理失败时的错误信息 */
    @Column(name = "error_message", length = 512)
    private String errorMessage;

    /** 回调接收时间 */
    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    @PrePersist
    void onCreate() {
        if (createdAt == null) {
            createdAt = LocalDateTime.now();
        }
    }

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public String getOrderNo() {
        return orderNo;
    }

    public void setOrderNo(String orderNo) {
        this.orderNo = orderNo;
    }

    public String getRawBody() {
        return rawBody;
    }

    public void setRawBody(String rawBody) {
        this.rawBody = rawBody;
    }

    public Integer getVerifyResult() {
        return verifyResult;
    }

    public void setVerifyResult(Integer verifyResult) {
        this.verifyResult = verifyResult;
    }

    public String getProcessResult() {
        return processResult;
    }

    public void setProcessResult(String processResult) {
        this.processResult = processResult;
    }

    public String getErrorMessage() {
        return errorMessage;
    }

    public void setErrorMessage(String errorMessage) {
        this.errorMessage = errorMessage;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(LocalDateTime createdAt) {
        this.createdAt = createdAt;
    }
}
