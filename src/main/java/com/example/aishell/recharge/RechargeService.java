package com.example.aishell.recharge;

import com.example.aishell.account.BalanceService;
import com.example.aishell.common.BusinessException;
import com.example.aishell.common.PageResponse;
import com.example.aishell.config.RechargeProperties;
import com.example.aishell.model.PricingService;
import com.example.aishell.recharge.ExternalRechargeClient.CreateOrderRequest;
import com.example.aishell.recharge.ExternalRechargeClient.CreateOrderResponse;
import com.example.aishell.recharge.ExternalRechargeClient.QueryOrderResponse;
import com.example.aishell.recharge.dto.RechargeOrderView;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class RechargeService {

    private static final Logger log = LoggerFactory.getLogger(RechargeService.class);
    private static final DateTimeFormatter ORDER_NO_TIME = DateTimeFormatter.ofPattern("yyyyMMddHHmmssSSS");

    public enum ProcessResult {
        SUCCESS, DUPLICATE, AMOUNT_MISMATCH, FAIL, IGNORED
    }

    private record ProcessedOutcome(ProcessResult result, String error) {
    }

    private final RechargeOrderRepository orderRepository;
    private final RechargeNotifyLogRepository notifyLogRepository;
    private final ExternalRechargeClient externalRechargeClient;
    private final RechargeProperties properties;
    private final BalanceService balanceService;
    private final PricingService pricingService;
    private final TransactionTemplate transactionTemplate;

    public RechargeService(RechargeOrderRepository orderRepository,
                           RechargeNotifyLogRepository notifyLogRepository,
                           ExternalRechargeClient externalRechargeClient,
                           RechargeProperties properties,
                           BalanceService balanceService,
                           PricingService pricingService,
                           TransactionTemplate transactionTemplate) {
        this.orderRepository = orderRepository;
        this.notifyLogRepository = notifyLogRepository;
        this.externalRechargeClient = externalRechargeClient;
        this.properties = properties;
        this.balanceService = balanceService;
        this.pricingService = pricingService;
        this.transactionTemplate = transactionTemplate;
    }

    /**
     * 发起充值：先落本地 PENDING 订单，再调用外部充值接口获取支付链接/二维码。
     */
    public RechargeOrderView createRecharge(Long userId, BigDecimal amount, String channel) {
        if (amount == null) {
            throw new BusinessException("充值金额不能为空");
        }
        BigDecimal normalized = amount.setScale(2, RoundingMode.HALF_UP);
        if (normalized.compareTo(new BigDecimal("0.01")) < 0) {
            throw new BusinessException("充值金额不能低于 0.01");
        }
        if (amount.stripTrailingZeros().scale() > 2) {
            throw new BusinessException("充值金额最多保留两位小数");
        }
        RechargeOrder order = new RechargeOrder();
        order.setOrderNo(generateOrderNo());
        order.setUserId(userId);
        order.setAmount(normalized);
        order.setChannel(channel == null || channel.isBlank() ? null : channel.trim());
        order.setStatus(RechargeOrder.STATUS_PENDING);
        order.setSyncStatus(RechargeOrder.SYNC_NONE);
        orderRepository.save(order);
        try {
            CreateOrderResponse response = externalRechargeClient.createOrder(new CreateOrderRequest(
                    order.getOrderNo(), userId, normalized, order.getChannel(), properties.getNotifyUrl()));
            order.setExternalOrderNo(response.externalOrderNo());
            order.setPayUrl(response.payUrl());
            orderRepository.save(order);
            return toView(order);
        } catch (RuntimeException ex) {
            log.warn("创建外部充值订单失败 orderNo={}: {}", order.getOrderNo(), ex.getMessage());
            order.setStatus(RechargeOrder.STATUS_FAILED);
            order.setSyncStatus(RechargeOrder.SYNC_ERROR);
            order.setLastSyncAt(LocalDateTime.now());
            orderRepository.save(order);
            throw new BusinessException("发起充值失败：" + ex.getMessage(), ex);
        }
    }

    public PageResponse<RechargeOrderView> listOrders(Long userId, int page, int size) {
        int safePage = Math.max(0, page);
        int safeSize = Math.min(50, Math.max(1, size));
        Page<RechargeOrder> orders = orderRepository.findByUserIdOrderByCreatedAtDesc(
                userId, PageRequest.of(safePage, safeSize));
        return PageResponse.of(orders, this::toView);
    }

    /**
     * 处理外部充值回调：验签 → 记录回调日志 → 事务内幂等入账。
     *
     * @return 外部接口要求的应答内容：SUCCESS / FAIL
     */
    public String handleNotify(Map<String, String> params, String rawBody) {
        String orderNo = params.get("order_no");
        boolean verified;
        try {
            verified = externalRechargeClient.verifyNotify(params);
        } catch (RuntimeException ex) {
            log.warn("充值回调验签异常 orderNo={}: {}", orderNo, ex.getMessage());
            verified = false;
        }
        RechargeNotifyLog notifyLog = new RechargeNotifyLog();
        notifyLog.setOrderNo(orderNo);
        notifyLog.setRawBody(rawBody == null || rawBody.isBlank() ? String.valueOf(params) : rawBody);
        notifyLog.setVerifyResult(verified ? 1 : 0);
        notifyLogRepository.save(notifyLog);

        if (!verified) {
            notifyLog.setProcessResult(ProcessResult.FAIL.name());
            notifyLog.setErrorMessage("回调验签失败");
            notifyLogRepository.save(notifyLog);
            return "FAIL";
        }

        String tradeNo = params.get("trade_no");
        String status = params.get("status");
        BigDecimal amount = parseAmount(params.get("amount"));
        if (orderNo == null || orderNo.isBlank() || amount == null) {
            notifyLog.setProcessResult(ProcessResult.FAIL.name());
            notifyLog.setErrorMessage("回调参数缺失或金额格式错误");
            notifyLogRepository.save(notifyLog);
            return "FAIL";
        }

        ProcessedOutcome outcome;
        try {
            outcome = transactionTemplate.execute(tx -> applyPaidNotify(orderNo, tradeNo, amount, status));
        } catch (RuntimeException ex) {
            log.error("处理充值回调异常 orderNo={}", orderNo, ex);
            notifyLog.setProcessResult(ProcessResult.FAIL.name());
            notifyLog.setErrorMessage(truncate("处理异常：" + ex.getMessage(), 500));
            notifyLogRepository.save(notifyLog);
            return "FAIL";
        }
        if (outcome == null) {
            outcome = new ProcessedOutcome(ProcessResult.FAIL, "处理结果为空");
        }
        notifyLog.setProcessResult(outcome.result().name());
        notifyLog.setErrorMessage(truncate(outcome.error(), 500));
        notifyLogRepository.save(notifyLog);
        return outcome.result() == ProcessResult.SUCCESS || outcome.result() == ProcessResult.DUPLICATE
                ? "SUCCESS" : "FAIL";
    }

    /**
     * 交易核心：必须在事务中执行。
     * 幂等依赖 {@code UPDATE ... WHERE status = PENDING} 条件更新，影响行数为 1 才入账。
     */
    private ProcessedOutcome applyPaidNotify(String orderNo, String tradeNo, BigDecimal paidAmount, String status) {
        RechargeOrder order = orderRepository.findByOrderNo(orderNo).orElse(null);
        if (order == null) {
            return new ProcessedOutcome(ProcessResult.FAIL, "订单不存在");
        }
        if (!"SUCCESS".equalsIgnoreCase(status)) {
            if (Integer.valueOf(RechargeOrder.STATUS_PENDING).equals(order.getStatus())) {
                if ("CLOSED".equalsIgnoreCase(status) || "CANCELED".equalsIgnoreCase(status)
                        || "CANCELLED".equalsIgnoreCase(status)) {
                    orderRepository.updateStatusIfPending(orderNo, RechargeOrder.STATUS_CLOSED, LocalDateTime.now());
                } else if ("FAILED".equalsIgnoreCase(status) || "FAIL".equalsIgnoreCase(status)) {
                    orderRepository.updateStatusIfPending(orderNo, RechargeOrder.STATUS_FAILED, LocalDateTime.now());
                }
            }
            return new ProcessedOutcome(ProcessResult.IGNORED, "外部支付状态非成功：" + status);
        }
        if (order.getAmount().compareTo(paidAmount) != 0) {
            log.error("充值回调金额不一致 orderNo={} 本地金额={} 回调金额={}", orderNo, order.getAmount(), paidAmount);
            return new ProcessedOutcome(ProcessResult.AMOUNT_MISMATCH, "回调金额与订单金额不一致，拒绝入账");
        }
        int rows = orderRepository.markSuccess(orderNo, tradeNo, LocalDateTime.now());
        if (rows == 0) {
            return new ProcessedOutcome(ProcessResult.DUPLICATE, null);
        }
        balanceService.recharge(order.getUserId(), orderNo, order.getAmount(), "充值入账，外部交易号：" + tradeNo);
        return new ProcessedOutcome(ProcessResult.SUCCESS, null);
    }

    /**
     * 定时补偿：扫描超时未支付的 PENDING 订单，调用外部订单查询接口同步状态。
     *
     * @return 本次补偿成功入账的订单数量
     */
    public int compensatePendingOrders() {
        LocalDateTime threshold = LocalDateTime.now().minusSeconds(properties.getPendingTimeoutSeconds());
        List<RechargeOrder> pendingOrders = orderRepository
                .findByStatusAndCreatedAtBeforeOrderByCreatedAtAsc(RechargeOrder.STATUS_PENDING, threshold);
        int synced = 0;
        for (RechargeOrder order : pendingOrders) {
            String orderNo = order.getOrderNo();
            try {
                QueryOrderResponse remote = externalRechargeClient.queryOrder(orderNo);
                if (remote.paid() && remote.amount() != null && remote.amount().compareTo(order.getAmount()) == 0) {
                    ProcessedOutcome outcome = transactionTemplate.execute(tx -> applyPaidNotify(
                            orderNo,
                            remote.externalTradeNo() == null ? "QUERY-" + orderNo : remote.externalTradeNo(),
                            remote.amount(),
                            "SUCCESS"));
                    if (outcome != null && outcome.result() == ProcessResult.SUCCESS) {
                        synced++;
                    }
                } else if (!remote.paid()) {
                    if ("CLOSED".equalsIgnoreCase(remote.status()) || "CANCELED".equalsIgnoreCase(remote.status())) {
                        orderRepository.updateStatusIfPending(orderNo, RechargeOrder.STATUS_CLOSED, LocalDateTime.now());
                    } else if ("FAILED".equalsIgnoreCase(remote.status())) {
                        orderRepository.updateStatusIfPending(orderNo, RechargeOrder.STATUS_FAILED, LocalDateTime.now());
                    }
                    orderRepository.markSyncChecked(orderNo, RechargeOrder.SYNC_NONE, LocalDateTime.now());
                } else {
                    log.error("补偿查询金额不一致 orderNo={} 本地={} 外部={}", orderNo, order.getAmount(), remote.amount());
                    orderRepository.markSyncChecked(orderNo, RechargeOrder.SYNC_ERROR, LocalDateTime.now());
                }
            } catch (RuntimeException ex) {
                log.warn("补偿查询充值订单失败 orderNo={}: {}", orderNo, ex.getMessage());
                orderRepository.markSyncChecked(orderNo, RechargeOrder.SYNC_ERROR, LocalDateTime.now());
            }
        }
        return synced;
    }

    public RechargeOrderView toView(RechargeOrder order) {
        return new RechargeOrderView(
                order.getId(),
                order.getOrderNo(),
                order.getExternalOrderNo(),
                order.getAmount(),
                pricingService.toPoints(order.getAmount()),
                order.getChannel(),
                order.getPayUrl(),
                order.getStatus() == null ? 0 : order.getStatus(),
                statusText(order.getStatus()),
                order.getSyncStatus() == null ? 0 : order.getSyncStatus(),
                order.getPaidAt(),
                order.getCreatedAt());
    }

    private static String statusText(Integer status) {
        if (status == null) {
            return "未知";
        }
        return switch (status) {
            case RechargeOrder.STATUS_PENDING -> "待支付";
            case RechargeOrder.STATUS_SUCCESS -> "已成功";
            case RechargeOrder.STATUS_FAILED -> "失败";
            case RechargeOrder.STATUS_CLOSED -> "已关闭";
            default -> "未知";
        };
    }

    private BigDecimal parseAmount(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        try {
            return new BigDecimal(text.trim());
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    private String generateOrderNo() {
        return "RC" + ORDER_NO_TIME.format(LocalDateTime.now())
                + String.format("%04d", ThreadLocalRandom.current().nextInt(10_000));
    }

    private String truncate(String text, int maxLength) {
        if (text == null || text.length() <= maxLength) {
            return text;
        }
        return text.substring(0, maxLength);
    }
}
