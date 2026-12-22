package com.example.aishell.recharge;

import com.example.aishell.common.HmacSignUtil;
import com.example.aishell.config.RechargeProperties;
import java.math.BigDecimal;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * 开发/测试用的模拟外部充值接口：创建订单返回本地模拟收银台链接，支付结果通过模拟回调或查询得到。
 */
@Component
@ConditionalOnProperty(prefix = "app.recharge", name = "provider", havingValue = "mock", matchIfMissing = true)
public class MockExternalRechargeClient implements ExternalRechargeClient {

    private final RechargeProperties properties;
    private final Map<String, QueryOrderResponse> paidOrders = new ConcurrentHashMap<>();

    public MockExternalRechargeClient(RechargeProperties properties) {
        this.properties = properties;
    }

    @Override
    public CreateOrderResponse createOrder(CreateOrderRequest request) {
        String base = properties.getMockPayBaseUrl();
        if (base.endsWith("/")) {
            base = base.substring(0, base.length() - 1);
        }
        String payUrl = base + "/api/mock-pay/confirm?orderNo=" + request.orderNo();
        return new CreateOrderResponse("MOCK-" + request.orderNo(), payUrl);
    }

    @Override
    public QueryOrderResponse queryOrder(String orderNo) {
        return paidOrders.getOrDefault(orderNo,
                new QueryOrderResponse(orderNo, null, null, false, "PENDING"));
    }

    @Override
    public boolean verifyNotify(Map<String, String> params) {
        return HmacSignUtil.verify(params, properties.getSecret());
    }

    /** 测试/演示辅助：模拟外部侧已完成支付，供补偿查询使用。 */
    public void simulatePaid(String orderNo, BigDecimal amount, String tradeNo) {
        paidOrders.put(orderNo, new QueryOrderResponse(orderNo, tradeNo, amount, true, "SUCCESS"));
    }

    public void simulateFailed(String orderNo) {
        paidOrders.put(orderNo, new QueryOrderResponse(orderNo, null, null, false, "FAILED"));
    }
}
