package com.example.aishell.account;

import com.example.aishell.common.BusinessException;
import com.example.aishell.model.PricingService;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 账户积分与流水服务：余额字段保存积分（1 元 = 100 积分），所有积分变动均通过原子 SQL 完成并写入 balance_ledger。
 */
@Service
public class BalanceService {

    private final UserAccountRepository accountRepository;
    private final BalanceLedgerRepository ledgerRepository;
    private final PricingService pricingService;

    public BalanceService(UserAccountRepository accountRepository,
                          BalanceLedgerRepository ledgerRepository,
                          PricingService pricingService) {
        this.accountRepository = accountRepository;
        this.ledgerRepository = ledgerRepository;
        this.pricingService = pricingService;
    }

    @Transactional(readOnly = true)
    public BigDecimal getBalance(Long userId) {
        return accountRepository.findById(userId)
                .map(UserAccount::getBalance)
                .orElseThrow(() -> new BusinessException("账户不存在"));
    }

    /** 积分预扣：积分充足才扣减，写入 CONSUME 流水。 */
    @Transactional
    public BigDecimal consume(Long userId, String orderNo, BigDecimal amount, String remark) {
        BigDecimal normalized = normalize(amount);
        int rows = accountRepository.deduct(userId, normalized, LocalDateTime.now());
        if (rows != 1) {
            throw new BusinessException("积分不足，请先充值积分");
        }
        BigDecimal balanceAfter = getBalance(userId);
        writeLedger(userId, orderNo, normalized.negate(), balanceAfter, BalanceLedger.BIZ_CONSUME, remark);
        return balanceAfter;
    }

    /** 充值入账：按 1 元 = 100 积分换算后增加积分并写入 RECHARGE 流水。 */
    @Transactional
    public BigDecimal recharge(Long userId, String orderNo, BigDecimal yuanAmount, String remark) {
        BigDecimal points = normalize(pricingService.toPoints(yuanAmount));
        int rows = accountRepository.credit(userId, points, LocalDateTime.now());
        if (rows != 1) {
            throw new BusinessException("账户不存在，充值入账失败");
        }
        BigDecimal balanceAfter = getBalance(userId);
        String pointsRemark = "充值 ¥" + yuanAmount + "，到账 " + points.stripTrailingZeros().toPlainString()
                + " 积分（1 元 = " + pricingService.pointsPerYuan().stripTrailingZeros().toPlainString() + " 积分）";
        writeLedger(userId, orderNo, points, balanceAfter, BalanceLedger.BIZ_RECHARGE,
                pointsRemark + (remark == null || remark.isBlank() ? "" : "；" + remark));
        return balanceAfter;
    }

    /** 任务失败退还预扣积分，写入 REFUND 流水。 */
    @Transactional
    public BigDecimal refund(Long userId, String orderNo, BigDecimal amount, String remark) {
        BigDecimal normalized = normalize(amount);
        if (normalized.signum() <= 0) {
            return getBalance(userId);
        }
        int rows = accountRepository.credit(userId, normalized, LocalDateTime.now());
        if (rows != 1) {
            throw new BusinessException("账户不存在，退款失败");
        }
        BigDecimal balanceAfter = getBalance(userId);
        writeLedger(userId, orderNo, normalized, balanceAfter, BalanceLedger.BIZ_REFUND, remark);
        return balanceAfter;
    }

    private void writeLedger(Long userId, String orderNo, BigDecimal changeAmount,
                             BigDecimal balanceAfter, String bizType, String remark) {
        BalanceLedger ledger = new BalanceLedger();
        ledger.setUserId(userId);
        ledger.setOrderNo(orderNo);
        ledger.setChangeAmount(changeAmount);
        ledger.setBalanceAfter(balanceAfter);
        ledger.setBizType(bizType);
        ledger.setRemark(remark);
        ledgerRepository.save(ledger);
    }

    private BigDecimal normalize(BigDecimal amount) {
        return amount.setScale(4, RoundingMode.HALF_UP);
    }
}
