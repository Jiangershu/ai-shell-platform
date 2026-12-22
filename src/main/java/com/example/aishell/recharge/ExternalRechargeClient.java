package com.example.aishell.recharge;

import java.math.BigDecimal;
import java.util.Map;

/**
 * 外部可复用充值接口的轻量封装。业务层只依赖本接口，不感知具体支付渠道。
 */
public interface ExternalRechargeClient {

    CreateOrderResponse createOrder(CreateOrderRequest request);

    QueryOrderResponse queryOrder(String orderNo);

    boolean verifyNotify(Map<String, String> params);

    record CreateOrderRequest(String orderNo, Long userId, BigDecimal amount, String channel, String notifyUrl) {
    }

    record CreateOrderResponse(String externalOrderNo, String payUrl) {
    }

    record QueryOrderResponse(String orderNo, String externalTradeNo, BigDecimal amount, boolean paid, String status) {
    }
}
