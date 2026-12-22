package com.example.aishell.recharge;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 充值订单补偿任务：回调丢失时，定时扫描超时仍为 PENDING 的订单并查询外部状态。
 */
@Component
public class RechargeCompensationJob {

    private static final Logger log = LoggerFactory.getLogger(RechargeCompensationJob.class);

    private final RechargeService rechargeService;

    public RechargeCompensationJob(RechargeService rechargeService) {
        this.rechargeService = rechargeService;
    }

    @Scheduled(fixedDelayString = "${app.recharge.compensate-interval-ms:60000}",
            initialDelayString = "${app.recharge.compensate-initial-delay-ms:60000}")
    public void run() {
        try {
            int synced = rechargeService.compensatePendingOrders();
            if (synced > 0) {
                log.info("充值订单补偿完成，本次入账 {} 笔", synced);
            }
        } catch (RuntimeException ex) {
            log.error("充值订单补偿任务执行异常", ex);
        }
    }
}
