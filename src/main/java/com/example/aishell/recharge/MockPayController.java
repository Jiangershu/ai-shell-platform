package com.example.aishell.recharge;

import com.example.aishell.common.HmacSignUtil;
import com.example.aishell.config.RechargeProperties;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.json.JsonMapper;

/**
 * 仅 mock 充值提供方启用：模拟外部收银台，浏览器打开 payUrl 即触发一次带签名的支付成功回调。
 */
@RestController
@ConditionalOnProperty(prefix = "app.recharge", name = "provider", havingValue = "mock", matchIfMissing = true)
public class MockPayController {

    private static final MediaType TEXT_HTML_UTF8 = MediaType.parseMediaType("text/html;charset=UTF-8");

    private final RechargeOrderRepository orderRepository;
    private final RechargeService rechargeService;
    private final MockExternalRechargeClient mockClient;
    private final RechargeProperties properties;
    private final JsonMapper jsonMapper;

    public MockPayController(RechargeOrderRepository orderRepository,
                             RechargeService rechargeService,
                             MockExternalRechargeClient mockClient,
                             RechargeProperties properties,
                             JsonMapper jsonMapper) {
        this.orderRepository = orderRepository;
        this.rechargeService = rechargeService;
        this.mockClient = mockClient;
        this.properties = properties;
        this.jsonMapper = jsonMapper;
    }

    @GetMapping(value = "/api/mock-pay/confirm", produces = "text/html;charset=UTF-8")
    public ResponseEntity<String> confirm(@RequestParam("orderNo") String orderNo,
                                          @RequestParam(value = "action", defaultValue = "pay") String action) {
        RechargeOrder order = orderRepository.findByOrderNo(orderNo).orElse(null);
        if (order == null) {
            return ResponseEntity.status(404).contentType(TEXT_HTML_UTF8)
                    .body(page("订单不存在", "未找到充值订单：" + escape(orderNo), orderNo, "ERROR"));
        }
        if ("fail".equalsIgnoreCase(action)) {
            mockClient.simulateFailed(orderNo);
            return ResponseEntity.ok().contentType(TEXT_HTML_UTF8)
                    .body(page("支付已取消（模拟）", "订单 " + escape(orderNo) + " 未完成支付，即将返回主页面。", orderNo, "FAIL"));
        }
        String tradeNo = "MOCKTRADE" + orderNo;
        mockClient.simulatePaid(orderNo, order.getAmount(), tradeNo);
        Map<String, String> params = new LinkedHashMap<>();
        params.put("order_no", orderNo);
        params.put("trade_no", tradeNo);
        params.put("amount", order.getAmount().toPlainString());
        params.put("status", "SUCCESS");
        params.put("sign", HmacSignUtil.sign(params, properties.getSecret()));
        String result = rechargeService.handleNotify(params, jsonMapper.writeValueAsString(params));
        if ("SUCCESS".equals(result)) {
            return ResponseEntity.ok().contentType(TEXT_HTML_UTF8)
                    .body(page("模拟支付成功", "订单 " + escape(orderNo) + " 已入账，金额 ¥" + order.getAmount().toPlainString()
                            + "。即将自动返回主页面并刷新余额。", orderNo, "SUCCESS"));
        }
        return ResponseEntity.ok().contentType(TEXT_HTML_UTF8)
                .body(page("支付处理失败", "订单 " + escape(orderNo) + " 回调处理结果：" + escape(result), orderNo, "ERROR"));
    }

    private String page(String title, String message, String orderNo, String status) {
        return """
                <!DOCTYPE html>
                <html lang="zh-CN">
                <head><meta charset="UTF-8"><meta name="viewport" content="width=device-width, initial-scale=1">
                <title>%s</title>
                <style>
                  body{margin:0;min-height:100vh;display:flex;align-items:center;justify-content:center;
                    font-family:"Microsoft YaHei",system-ui,sans-serif;background:#0f172a;color:#e2e8f0}
                  .card{max-width:460px;padding:40px;border-radius:16px;background:#1e293b;
                    box-shadow:0 20px 50px rgba(0,0,0,.35);text-align:center}
                  h1{margin:0 0 16px;font-size:24px;color:#5eead4}
                  p{margin:0 0 24px;line-height:1.7;color:#cbd5e1}
                  a{display:inline-block;padding:10px 22px;border-radius:8px;background:#14b8a6;color:#042f2e;
                    text-decoration:none;font-weight:600}
                </style></head>
                <body><div class="card"><h1>%s</h1><p>%s</p><a id="backBtn" href="/">立即返回工作台</a></div>
                <script>
                  (function () {
                    var finished = false;
                    function notifyParent() {
                      if (finished) { return true; }
                      if (window.parent && window.parent !== window) {
                        finished = true;
                        window.parent.postMessage({type: 'MOCK_PAY_DONE', orderNo: '%s', status: '%s'}, location.origin);
                        return true;
                      }
                      return false;
                    }
                    document.getElementById('backBtn').addEventListener('click', function (e) {
                      if (notifyParent()) { e.preventDefault(); }
                    });
                    setTimeout(notifyParent, 2000);
                  })();
                </script></body>
                </html>
                """.formatted(escape(title), escape(title), message, escape(orderNo), escape(status));
    }

    private String escape(String text) {
        if (text == null) {
            return "";
        }
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                .replace("\"", "&quot;").replace("'", "&#39;");
    }
}
