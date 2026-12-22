package com.example.aishell;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.aishell.account.BalanceLedgerRepository;
import com.example.aishell.account.UserAccountRepository;
import com.example.aishell.common.HmacSignUtil;
import com.example.aishell.prompt.PromptDraftRepository;
import com.example.aishell.prompt.DraftStatus;
import com.example.aishell.recharge.MockExternalRechargeClient;
import com.example.aishell.recharge.RechargeNotifyLogRepository;
import com.example.aishell.recharge.RechargeOrderRepository;
import com.example.aishell.recharge.RechargeService;
import com.example.aishell.task.AiTask;
import com.example.aishell.task.AiTaskRepository;
import com.example.aishell.task.TaskExecutionService;
import com.example.aishell.task.TaskStatus;
import java.math.BigDecimal;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.env.Environment;
import org.springframework.test.context.ActiveProfiles;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class AiShellFlowIntegrationTest {

    private static final String RECHARGE_SECRET = "test-recharge-secret";

    @Autowired
    private Environment environment;
    @Autowired
    private JsonMapper jsonMapper;
    @Autowired
    private TaskExecutionService taskExecutionService;
    @Autowired
    private AiTaskRepository aiTaskRepository;
    @Autowired
    private RechargeService rechargeService;
    @Autowired
    private RechargeOrderRepository rechargeOrderRepository;
    @Autowired
    private RechargeNotifyLogRepository rechargeNotifyLogRepository;
    @Autowired
    private BalanceLedgerRepository balanceLedgerRepository;
    @Autowired
    private UserAccountRepository userAccountRepository;
    @Autowired
    private PromptDraftRepository promptDraftRepository;
    @Autowired
    private MockExternalRechargeClient mockExternalRechargeClient;

    private final HttpClient httpClient = HttpClient.newHttpClient();

    @Test
    void fullGenerationFlowWithRechargePromptConfirmAndHistory() throws Exception {
        // 1. 用户名注册 + 登录 + JWT 校验
        ApiResponse register = postJson("/api/auth/register", null,
                mapOf("username", "alice01", "password", "Passw0rd!"));
        assertThat(register.status()).isEqualTo(201);
        assertThat(register.body().path("balance").decimalValue()).isEqualByComparingTo("0");

        ApiResponse login = postJson("/api/auth/login", null,
                mapOf("account", "alice01", "password", "Passw0rd!"));
        assertThat(login.status()).isEqualTo(200);
        String token = login.body().path("token").asText();
        assertThat(token).isNotBlank();

        ApiResponse me = get("/api/auth/me", token);
        assertThat(me.status()).isEqualTo(200);
        assertThat(me.body().path("username").asText()).isEqualTo("alice01");
        assertThat(get("/api/auth/me", null).status()).isEqualTo(401);
        assertThat(get("/api/tasks", "invalid-token").status()).isEqualTo(401);

        // 2. 提示词优化：输出落库为 DRAFT
        ApiResponse optimize = postJson("/api/prompt/optimize", token, mapOf(
                "originText", "夜晚的赛博朋克城市街道，霓虹灯倒映在雨后的路面上",
                "taskType", "IMAGE",
                "modelVersion", "seedream-5.0"));
        assertThat(optimize.status()).isEqualTo(200);
        long draftA = optimize.body().path("draftId").asLong();
        String optimizedTextA = optimize.body().path("optimizedText").asText();
        assertThat(optimizedTextA).contains("赛博朋克城市街道");
        assertThat(optimizedTextA).isNotEqualTo("夜晚的赛博朋克城市街道，霓虹灯倒映在雨后的路面上");
        assertThat(optimize.body().path("status").asText()).isEqualTo("DRAFT");
        assertThat(optimize.body().path("resolvedModelId").asText()).isEqualTo("doubao-seedream-5-0-pro-260628");
        assertThat(optimize.body().path("estimatedCost").decimalValue()).isEqualByComparingTo("2.0000");

        // 3. 余额不足时确认草稿失败，事务回滚后草稿仍可继续使用
        ApiResponse confirmNoBalance = postJson("/api/prompt/confirm", token, mapOf("draftId", draftA));
        assertThat(confirmNoBalance.status()).isEqualTo(400);
        assertThat(confirmNoBalance.body().path("error").asText()).contains("余额不足");
        assertThat(promptDraftRepository.findById(draftA).orElseThrow().getStatus()).isEqualTo(DraftStatus.DRAFT);

        // 4. 发起充值，外部回调入账，重复回调幂等
        ApiResponse recharge = postJson("/api/recharge/create", token, mapOf("amount", 20));
        assertThat(recharge.status()).isEqualTo(200);
        String orderNo = recharge.body().path("orderNo").asText();
        assertThat(recharge.body().path("status").asInt()).isZero();
        assertThat(recharge.body().path("payUrl").asText()).contains("/api/mock-pay/confirm?orderNo=" + orderNo);

        ApiResponse notifyFirst = postForm("/api/pay/notify/external", null,
                signedNotify(orderNo, "TRADE-ALICE-1", "20.00", "SUCCESS"));
        assertThat(notifyFirst.status()).isEqualTo(200);
        assertThat(notifyFirst.raw()).isEqualTo("SUCCESS");

        ApiResponse notifyDuplicate = postForm("/api/pay/notify/external", null,
                signedNotify(orderNo, "TRADE-ALICE-1", "20.00", "SUCCESS"));
        assertThat(notifyDuplicate.raw()).isEqualTo("SUCCESS");
        assertThat(currentBalance("alice01")).isEqualByComparingTo("20.0000");
        assertThat(rechargeOrderRepository.findByOrderNo(orderNo).orElseThrow().getStatus())
                .isEqualTo(1);
        assertThat(rechargeNotifyLogRepository.findByOrderNoOrderByCreatedAtDesc(orderNo))
                .hasSize(2)
                .anyMatch(log -> "SUCCESS".equals(log.getProcessResult()))
                .anyMatch(log -> "DUPLICATE".equals(log.getProcessResult()));

        // 5. 金额不一致拒绝入账；模拟回调丢失后由补偿任务查询外部订单入账
        ApiResponse recharge2 = postJson("/api/recharge/create", token, mapOf("amount", 10));
        String orderNo2 = recharge2.body().path("orderNo").asText();
        ApiResponse mismatch = postForm("/api/pay/notify/external", null,
                signedNotify(orderNo2, "TRADE-ALICE-2", "9.99", "SUCCESS"));
        assertThat(mismatch.raw()).isEqualTo("FAIL");
        assertThat(currentBalance("alice01")).isEqualByComparingTo("20.0000");
        assertThat(rechargeNotifyLogRepository.findByOrderNoOrderByCreatedAtDesc(orderNo2))
                .anyMatch(log -> "AMOUNT_MISMATCH".equals(log.getProcessResult()));

        mockExternalRechargeClient.simulatePaid(orderNo2, new BigDecimal("10.00"), "TRADE-ALICE-COMP");
        assertThat(rechargeService.compensatePendingOrders()).isEqualTo(1);
        assertThat(currentBalance("alice01")).isEqualByComparingTo("30.0000");
        assertThat(rechargeOrderRepository.findByOrderNo(orderNo2).orElseThrow().getStatus()).isEqualTo(1);
        assertThat(rechargeOrderRepository.findByOrderNo(orderNo2).orElseThrow().getSyncStatus()).isEqualTo(1);
        assertThat(balanceLedgerRepository.findByUserIdAndOrderNoOrderByCreatedAtDesc(
                login.body().path("user").path("id").asLong(), orderNo2))
                .isNotEmpty()
                .allMatch(ledger -> "RECHARGE".equals(ledger.getBizType()));

        ApiResponse orders = get("/api/recharge/orders?page=0&size=10", token);
        assertThat(orders.status()).isEqualTo(200);
        assertThat(orders.body().path("total").asLong()).isEqualTo(2);

        // 6. 继续修改提示词：旧草稿 SUPERSEDED，确认新草稿创建 QUEUED 任务并预扣费用
        ApiResponse optimizeAgain = postJson("/api/prompt/optimize", token, mapOf(
                "originText", "一只戴着宇航头盔的橘猫漂浮在星空中",
                "taskType", "IMAGE",
                "modelVersion", "seedream-5.5"));
        assertThat(optimizeAgain.status()).isEqualTo(200);
        long draftB = optimizeAgain.body().path("draftId").asLong();
        assertThat(promptDraftRepository.findById(draftA).orElseThrow().getStatus()).isEqualTo(DraftStatus.SUPERSEDED);
        assertThat(postJson("/api/prompt/confirm", token, mapOf("draftId", draftA)).status()).isEqualTo(400);

        ApiResponse confirm = postJson("/api/prompt/confirm", token, mapOf("draftId", draftB));
        assertThat(confirm.status()).isEqualTo(200);
        long taskId = confirm.body().path("taskId").asLong();
        assertThat(confirm.body().path("status").asText()).isEqualTo("QUEUED");
        assertThat(confirm.body().path("costAmount").decimalValue()).isEqualByComparingTo("2.0000");
        assertThat(confirm.body().path("balance").decimalValue()).isEqualByComparingTo("28.0000");
        assertThat(promptDraftRepository.findById(draftB).orElseThrow().getStatus()).isEqualTo(DraftStatus.CONFIRMED);
        // 重复确认被拒绝
        assertThat(postJson("/api/prompt/confirm", token, mapOf("draftId", draftB)).status()).isEqualTo(400);

        AiTask queuedTask = aiTaskRepository.findById(taskId).orElseThrow();
        assertThat(queuedTask.getStatus()).isEqualTo(TaskStatus.QUEUED);
        assertThat(queuedTask.getModelVersion()).isEqualTo("seedream-5.5");
        assertThat(queuedTask.getModelId()).isEqualTo("doubao-seedream-5-5-pro-260628");
        assertThat(queuedTask.getCostAmount()).isEqualByComparingTo("2.0000");

        // 7. 异步执行器：提交 → 轮询 → 产物转存对象存储 → 写 generation_record
        taskExecutionService.dispatchQueued();
        AiTask runningTask = aiTaskRepository.findById(taskId).orElseThrow();
        assertThat(runningTask.getStatus()).isEqualTo(TaskStatus.RUNNING);
        assertThat(runningTask.getProviderTaskId()).startsWith("mock-image-");

        taskExecutionService.pollRunning();
        AiTask doneTask = aiTaskRepository.findById(taskId).orElseThrow();
        assertThat(doneTask.getStatus()).isEqualTo(TaskStatus.SUCCEEDED);
        assertThat(doneTask.getFinishedAt()).isNotNull();
        assertThat(currentBalance("alice01")).isEqualByComparingTo("28.0000");

        ApiResponse taskDetail = get("/api/tasks/" + taskId, token);
        assertThat(taskDetail.status()).isEqualTo(200);
        assertThat(taskDetail.body().path("status").asText()).isEqualTo("SUCCEEDED");
        JsonNode records = taskDetail.body().path("records");
        assertThat(records.size()).isEqualTo(1);
        JsonNode record = records.get(0);
        assertThat(record.path("segmentNo").asInt()).isEqualTo(1);
        assertThat(record.path("mediaType").asText()).isEqualTo("IMAGE");
        assertThat(record.path("url").asText()).startsWith("http://localhost:8080/api/files/tasks/" + taskId + "/");
        String objectKey = record.path("objectKey").asText();
        assertThat(Files.isRegularFile(Path.of("target/test-data/storage").resolve(objectKey))).isTrue();

        // 产物永久 URL 可访问（转存后的本地文件）
        ApiResponse file = get("/api/files/" + objectKey, null);
        assertThat(file.status()).isEqualTo(200);
        assertThat(file.raw()).contains("<svg");

        // 8. 历史记录查询
        ApiResponse tasks = get("/api/tasks?page=0&size=10", token);
        assertThat(tasks.status()).isEqualTo(200);
        assertThat(tasks.body().path("total").asLong()).isEqualTo(1);
        assertThat(tasks.body().path("items").get(0).path("records").size()).isEqualTo(1);

        ApiResponse recordsByTask = get("/api/records?page=0&size=10&taskId=" + taskId, token);
        assertThat(recordsByTask.status()).isEqualTo(200);
        assertThat(recordsByTask.body().path("total").asLong()).isEqualTo(1);
        assertThat(get("/api/records?page=0&size=10&mediaType=IMAGE", token).body().path("total").asLong()).isEqualTo(1);
        assertThat(get("/api/records?page=0&size=10&mediaType=VIDEO", token).body().path("total").asLong()).isZero();

        // 9. 越权访问隔离：其他用户看不到 alice 的任务与产物
        assertThat(postJson("/api/auth/register", null,
                mapOf("username", "bob02", "password", "Passw0rd!")).status()).isEqualTo(201);
        String bobToken = postJson("/api/auth/login", null,
                mapOf("account", "bob02", "password", "Passw0rd!")).body().path("token").asText();
        assertThat(get("/api/tasks", bobToken).body().path("total").asLong()).isZero();
        assertThat(get("/api/tasks/" + taskId, bobToken).status()).isEqualTo(404);
        assertThat(get("/api/records?page=0&size=10&taskId=" + taskId, bobToken).body().path("total").asLong()).isZero();
        assertThat(get("/api/records?page=0&size=10", bobToken).body().path("total").asLong()).isZero();
        // bob 不能确认 alice 的草稿（已确认的草稿对 bob 而言不存在）
        assertThat(postJson("/api/prompt/confirm", bobToken, mapOf("draftId", draftB)).status()).isEqualTo(404);
    }

    @Test
    void comicTaskProducesMultipleSegmentsOrderedBySegmentNo() throws Exception {
        String token = registerAndLogin("comicuser", "Passw0rd!");
        long userId = get("/api/auth/me", token).body().path("id").asLong();
        rechargeViaNotify(userId, token, "50.00", "TRADE-COMIC-1");

        ApiResponse optimize = postJson("/api/prompt/optimize", token, mapOf(
                "originText", "小女孩在森林里遇见会发光的鹿",
                "taskType", "COMIC",
                "modelVersion", "seedance-2.5",
                "duration", 15,
                "segmentDuration", 5));
        assertThat(optimize.status()).isEqualTo(200);
        assertThat(optimize.body().path("resolvedModelId").asText()).isEqualTo("ultra_vision_agent_preview");
        assertThat(optimize.body().path("segmentCount").asInt()).isEqualTo(3);
        assertThat(optimize.body().path("estimatedCost").decimalValue()).isEqualByComparingTo("22.5000");

        long draftId = optimize.body().path("draftId").asLong();
        ApiResponse confirm = postJson("/api/prompt/confirm", token, mapOf("draftId", draftId, "segmentDuration", 5));
        assertThat(confirm.status()).isEqualTo(200);
        long taskId = confirm.body().path("taskId").asLong();
        assertThat(confirm.body().path("modelId").asText()).isEqualTo("ultra_vision_agent_preview");
        assertThat(confirm.body().path("balance").decimalValue()).isEqualByComparingTo("27.5000");

        taskExecutionService.dispatchQueued();
        taskExecutionService.pollRunning();

        ApiResponse detail = get("/api/tasks/" + taskId, token);
        assertThat(detail.body().path("status").asText()).isEqualTo("SUCCEEDED");
        JsonNode records = detail.body().path("records");
        assertThat(records.size()).isEqualTo(3);
        for (int i = 0; i < 3; i++) {
            assertThat(records.get(i).path("segmentNo").asInt()).isEqualTo(i + 1);
            assertThat(records.get(i).path("mediaType").asText()).isEqualTo("VIDEO");
            assertThat(records.get(i).path("duration").asInt()).isEqualTo(5);
            assertThat(records.get(i).path("url").asText()).contains("/seg-" + (i + 1) + ".svg");
        }
        assertThat(aiTaskRepository.findById(taskId).orElseThrow().getExtraJson())
                .contains("\"segments\":3").contains("\"segmentDuration\":5");
    }

    @Test
    void failedOrTimedOutTaskRefundsDeductedCost() throws Exception {
        String token = registerAndLogin("refunduser", "Passw0rd!");
        long userId = get("/api/auth/me", token).body().path("id").asLong();
        rechargeViaNotify(userId, token, "10.00", "TRADE-REFUND-1");

        ApiResponse optimize = postJson("/api/prompt/optimize", token, mapOf(
                "originText", "雪山日出延时摄影",
                "taskType", "VIDEO",
                "modelVersion", "seedance-2.6",
                "duration", 6));
        long draftId = optimize.body().path("draftId").asLong();
        ApiResponse confirm = postJson("/api/prompt/confirm", token, mapOf("draftId", draftId));
        assertThat(confirm.status()).isEqualTo(200);
        long taskId = confirm.body().path("taskId").asLong();
        assertThat(confirm.body().path("costAmount").decimalValue()).isEqualByComparingTo("6.0000");
        assertThat(confirm.body().path("balance").decimalValue()).isEqualByComparingTo("4.0000");

        taskExecutionService.dispatchQueued();
        AiTask running = aiTaskRepository.findById(taskId).orElseThrow();
        assertThat(running.getStatus()).isEqualTo(TaskStatus.RUNNING);
        // 模拟任务运行超过 30 分钟仍未完成
        running.setStartedAt(LocalDateTime.now().minusSeconds(3600));
        aiTaskRepository.save(running);

        taskExecutionService.pollRunning();
        AiTask failed = aiTaskRepository.findById(taskId).orElseThrow();
        assertThat(failed.getStatus()).isEqualTo(TaskStatus.FAILED);
        assertThat(failed.getErrorMessage()).contains("超时");
        assertThat(userAccountRepository.findById(userId).orElseThrow().getBalance())
                .isEqualByComparingTo("10.0000");
        assertThat(balanceLedgerRepository.findByUserIdAndOrderNoOrderByCreatedAtDesc(userId, "TASK-" + taskId))
                .extracting(ledger -> ledger.getBizType())
                .containsExactly("REFUND", "CONSUME");
    }

    @Test
    void phoneRegistrationRequiresValidVerificationCode() throws Exception {
        ApiResponse sendCode = postJson("/api/auth/send-code", null, mapOf(
                "target", "13800138000", "targetType", "PHONE", "scene", "REGISTER"));
        assertThat(sendCode.status()).isEqualTo(200);
        String devCode = sendCode.body().path("devCode").asText();
        assertThat(devCode).hasSize(6);

        ApiResponse wrongCode = postJson("/api/auth/register", null, mapOf(
                "phone", "13800138000", "code", "000000".equals(devCode) ? "111111" : "000000",
                "password", "Passw0rd!"));
        assertThat(wrongCode.status()).isEqualTo(400);

        ApiResponse register = postJson("/api/auth/register", null, mapOf(
                "phone", "13800138000", "code", devCode, "password", "Passw0rd!"));
        assertThat(register.status()).isEqualTo(201);
        assertThat(register.body().path("username").asText()).startsWith("u_");

        // 验证码一次性使用
        assertThat(postJson("/api/auth/register", null, mapOf(
                "phone", "13800138000", "code", devCode, "password", "Passw0rd!")).status()).isEqualTo(400);

        // 手机号 + 密码登录
        ApiResponse login = postJson("/api/auth/login", null, mapOf("account", "13800138000", "password", "Passw0rd!"));
        assertThat(login.status()).isEqualTo(200);
        assertThat(login.body().path("token").asText()).isNotBlank();

        // 弱密码注册被拒绝
        ApiResponse weak = postJson("/api/auth/register", null, mapOf("username", "weakuser", "password", "12345678"));
        assertThat(weak.status()).isEqualTo(400);
    }

    /* ---------------- 测试辅助 ---------------- */

    private String registerAndLogin(String username, String password) throws Exception {
        assertThat(postJson("/api/auth/register", null, mapOf("username", username, "password", password)).status())
                .isEqualTo(201);
        ApiResponse login = postJson("/api/auth/login", null, mapOf("account", username, "password", password));
        assertThat(login.status()).isEqualTo(200);
        return login.body().path("token").asText();
    }

    private BigDecimal currentBalance(String username) throws Exception {
        ApiResponse login = postJson("/api/auth/login", null, mapOf("account", username, "password", "Passw0rd!"));
        return login.body().path("user").path("balance").decimalValue();
    }

    private void rechargeViaNotify(long userId, String token, String amount, String tradeNo) throws Exception {
        ApiResponse recharge = postJson("/api/recharge/create", token, mapOf("amount", new BigDecimal(amount)));
        assertThat(recharge.status()).isEqualTo(200);
        String orderNo = recharge.body().path("orderNo").asText();
        assertThat(rechargeOrderRepository.findByOrderNo(orderNo).orElseThrow().getUserId()).isEqualTo(userId);
        ApiResponse notify = postForm("/api/pay/notify/external", null,
                signedNotify(orderNo, tradeNo, amount, "SUCCESS"));
        assertThat(notify.raw()).isEqualTo("SUCCESS");
    }

    private Map<String, String> signedNotify(String orderNo, String tradeNo, String amount, String status) {
        Map<String, String> params = new LinkedHashMap<>();
        params.put("order_no", orderNo);
        params.put("trade_no", tradeNo);
        params.put("amount", amount);
        params.put("status", status);
        params.put("sign", HmacSignUtil.sign(params, RECHARGE_SECRET));
        return params;
    }

    private Map<String, Object> mapOf(Object... keyValues) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (int i = 0; i < keyValues.length; i += 2) {
            map.put(String.valueOf(keyValues[i]), keyValues[i + 1]);
        }
        return map;
    }

    private ApiResponse postJson(String path, String token, Map<String, Object> body) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(uri(path))
                .header("Content-Type", "application/json")
                .header("Accept", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(jsonMapper.writeValueAsString(body), StandardCharsets.UTF_8));
        if (token != null) {
            builder.header("Authorization", "Bearer " + token);
        }
        return send(builder.build());
    }

    private ApiResponse postForm(String path, String token, Map<String, String> params) throws Exception {
        String form = params.entrySet().stream()
                .map(entry -> URLEncoder.encode(entry.getKey(), StandardCharsets.UTF_8) + "="
                        + URLEncoder.encode(entry.getValue(), StandardCharsets.UTF_8))
                .collect(Collectors.joining("&"));
        HttpRequest.Builder builder = HttpRequest.newBuilder(uri(path))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(form, StandardCharsets.UTF_8));
        if (token != null) {
            builder.header("Authorization", "Bearer " + token);
        }
        return send(builder.build());
    }

    private ApiResponse get(String path, String token) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(uri(path)).GET();
        if (token != null) {
            builder.header("Authorization", "Bearer " + token);
        }
        return send(builder.build());
    }

    private ApiResponse send(HttpRequest request) throws Exception {
        HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        JsonNode node = null;
        String body = response.body();
        if (body != null && !body.isBlank() && (body.startsWith("{") || body.startsWith("["))) {
            try {
                node = jsonMapper.readTree(body);
            } catch (RuntimeException ignored) {
                // 非 JSON 响应（如纯文本回调应答）
            }
        }
        return new ApiResponse(response.statusCode(), body, node == null ? jsonMapper.createObjectNode() : node);
    }

    private URI uri(String path) {
        String port = environment.getProperty("local.server.port");
        return URI.create("http://localhost:" + port + path);
    }

    private record ApiResponse(int status, String raw, JsonNode body) {
    }
}
