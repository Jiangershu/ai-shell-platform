package com.example.aishell.account;

import com.example.aishell.common.BusinessException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 账户余额与流水服务：所有余额变动均通过原子 SQL 完成并写入 balance_ledger。
 */
@Service
public class BalanceService {

    private final UserAccountRepository accountRepository;
    private final BalanceLedgerRepository ledgerRepository;

    public BalanceService(UserAccountRepository accountRepository, BalanceLedgerRepository ledgerRepository) {
        this.accountRepository = accountRepository;
        this.ledgerRepository = ledgerRepository;
    }

    @Transactional(readOnly = true)
    public BigDecimal getBalance(Long userId) {
        return accountRepository.findById(userId)
                .map(UserAccount::getBalance)
                .orElseThrow(() -> new BusinessException("账户不存在"));
    }

    /** 任务预扣：余额充足才扣减，写入 CONSUME 流水。 */
    @Transactional
    public BigDecimal consume(Long userId, String orderNo, BigDecimal amount, String remark) {
        BigDecimal normalized = normalize(amount);
        int rows = accountRepository.deduct(userId, normalized, LocalDateTime.now());
        if (rows != 1) {
            throw new BusinessException("余额不足，请先充值");
        }
        BigDecimal balanceAfter = getBalance(userId);
        writeLedger(userId, orderNo, normalized.negate(), balanceAfter, BalanceLedger.BIZ_CONSUME, remark);
        return balanceAfter;
    }

    /** 充值入账：增加余额并写入 RECHARGE 流水。 */
    @Transactional
    public BigDecimal recharge(Long userId, String orderNo, BigDecimal amount, String remark) {
        BigDecimal normalized = normalize(amount);
        int rows = accountRepository.credit(userId, normalized, LocalDateTime.now());
        if (rows != 1) {
            throw new BusinessException("账户不存在，充值入账失败");
        }
        BigDecimal balanceAfter = getBalance(userId);
        writeLedger(userId, orderNo, normalized, balanceAfter, BalanceLedger.BIZ_RECHARGE, remark);
        return balanceAfter;
    }

    /** 任务失败退还预扣费用，写入 REFUND 流水。 */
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
