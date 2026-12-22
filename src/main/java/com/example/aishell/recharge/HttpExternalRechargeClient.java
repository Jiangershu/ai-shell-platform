package com.example.aishell.recharge;

import com.example.aishell.common.BusinessException;
import com.example.aishell.common.HmacSignUtil;
import com.example.aishell.config.RechargeProperties;
import java.math.BigDecimal;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 真实外部可复用充值接口的 HTTP 客户端实现。
 * 约定请求/响应为 JSON（兼容 snake_case 与 camelCase 字段），签名使用 HMAC-SHA256。
 * 若外部接口使用其他协议或签名方式，仅需调整本实现。
 */
@Component
@ConditionalOnProperty(prefix = "app.recharge", name = "provider", havingValue = "http")
public class HttpExternalRechargeClient implements ExternalRechargeClient {

    private final RechargeProperties properties;
    private final JsonMapper jsonMapper;
    private final RestClient restClient;

    public HttpExternalRechargeClient(RechargeProperties properties, JsonMapper jsonMapper) {
        this.properties = properties;
        this.jsonMapper = jsonMapper;
        String baseUrl = properties.getHttp().getBaseUrl();
        if (baseUrl == null || baseUrl.isBlank()) {
            throw new IllegalStateException("已启用 http 充值客户端，但未配置 app.recharge.http.base-url");
        }
        int timeoutSeconds = Math.max(3, properties.getHttp().getTimeoutSeconds());
        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(timeoutSeconds))
                .build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(Duration.ofSeconds(timeoutSeconds));
        this.restClient = RestClient.builder()
                .baseUrl(baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl)
                .requestFactory(requestFactory)
                .build();
    }

    @Override
    public CreateOrderResponse createOrder(CreateOrderRequest request) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("order_no", request.orderNo());
        body.put("user_id", request.userId());
        body.put("amount", request.amount().toPlainString());
        if (request.channel() != null && !request.channel().isBlank()) {
            body.put("channel", request.channel());
        }
        body.put("notify_url", request.notifyUrl());
        Map<String, String> signParams = new LinkedHashMap<>();
        signParams.put("order_no", request.orderNo());
        signParams.put("user_id", String.valueOf(request.userId()));
        signParams.put("amount", request.amount().toPlainString());
        if (request.channel() != null && !request.channel().isBlank()) {
            signParams.put("channel", request.channel());
        }
        signParams.put("notify_url", request.notifyUrl());
        body.put("sign", HmacSignUtil.sign(signParams, properties.getSecret()));
        try {
            String response = restClient.post()
                    .uri(properties.getHttp().getCreatePath())
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(body)
                    .retrieve()
                    .body(String.class);
            JsonNode root = jsonMapper.readTree(response == null ? "{}" : response);
            JsonNode data = root.path("data");
            if (!data.isObject()) {
                data = root;
            }
            String externalOrderNo = text(data, "external_order_no", "externalOrderNo", "order_no", "orderNo");
            String payUrl = text(data, "pay_url", "payUrl", "qr_code", "qrCode", "code_url", "prepay_params");
            if (payUrl.isBlank()) {
                throw new BusinessException("外部充值接口未返回支付链接或二维码参数");
            }
            return new CreateOrderResponse(externalOrderNo.isBlank() ? null : externalOrderNo, payUrl);
        } catch (BusinessException ex) {
            throw ex;
        } catch (RestClientException ex) {
            throw new BusinessException("调用外部充值接口失败：" + ex.getMessage(), ex);
        }
    }

    @Override
    public QueryOrderResponse queryOrder(String orderNo) {
        String path = properties.getHttp().getQueryPath().replace("{orderNo}", orderNo);
        try {
            String response = restClient.get().uri(path).retrieve().body(String.class);
            JsonNode root = jsonMapper.readTree(response == null ? "{}" : response);
            JsonNode data = root.path("data");
            if (!data.isObject()) {
                data = root;
            }
            String status = text(data, "status", "trade_status");
            String paidFlag = text(data, "paid");
            boolean paid = "SUCCESS".equalsIgnoreCase(status)
                    || "PAID".equalsIgnoreCase(status)
                    || "TRADE_SUCCESS".equalsIgnoreCase(status)
                    || "true".equalsIgnoreCase(paidFlag);
            String tradeNo = text(data, "trade_no", "external_trade_no", "tradeNo");
            String amountText = text(data, "amount", "total_amount");
            BigDecimal amount = amountText.isBlank() ? null : new BigDecimal(amountText);
            return new QueryOrderResponse(orderNo, tradeNo.isBlank() ? null : tradeNo, amount, paid, status);
        } catch (RestClientException ex) {
            throw new BusinessException("查询外部充值订单失败：" + ex.getMessage(), ex);
        }
    }

    @Override
    public boolean verifyNotify(Map<String, String> params) {
        return HmacSignUtil.verify(params, properties.getSecret());
    }

    private String text(JsonNode node, String... names) {
        for (String name : names) {
            String value = node.path(name).asText("");
            if (!value.isBlank()) {
                return value;
            }
        }
        return "";
    }
}
