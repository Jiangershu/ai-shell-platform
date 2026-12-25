package com.example.aishell;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.aishell.account.BalanceLedgerRepository;
import com.example.aishell.account.UserAccountRepository;
import com.example.aishell.common.HmacSignUtil;
import com.example.aishell.model.PricingService;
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
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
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
    @Autowired
    private PricingService pricingService;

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

        // 2. 未充值时 AI 优化提示词因积分不足失败，不产生草稿与扣费
        ApiResponse optimizeNoPoints = postJson("/api/prompt/optimize", token, mapOf(
                "originText", "夜晚的赛博朋克城市街道，霓虹灯倒映在雨后的路面上",
                "taskType", "IMAGE",
                "modelVersion", "seedream-5.0"));
        assertThat(optimizeNoPoints.status()).isEqualTo(400);
        assertThat(optimizeNoPoints.body().path("error").asText()).contains("积分不足");

        // 3. 发起充值，外部回调入账，重复回调幂等（1 元 = 100 积分）
        ApiResponse recharge = postJson("/api/recharge/create", token, mapOf("amount", 20));
        assertThat(recharge.status()).isEqualTo(200);
        String orderNo = recharge.body().path("orderNo").asText();
        assertThat(recharge.body().path("status").asInt()).isZero();
        assertThat(recharge.body().path("payUrl").asText()).contains("/api/mock-pay/confirm?orderNo=" + orderNo);
        assertThat(recharge.body().path("points").decimalValue()).isEqualByComparingTo("2000.00");

        ApiResponse notifyFirst = postForm("/api/pay/notify/external", null,
                signedNotify(orderNo, "TRADE-ALICE-1", "20.00", "SUCCESS"));
        assertThat(notifyFirst.status()).isEqualTo(200);
        assertThat(notifyFirst.raw()).isEqualTo("SUCCESS");

        ApiResponse notifyDuplicate = postForm("/api/pay/notify/external", null,
                signedNotify(orderNo, "TRADE-ALICE-1", "20.00", "SUCCESS"));
        assertThat(notifyDuplicate.raw()).isEqualTo("SUCCESS");
        assertThat(currentBalance("alice01")).isEqualByComparingTo("2000.0000");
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
        assertThat(currentBalance("alice01")).isEqualByComparingTo("2000.0000");
        assertThat(rechargeNotifyLogRepository.findByOrderNoOrderByCreatedAtDesc(orderNo2))
                .anyMatch(log -> "AMOUNT_MISMATCH".equals(log.getProcessResult()));

        mockExternalRechargeClient.simulatePaid(orderNo2, new BigDecimal("10.00"), "TRADE-ALICE-COMP");
        assertThat(rechargeService.compensatePendingOrders()).isEqualTo(1);
        assertThat(currentBalance("alice01")).isEqualByComparingTo("3000.0000");
        assertThat(rechargeOrderRepository.findByOrderNo(orderNo2).orElseThrow().getStatus()).isEqualTo(1);
        assertThat(rechargeOrderRepository.findByOrderNo(orderNo2).orElseThrow().getSyncStatus()).isEqualTo(1);
        assertThat(balanceLedgerRepository.findByUserIdAndOrderNoOrderByCreatedAtDesc(
                login.body().path("user").path("id").asLong(), orderNo2))
                .isNotEmpty()
                .allMatch(ledger -> "RECHARGE".equals(ledger.getBizType()));

        ApiResponse orders = get("/api/recharge/orders?page=0&size=10", token);
        assertThat(orders.status()).isEqualTo(200);
        assertThat(orders.body().path("total").asLong()).isEqualTo(2);

        // 4. AI 优化提示词：按 kimi-k3.1-pro 实际 token 用量扣积分，输出落库为 DRAFT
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
        assertThat(optimize.body().path("aspectRatio").asText()).isEqualTo("16:9");
        assertThat(optimize.body().path("resolvedModelId").asText()).isEqualTo("dola-seedream-5-0-pro-260628");
        BigDecimal optimizeCostA = optimizeCostOf(optimize.body());
        assertThat(optimize.body().path("balanceAfter").decimalValue())
                .isEqualByComparingTo(new BigDecimal("3000.00").subtract(optimizeCostA));
        assertThat(optimize.body().path("estimatedCost").decimalValue()).isEqualByComparingTo("30.00");

        // 6. 继续修改提示词：旧草稿 SUPERSEDED，确认新草稿创建 QUEUED 任务并预扣积分
        ApiResponse optimizeAgain = postJson("/api/prompt/optimize", token, mapOf(
                "originText", "一只戴着宇航头盔的橘猫漂浮在星空中",
                "taskType", "IMAGE",
                "modelVersion", "seedream-5.5"));
        assertThat(optimizeAgain.status()).isEqualTo(200);
        assertThat(optimizeAgain.body().path("estimatedCost").decimalValue()).isEqualByComparingTo("13.00");
        BigDecimal optimizeCostB = optimizeCostOf(optimizeAgain.body());
        BigDecimal balanceAfterTwoOptimizes = new BigDecimal("3000.00").subtract(optimizeCostA).subtract(optimizeCostB);
        assertThat(optimizeAgain.body().path("balanceAfter").decimalValue()).isEqualByComparingTo(balanceAfterTwoOptimizes);
        long draftB = optimizeAgain.body().path("draftId").asLong();
        assertThat(promptDraftRepository.findById(draftA).orElseThrow().getStatus()).isEqualTo(DraftStatus.SUPERSEDED);
        assertThat(postJson("/api/prompt/confirm", token, mapOf("draftId", draftA)).status()).isEqualTo(400);

        ApiResponse confirm = postJson("/api/prompt/confirm", token, mapOf("draftId", draftB));
        assertThat(confirm.status()).isEqualTo(200);
        long taskId = confirm.body().path("taskId").asLong();
        assertThat(confirm.body().path("status").asText()).isEqualTo("QUEUED");
        assertThat(confirm.body().path("costAmount").decimalValue()).isEqualByComparingTo("13.0000");
        assertThat(confirm.body().path("balance").decimalValue())
                .isEqualByComparingTo(balanceAfterTwoOptimizes.subtract(new BigDecimal("13.00")));
        assertThat(promptDraftRepository.findById(draftB).orElseThrow().getStatus()).isEqualTo(DraftStatus.CONFIRMED);
        // 重复确认被拒绝
        assertThat(postJson("/api/prompt/confirm", token, mapOf("draftId", draftB)).status()).isEqualTo(400);

        AiTask queuedTask = aiTaskRepository.findById(taskId).orElseThrow();
        assertThat(queuedTask.getStatus()).isEqualTo(TaskStatus.QUEUED);
        assertThat(queuedTask.getModelVersion()).isEqualTo("seedream-5.5");
        assertThat(queuedTask.getModelId()).isEqualTo("dola-seedream-5-0-pro-260628");
        assertThat(queuedTask.getCostAmount()).isEqualByComparingTo("13.0000");

        // 7. 异步执行器：提交 → 轮询 → 产物转存对象存储 → 写 generation_record
        taskExecutionService.dispatchQueued();
        AiTask runningTask = aiTaskRepository.findById(taskId).orElseThrow();
        assertThat(runningTask.getStatus()).isEqualTo(TaskStatus.RUNNING);
        assertThat(runningTask.getProviderTaskId()).startsWith("mock-image-");

        taskExecutionService.pollRunning();
        AiTask doneTask = aiTaskRepository.findById(taskId).orElseThrow();
        assertThat(doneTask.getStatus()).isEqualTo(TaskStatus.SUCCEEDED);
        assertThat(doneTask.getFinishedAt()).isNotNull();
        assertThat(currentBalance("alice01"))
                .isEqualByComparingTo(balanceAfterTwoOptimizes.subtract(new BigDecimal("13.00")));

        ApiResponse taskDetail = get("/api/tasks/" + taskId, token);
        assertThat(taskDetail.status()).isEqualTo(200);
        assertThat(taskDetail.body().path("status").asText()).isEqualTo("SUCCEEDED");
        JsonNode records = taskDetail.body().path("records");
        assertThat(records.size()).isEqualTo(1);
        JsonNode record = records.get(0);
        assertThat(record.path("segmentNo").asInt()).isEqualTo(1);
        assertThat(record.path("mediaType").asText()).isEqualTo("IMAGE");
        assertThat(record.path("url").asText()).startsWith("http://localhost:8080/api/files/tasks/" + taskId + "/");
        assertThat(record.path("url").asText()).contains("exp=").contains("sig=");
        String objectKey = record.path("objectKey").asText();
        assertThat(Files.isRegularFile(Path.of("target/test-data/storage").resolve(objectKey))).isTrue();

        // 未签名直链不可访问，签名链接可下载（转存后的本地文件）
        assertThat(get("/api/files/" + objectKey, null).status()).isEqualTo(401);
        ApiResponse file = getSigned(record.path("url").asText());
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
    void deletionMovesRecordToTrashThenPurgesObject() throws Exception {
        String token = registerAndLogin("deleteuser", "Passw0rd!");
        long userId = get("/api/auth/me", token).body().path("id").asLong();
        rechargeViaNotify(userId, token, "10.00", "TRADE-DELETE-1");

        ApiResponse optimize = postJson("/api/prompt/optimize", token, mapOf(
                "originText", "海边灯塔的黄昏剪影",
                "taskType", "IMAGE",
                "modelVersion", "seedream-5.0"));
        long draftId = optimize.body().path("draftId").asLong();
        long taskId = postJson("/api/prompt/confirm", token, mapOf("draftId", draftId))
                .body().path("taskId").asLong();
        taskExecutionService.dispatchQueued();
        taskExecutionService.pollRunning();

        JsonNode record = get("/api/tasks/" + taskId, token).body().path("records").get(0);
        long recordId = record.path("id").asLong();
        String objectKey = record.path("objectKey").asText();
        String signedUrl = record.path("url").asText();
        Path stored = Path.of("target/test-data/storage").resolve(objectKey);
        assertThat(Files.isRegularFile(stored)).isTrue();
        assertThat(get("/api/files/" + objectKey, null).status()).isEqualTo(401);
        assertThat(getSigned(signedUrl).status()).isEqualTo(200);

        // 未入回收站不允许彻底删除
        assertThat(delete("/api/records/" + recordId, token).status()).isEqualTo(400);

        // 移入回收站：产物与任务描述一起从历史列表消失，回收站可见且带描述，文件仍保留
        assertThat(postJson("/api/records/" + recordId + "/trash", token, mapOf()).status()).isEqualTo(200);
        assertThat(get("/api/records?page=0&size=10", token).body().path("total").asLong()).isZero();
        assertThat(get("/api/tasks", token).body().path("total").asLong()).isZero();
        assertThat(get("/api/tasks/" + taskId, token).status()).isEqualTo(404);
        JsonNode trashed = get("/api/records/trash?page=0&size=10", token).body().path("items").get(0);
        assertThat(trashed.path("prompt").asText()).contains("海边灯塔的黄昏剪影");
        assertThat(Files.isRegularFile(stored)).isTrue();

        // 其他用户不能查看或操作该记录
        assertThat(postJson("/api/auth/register", null,
                mapOf("username", "deleteeve", "password", "Passw0rd!")).status()).isEqualTo(201);
        String eveToken = postJson("/api/auth/login", null,
                mapOf("account", "deleteeve", "password", "Passw0rd!")).body().path("token").asText();
        assertThat(postJson("/api/records/" + recordId + "/trash", eveToken, mapOf()).status()).isEqualTo(404);
        assertThat(delete("/api/records/" + recordId, eveToken).status()).isEqualTo(404);
        assertThat(get("/api/records/trash?page=0&size=10", eveToken).body().path("total").asLong()).isZero();

        // 回收站中再次确认删除：清理对象存储文件并删除记录与任务描述
        assertThat(delete("/api/records/" + recordId, token).status()).isEqualTo(200);
        assertThat(Files.exists(stored)).isFalse();
        assertThat(get("/api/records/trash?page=0&size=10", token).body().path("total").asLong()).isZero();
        assertThat(get("/api/tasks/" + taskId, token).status()).isEqualTo(404);
        assertThat(aiTaskRepository.findById(taskId)).isEmpty();
        assertThat(getSigned(signedUrl).status()).isEqualTo(404);
    }

    @Test
    void restoreRecordFromTrashBringsBackDescriptionAndHistory() throws Exception {
        String token = registerAndLogin("restoreuser", "Passw0rd!");
        long userId = get("/api/auth/me", token).body().path("id").asLong();
        rechargeViaNotify(userId, token, "10.00", "TRADE-RESTORE-1");

        ApiResponse optimize = postJson("/api/prompt/optimize", token, mapOf(
                "originText", "清晨薄雾中的白鹤",
                "taskType", "IMAGE",
                "modelVersion", "seedream-5.0"));
        long draftId = optimize.body().path("draftId").asLong();
        long taskId = postJson("/api/prompt/confirm", token, mapOf("draftId", draftId))
                .body().path("taskId").asLong();
        taskExecutionService.dispatchQueued();
        taskExecutionService.pollRunning();

        JsonNode record = get("/api/tasks/" + taskId, token).body().path("records").get(0);
        long recordId = record.path("id").asLong();
        String signedUrl = record.path("url").asText();
        Path stored = Path.of("target/test-data/storage").resolve(record.path("objectKey").asText());

        assertThat(postJson("/api/records/" + recordId + "/trash", token, mapOf()).status()).isEqualTo(200);
        assertThat(get("/api/tasks", token).body().path("total").asLong()).isZero();
        assertThat(get("/api/records/trash?page=0&size=10", token).body().path("total").asLong()).isEqualTo(1);

        // 其他用户不能还原
        assertThat(postJson("/api/auth/register", null,
                mapOf("username", "restoreeve", "password", "Passw0rd!")).status()).isEqualTo(201);
        String eveToken = postJson("/api/auth/login", null,
                mapOf("account", "restoreeve", "password", "Passw0rd!")).body().path("token").asText();
        assertThat(postJson("/api/records/" + recordId + "/restore", eveToken, mapOf()).status()).isEqualTo(404);

        // 还原：产物与任务描述一起回到历史列表，文件与签名链接仍有效
        ApiResponse restored = postJson("/api/records/" + recordId + "/restore", token, mapOf());
        assertThat(restored.status()).isEqualTo(200);
        assertThat(restored.body().path("prompt").asText()).contains("清晨薄雾中的白鹤");
        assertThat(get("/api/tasks", token).body().path("total").asLong()).isEqualTo(1);
        JsonNode detail = get("/api/tasks/" + taskId, token).body();
        assertThat(detail.path("status").asText()).isEqualTo("SUCCEEDED");
        assertThat(detail.path("prompt").asText()).contains("清晨薄雾中的白鹤");
        assertThat(detail.path("records").size()).isEqualTo(1);
        assertThat(get("/api/records?page=0&size=10", token).body().path("total").asLong()).isEqualTo(1);
        assertThat(get("/api/records/trash?page=0&size=10", token).body().path("total").asLong()).isZero();
        assertThat(Files.isRegularFile(stored)).isTrue();
        assertThat(getSigned(signedUrl).status()).isEqualTo(200);

        // 非回收站记录不可重复还原
        assertThat(postJson("/api/records/" + recordId + "/restore", token, mapOf()).status()).isEqualTo(400);

        // 还原后再删除并彻底删除，仍可正常清理
        assertThat(postJson("/api/records/" + recordId + "/trash", token, mapOf()).status()).isEqualTo(200);
        assertThat(delete("/api/records/" + recordId, token).status()).isEqualTo(200);
        assertThat(Files.exists(stored)).isFalse();
        assertThat(aiTaskRepository.findById(taskId)).isEmpty();
    }

    @Test
    void deletingTaskMovesDescriptionAndAllRecordsToTrashThenPurges() throws Exception {
        String token = registerAndLogin("tasktrashuser", "Passw0rd!");
        long userId = get("/api/auth/me", token).body().path("id").asLong();
        rechargeViaNotify(userId, token, "50.00", "TRADE-TASK-TRASH-1");

        ApiResponse optimize = postJson("/api/prompt/optimize", token, mapOf(
                "originText", "雨夜霓虹街道的赛博漫剧",
                "taskType", "COMIC",
                "modelVersion", "seedance-2.5",
                "duration", 15,
                "segmentDuration", 5));
        long draftId = optimize.body().path("draftId").asLong();
        long taskId = postJson("/api/prompt/confirm", token, mapOf("draftId", draftId, "segmentDuration", 5))
                .body().path("taskId").asLong();
        runUntilTerminal(taskId);

        JsonNode records = get("/api/tasks/" + taskId, token).body().path("records");
        assertThat(records.size()).isEqualTo(3);
        List<Path> storedFiles = new ArrayList<>();
        for (JsonNode record : records) {
            storedFiles.add(Path.of("target/test-data/storage").resolve(record.path("objectKey").asText()));
        }
        assertThat(storedFiles).allMatch(Files::isRegularFile);

        // 其他用户不能删除该任务
        assertThat(postJson("/api/auth/register", null,
                mapOf("username", "tasktrasheve", "password", "Passw0rd!")).status()).isEqualTo(201);
        String eveToken = postJson("/api/auth/login", null,
                mapOf("account", "tasktrasheve", "password", "Passw0rd!")).body().path("token").asText();
        assertThat(postJson("/api/tasks/" + taskId + "/trash", eveToken, mapOf()).status()).isEqualTo(404);

        // 删除整个任务：任务描述与所有分镜一起进入回收站，文件仍保留
        assertThat(postJson("/api/tasks/" + taskId + "/trash", token, mapOf()).status()).isEqualTo(200);
        assertThat(get("/api/tasks", token).body().path("total").asLong()).isZero();
        assertThat(get("/api/tasks/" + taskId, token).status()).isEqualTo(404);
        assertThat(get("/api/records?page=0&size=10", token).body().path("total").asLong()).isZero();
        JsonNode trashed = get("/api/records/trash?page=0&size=100", token).body();
        assertThat(trashed.path("total").asLong()).isEqualTo(3);
        for (JsonNode item : trashed.path("items")) {
            assertThat(item.path("prompt").asText()).contains("雨夜霓虹街道的赛博漫剧");
        }
        assertThat(storedFiles).allMatch(Files::isRegularFile);

        // 部分还原：只还原其中一段，任务描述随该段回到历史列表，其余两段留在回收站
        long firstRecordId = trashed.path("items").get(0).path("id").asLong();
        assertThat(postJson("/api/records/" + firstRecordId + "/restore", token, mapOf()).status()).isEqualTo(200);
        assertThat(get("/api/tasks", token).body().path("total").asLong()).isEqualTo(1);
        JsonNode restoredDetail = get("/api/tasks/" + taskId, token).body();
        assertThat(restoredDetail.path("prompt").asText()).contains("雨夜霓虹街道的赛博漫剧");
        assertThat(restoredDetail.path("records").size()).isEqualTo(1);
        assertThat(get("/api/records/trash?page=0&size=100", token).body().path("total").asLong()).isEqualTo(2);
        assertThat(postJson("/api/records/" + firstRecordId + "/trash", token, mapOf()).status()).isEqualTo(200);
        assertThat(get("/api/records/trash?page=0&size=100", token).body().path("total").asLong()).isEqualTo(3);

        // 逐个彻底删除：最后一条删完后任务描述行也一并物理删除
        for (JsonNode item : trashed.path("items")) {
            assertThat(delete("/api/records/" + item.path("id").asLong(), token).status()).isEqualTo(200);
        }
        assertThat(storedFiles).noneMatch(Files::exists);
        assertThat(get("/api/records/trash?page=0&size=100", token).body().path("total").asLong()).isZero();
        assertThat(aiTaskRepository.findById(taskId)).isEmpty();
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
        assertThat(optimize.body().path("resolvedModelId").asText()).isEqualTo("doubao-seedance-2-5-260628");
        assertThat(optimize.body().path("segmentCount").asInt()).isEqualTo(3);
        // Seedance 2.5 720P = 227 积分/秒 × 15 秒 = 3405 积分；AI优化提示词按 kimi-k3.1-pro token 用量扣积分
        assertThat(optimize.body().path("estimatedCost").decimalValue()).isEqualByComparingTo("3405.00");
        BigDecimal comicOptimizeCost = optimizeCostOf(optimize.body());
        assertThat(optimize.body().path("balanceAfter").decimalValue())
                .isEqualByComparingTo(new BigDecimal("5000.00").subtract(comicOptimizeCost));

        long draftId = optimize.body().path("draftId").asLong();
        ApiResponse confirm = postJson("/api/prompt/confirm", token, mapOf("draftId", draftId, "segmentDuration", 5));
        assertThat(confirm.status()).isEqualTo(200);
        long taskId = confirm.body().path("taskId").asLong();
        assertThat(confirm.body().path("modelId").asText()).isEqualTo("doubao-seedance-2-5-260628");
        assertThat(confirm.body().path("balance").decimalValue())
                .isEqualByComparingTo(new BigDecimal("5000.00").subtract(comicOptimizeCost).subtract(new BigDecimal("3405.00")));

        runUntilTerminal(taskId);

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
    void comicConfirmAcceptsNonUniformStoryboardAndGeneratesOneVideoPerSegment() throws Exception {
        String token = registerAndLogin("comicplanuser", "Passw0rd!");
        long userId = get("/api/auth/me", token).body().path("id").asLong();
        rechargeViaNotify(userId, token, "50.00", "TRADE-COMIC-PLAN-1");

        ApiResponse optimize = postJson("/api/prompt/optimize", token, mapOf(
                "originText", "女孩在雨夜霓虹街道奔跑并回头望向身后的鹿",
                "taskType", "COMIC",
                "modelVersion", "seedance-2.0",
                "duration", 15,
                "segmentDuration", 5));
        assertThat(optimize.status()).isEqualTo(200);
        assertThat(optimize.body().path("storyboardJson").asText()).contains("\"segments\"");
        long draftId = optimize.body().path("draftId").asLong();

        String storyboardJson = """
                {"segments":[
                  {"no":1,"duration":10,"prompt":"远景：女孩在雨夜街道向前奔跑，霓虹倒影拉长"},
                  {"no":2,"duration":5,"prompt":"近景：女孩回身，发光鹿从巷口缓缓走出"}
                ]}""";
        ApiResponse confirm = postJson("/api/prompt/confirm", token, mapOf(
                "draftId", draftId, "segmentDuration", 5, "storyboardJson", storyboardJson));
        assertThat(confirm.status()).as(confirm.raw()).isEqualTo(200);
        long taskId = confirm.body().path("taskId").asLong();
        // Seedance 2.0 = 150 积分/秒 × 15 秒 = 2250 积分，分镜非均分不改变总价
        assertThat(confirm.body().path("costAmount").decimalValue()).isEqualByComparingTo("2250.0000");

        runUntilTerminal(taskId);
        ApiResponse detail = get("/api/tasks/" + taskId, token);
        assertThat(detail.body().path("status").asText()).isEqualTo("SUCCEEDED");
        JsonNode records = detail.body().path("records");
        assertThat(records.size()).isEqualTo(2);
        assertThat(records.get(0).path("segmentNo").asInt()).isEqualTo(1);
        assertThat(records.get(0).path("duration").asInt()).isEqualTo(10);
        assertThat(records.get(0).path("url").asText()).contains("/seg-1.svg");
        assertThat(records.get(1).path("segmentNo").asInt()).isEqualTo(2);
        assertThat(records.get(1).path("duration").asInt()).isEqualTo(5);
        assertThat(records.get(1).path("url").asText()).contains("/seg-2.svg");
        String extra = aiTaskRepository.findById(taskId).orElseThrow().getExtraJson();
        assertThat(extra).contains("\"planning\":\"AI_STORYBOARD\"")
                .contains("\"status\":\"SUCCEEDED\"")
                .contains("发光鹿从巷口缓缓走出");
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
        // Seedance 2.6（2.5 flash 720P）= 149 积分/秒 × 6 秒 = 894 积分；AI优化提示词按 token 用量扣积分
        BigDecimal refundOptimizeCost = optimizeCostOf(optimize.body());
        assertThat(confirm.body().path("costAmount").decimalValue()).isEqualByComparingTo("894.0000");
        assertThat(confirm.body().path("balance").decimalValue())
                .isEqualByComparingTo(new BigDecimal("1000.00").subtract(refundOptimizeCost).subtract(new BigDecimal("894.00")));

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
        // 退还任务预扣的 894 积分，AI优化提示词消耗的积分为已发生成本不退还
        assertThat(userAccountRepository.findById(userId).orElseThrow().getBalance())
                .isEqualByComparingTo(new BigDecimal("1000.00").subtract(refundOptimizeCost));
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

    @Test
    void signedFileSupportsRangeRequests() throws Exception {
        String token = registerAndLogin("rangeuser", "Passw0rd!");
        long userId = get("/api/auth/me", token).body().path("id").asLong();
        rechargeViaNotify(userId, token, "10.00", "TRADE-RANGE-1");

        ApiResponse optimize = postJson("/api/prompt/optimize", token, mapOf(
                "originText", "清晨薄雾中的山谷",
                "taskType", "IMAGE",
                "modelVersion", "seedream-5.0"));
        long draftId = optimize.body().path("draftId").asLong();
        long taskId = postJson("/api/prompt/confirm", token, mapOf("draftId", draftId))
                .body().path("taskId").asLong();
        taskExecutionService.dispatchQueued();
        taskExecutionService.pollRunning();

        JsonNode record = get("/api/tasks/" + taskId, token).body().path("records").get(0);
        String signedUrl = record.path("url").asText();
        String objectKey = record.path("objectKey").asText();
        long length = Files.size(Path.of("target/test-data/storage").resolve(objectKey));
        assertThat(length).isGreaterThan(10);

        ApiResponse full = getSigned(signedUrl);
        assertThat(full.status()).isEqualTo(200);
        assertThat(full.raw()).contains("<svg");
        assertThat(full.headers().firstValue("Accept-Ranges")).contains("bytes");

        ApiResponse partial = getRange(signedUrl, "bytes=0-9");
        assertThat(partial.status()).isEqualTo(206);
        assertThat(partial.headers().firstValue("Content-Range")).contains("bytes 0-9/" + length);
        assertThat(partial.raw()).isEqualTo(full.raw().substring(0, 10));

        ApiResponse suffix = getRange(signedUrl, "bytes=-5");
        assertThat(suffix.status()).isEqualTo(206);
        assertThat(suffix.headers().firstValue("Content-Range"))
                .contains("bytes " + (length - 5) + "-" + (length - 1) + "/" + length);

        ApiResponse unsatisfiable = getRange(signedUrl, "bytes=" + length + "-");
        assertThat(unsatisfiable.status()).isEqualTo(416);
        assertThat(unsatisfiable.headers().firstValue("Content-Range")).contains("bytes */" + length);

        // 未签名链接即使带 Range 也必须拒绝
        assertThat(getRange("/api/files/" + objectKey, "bytes=0-9").status()).isEqualTo(401);
    }

    @Test
    void reOptimizingAlreadyOptimizedPromptIsIdempotentAndEditedTextIsUsed() throws Exception {
        String token = registerAndLogin("idempotentuser", "Passw0rd!");
        long userId = get("/api/auth/me", token).body().path("id").asLong();
        rechargeViaNotify(userId, token, "10.00", "TRADE-IDEMPOTENT-1");

        ApiResponse first = postJson("/api/prompt/optimize", token, mapOf(
                "originText", "平安夜，圣诞节",
                "taskType", "IMAGE",
                "modelVersion", "seedream-5.0"));
        assertThat(first.status()).isEqualTo(200);
        String optimized = first.body().path("optimizedText").asText();
        assertThat(optimized).contains("平安夜，圣诞节，主体清晰突出");

        // 将优化结果复制回原始描述再优化：修饰词不得重复叠加
        ApiResponse second = postJson("/api/prompt/optimize", token, mapOf(
                "originText", optimized,
                "taskType", "IMAGE",
                "modelVersion", "seedream-5.0"));
        assertThat(second.status()).isEqualTo(200);
        assertThat(second.body().path("optimizedText").asText()).isEqualTo(optimized);
        assertThat(optimized.split("主体清晰突出", -1).length - 1).isEqualTo(1);

        // 用户直接编辑最新优化结果后确认生成：应以编辑后的文本为准
        long draftId = second.body().path("draftId").asLong();
        String edited = "平安夜，圣诞节，温暖的烛光与飘雪，电影级光影层次";
        ApiResponse confirm = postJson("/api/prompt/confirm", token, mapOf(
                "draftId", draftId,
                "optimizedText", edited));
        assertThat(confirm.status()).isEqualTo(200);
        long taskId = confirm.body().path("taskId").asLong();
        assertThat(aiTaskRepository.findById(taskId).orElseThrow().getPrompt()).isEqualTo(edited);
        assertThat(promptDraftRepository.findById(draftId).orElseThrow().getOptimizedText()).isEqualTo(edited);
    }

    @Test
    void aspectRatioFlowsFromDraftToTaskAndMockArtifact() throws Exception {
        String token = registerAndLogin("ratiouser", "Passw0rd!");
        long userId = get("/api/auth/me", token).body().path("id").asLong();
        rechargeViaNotify(userId, token, "10.00", "TRADE-RATIO-1");

        assertThat(postJson("/api/prompt/optimize", token, mapOf(
                "originText", "平安夜的街道",
                "taskType", "IMAGE",
                "modelVersion", "seedream-5.0",
                "aspectRatio", "3:1")).status()).isEqualTo(400);

        ApiResponse optimize = postJson("/api/prompt/optimize", token, mapOf(
                "originText", "平安夜的街道",
                "taskType", "IMAGE",
                "modelVersion", "seedream-5.0",
                "aspectRatio", "9:16"));
        assertThat(optimize.status()).isEqualTo(200);
        assertThat(optimize.body().path("aspectRatio").asText()).isEqualTo("9:16");
        long draftId = optimize.body().path("draftId").asLong();

        ApiResponse confirm = postJson("/api/prompt/confirm", token, mapOf(
                "draftId", draftId, "aspectRatio", "21:9"));
        assertThat(confirm.status()).isEqualTo(200);
        long taskId = confirm.body().path("taskId").asLong();
        assertThat(aiTaskRepository.findById(taskId).orElseThrow().getAspectRatio()).isEqualTo("21:9");

        taskExecutionService.dispatchQueued();
        taskExecutionService.pollRunning();
        JsonNode task = get("/api/tasks/" + taskId, token).body();
        assertThat(task.path("aspectRatio").asText()).isEqualTo("21:9");
        JsonNode record = task.path("records").get(0);
        assertThat(record.path("width").asInt()).isEqualTo(1680);
        assertThat(record.path("height").asInt()).isEqualTo(720);
        String svg = Files.readString(Path.of("target/test-data/storage")
                .resolve(record.path("objectKey").asText()));
        assertThat(svg).contains("width=\"1680\"").contains("height=\"720\"").contains("21:9");
    }

    @Test
    void mockCashierPageNotifiesParentAndCreditsBalance() throws Exception {
        String token = registerAndLogin("cashieruser", "Passw0rd!");
        long userId = get("/api/auth/me", token).body().path("id").asLong();
        ApiResponse created = postJson("/api/recharge/create", token, mapOf("amount", 20));
        assertThat(created.status()).isEqualTo(200);
        String orderNo = created.body().path("orderNo").asText();
        assertThat(created.body().path("payUrl").asText())
                .contains("/api/mock-pay/confirm?orderNo=" + orderNo);

        ApiResponse cashier = get("/api/mock-pay/confirm?orderNo=" + orderNo, null);
        assertThat(cashier.status()).isEqualTo(200);
        assertThat(cashier.raw()).contains("模拟支付成功").contains("MOCK_PAY_DONE");
        assertThat(cashier.raw()).contains("status: 'SUCCESS'");
        assertThat(get("/api/auth/me", token).body().path("balance").decimalValue())
                .isEqualByComparingTo("2000.00");
    }

    @Test
    void directGenerateCreatesTaskWithoutOptimizingPrompt() throws Exception {
        String token = registerAndLogin("directuser", "Passw0rd!");
        long userId = get("/api/auth/me", token).body().path("id").asLong();
        rechargeViaNotify(userId, token, "30", "DIRECTTRADE001");

        String text = "平安夜，圣诞节，暖色烛光与飘雪";
        ApiResponse direct = postJson("/api/prompt/direct", token, mapOf(
                "originText", text,
                "taskType", "IMAGE",
                "modelVersion", "seedream-5.0",
                "aspectRatio", "9:16"));
        assertThat(direct.status()).isEqualTo(200);
        long taskId = direct.body().path("taskId").asLong();
        BigDecimal cost = direct.body().path("costAmount").decimalValue();
        AiTask task = aiTaskRepository.findById(taskId).orElseThrow();
        assertThat(task.getPrompt()).isEqualTo(text);
        assertThat(task.getAspectRatio()).isEqualTo("9:16");
        assertThat(task.getStatus()).isEqualTo(TaskStatus.QUEUED);
        assertThat(task.getCostAmount()).isEqualByComparingTo(cost);
        assertThat(promptDraftRepository.findById(task.getDraftId()).orElseThrow().getStatus())
                .isEqualTo(DraftStatus.CONFIRMED);
        assertThat(currentBalance("directuser")).isEqualByComparingTo(new BigDecimal("3000.00").subtract(cost));

        // 非法比例与空描述必须拒绝，且不扣费
        assertThat(postJson("/api/prompt/direct", token, mapOf(
                "originText", text, "taskType", "IMAGE", "modelVersion", "seedream-5.0", "aspectRatio", "7:3")
        ).status()).isEqualTo(400);
        assertThat(postJson("/api/prompt/direct", token, mapOf(
                "originText", "   ", "taskType", "IMAGE", "modelVersion", "seedream-5.0")
        ).status()).isEqualTo(400);
        assertThat(currentBalance("directuser")).isEqualByComparingTo(new BigDecimal("3000.00").subtract(cost));
    }

    @Test
    void directComicPreparesEditableStoryboardWithoutAiOptimization() throws Exception {
        String token = registerAndLogin("comicdirectuser", "Passw0rd!");
        long userId = get("/api/auth/me", token).body().path("id").asLong();
        rechargeViaNotify(userId, token, "30", "COMIC-DIRECT-001");
        String text = "雪夜古城，红衣少女提灯走过石桥";

        ApiResponse prepared = postJson("/api/prompt/storyboard", token, mapOf(
                "originText", text,
                "taskType", "COMIC",
                "modelVersion", "seedance-2.0",
                "duration", 15,
                "segmentDuration", 5,
                "aspectRatio", "16:9"));
        assertThat(prepared.status()).isEqualTo(200);
        assertThat(prepared.body().path("optimizeCost").decimalValue()).isEqualByComparingTo("0");
        assertThat(prepared.body().path("promptTokens").asLong()).isZero();
        assertThat(prepared.body().path("completionTokens").asLong()).isZero();
        assertThat(prepared.body().path("optimizedText").asText()).isEqualTo(text);
        assertThat(prepared.body().path("segmentCount").asInt()).isEqualTo(3);
        assertThat(prepared.body().path("estimatedCost").decimalValue()).isEqualByComparingTo("2250.00");
        assertThat(prepared.body().path("balanceAfter").decimalValue()).isEqualByComparingTo("3000.00");
        JsonNode initialSegments = jsonMapper.readTree(prepared.body().path("storyboardJson").asText()).path("segments");
        assertThat(initialSegments.size()).isEqualTo(3);
        assertThat(initialSegments.get(0).path("duration").asInt()).isEqualTo(5);
        long draftId = prepared.body().path("draftId").asLong();
        assertThat(promptDraftRepository.findById(draftId).orElseThrow().getStatus()).isEqualTo(DraftStatus.DRAFT);

        // 用户不经过 AI 优化，直接把分镜改成非均分 5 + 4 + 6 秒并逐镜改写描述
        String customStoryboard = "{\"segments\":["
                + "{\"no\":1,\"duration\":5,\"prompt\":\"远景：雪夜古城与石桥\"},"
                + "{\"no\":2,\"duration\":4,\"prompt\":\"近景：少女提灯回眸\"},"
                + "{\"no\":3,\"duration\":6,\"prompt\":\"特写：灯火映照笑意\"}]}";
        ApiResponse confirmed = postJson("/api/prompt/confirm", token, mapOf(
                "draftId", draftId,
                "segmentDuration", 5,
                "optimizedText", text,
                "aspectRatio", "16:9",
                "storyboardJson", customStoryboard));
        assertThat(confirmed.status()).isEqualTo(200);
        long taskId = confirmed.body().path("taskId").asLong();
        assertThat(confirmed.body().path("costAmount").decimalValue()).isEqualByComparingTo("2250.00");
        assertThat(currentBalance("comicdirectuser")).isEqualByComparingTo("750.00");

        runUntilTerminal(taskId);
        JsonNode records = get("/api/tasks/" + taskId, token).body().path("records");
        assertThat(records.size()).isEqualTo(3);
        assertThat(records.get(0).path("duration").asInt()).isEqualTo(5);
        assertThat(records.get(1).path("duration").asInt()).isEqualTo(4);
        assertThat(records.get(2).path("duration").asInt()).isEqualTo(6);
        assertThat(aiTaskRepository.findById(taskId).orElseThrow().getExtraJson())
                .contains("远景：雪夜古城与石桥").contains("\"planning\":\"AI_STORYBOARD\"");
    }

    @Test
    void directComicAllowsStoryboardOnlyWithoutMainDescription() throws Exception {
        String token = registerAndLogin("storyboardonly", "Passw0rd!");
        long userId = get("/api/auth/me", token).body().path("id").asLong();
        rechargeViaNotify(userId, token, "30", "STORYBOARD-ONLY-001");

        String customStoryboard = "{\"segments\":["
                + "{\"no\":1,\"duration\":5,\"prompt\":\"镜一：红衣少女走上石桥\"},"
                + "{\"no\":2,\"duration\":5,\"prompt\":\"镜二：桥下灯火渐次亮起\"},"
                + "{\"no\":3,\"duration\":5,\"prompt\":\"镜三：远处钟楼敲响午夜\"}]}";
        ApiResponse direct = postJson("/api/prompt/direct", token, mapOf(
                "originText", "",
                "taskType", "COMIC",
                "modelVersion", "seedance-2.0",
                "duration", 15,
                "segmentDuration", 5,
                "aspectRatio", "16:9",
                "storyboardJson", customStoryboard));
        assertThat(direct.status()).isEqualTo(200);
        long taskId = direct.body().path("taskId").asLong();
        AiTask task = aiTaskRepository.findById(taskId).orElseThrow();
        assertThat(task.getPrompt()).contains("镜一：红衣少女走上石桥").contains("镜三：远处钟楼敲响午夜");
        assertThat(task.getExtraJson()).contains("红衣少女走上石桥");

        runUntilTerminal(taskId);
        assertThat(get("/api/tasks/" + taskId, token).body().path("records").size()).isEqualTo(3);

        // 图片/视频仍必须有文字描述
        assertThat(postJson("/api/prompt/direct", token, mapOf(
                "originText", " ", "taskType", "IMAGE", "modelVersion", "seedream-5.0"
        )).status()).isEqualTo(400);
        assertThat(postJson("/api/prompt/direct", token, mapOf(
                "originText", " ", "taskType", "COMIC", "modelVersion", "seedance-2.0",
                "duration", 15, "segmentDuration", 5
        )).status()).isEqualTo(400);
    }

    @Test
    void durationLimitsPreventOversizedGeneration() throws Exception {
        String token = registerAndLogin("durationuser", "Passw0rd!");
        Map<String, Object> base = mapOf("originText", "雨夜霓虹街道", "taskType", "VIDEO",
                "aspectRatio", "16:9");

        Map<String, Object> video20 = new LinkedHashMap<>(base);
        video20.put("modelVersion", "seedance-2.0");
        video20.put("duration", 20);
        ApiResponse tooLongFor20 = postJson("/api/prompt/direct", token, video20);
        assertThat(tooLongFor20.status()).isEqualTo(400);
        assertThat(tooLongFor20.raw()).contains("4-15");

        Map<String, Object> video31 = new LinkedHashMap<>(base);
        video31.put("modelVersion", "seedance-2.5");
        video31.put("duration", 31);
        ApiResponse tooLongFor25 = postJson("/api/prompt/direct", token, video31);
        assertThat(tooLongFor25.status()).isEqualTo(400);
        assertThat(tooLongFor25.raw()).contains("4-30");

        Map<String, Object> comic = new LinkedHashMap<>(base);
        comic.put("taskType", "COMIC");
        comic.put("modelVersion", "seedance-2.0");
        comic.put("duration", 16);
        comic.put("segmentDuration", 4);
        ApiResponse comicTooLong = postJson("/api/prompt/direct", token, comic);
        assertThat(comicTooLong.status()).isEqualTo(400);
        assertThat(comicTooLong.raw()).contains("5-15");

        comic.put("duration", 15);
        comic.put("segmentDuration", 20);
        ApiResponse comicBadSegment = postJson("/api/prompt/direct", token, comic);
        assertThat(comicBadSegment.status()).isEqualTo(400);
        assertThat(comicBadSegment.raw()).contains("4-15");
    }

    @Test
    void allFiveSeedanceModelsAreExposedWithRealDurationsAndPricing() throws Exception {
        ApiResponse models = get("/api/models", null);
        assertThat(models.status()).isEqualTo(200);
        Map<String, Integer> expectedDurations = Map.of(
                "seedance-2.0", 15,
                "seedance-2.0-fast", 15,
                "seedance-2.0-mini", 15,
                "seedance-2.5", 30,
                "seedance-2.6", 30);
        for (String taskType : List.of("VIDEO", "COMIC")) {
            List<JsonNode> filtered = new ArrayList<>();
            for (JsonNode item : models.body()) {
                if (taskType.equals(item.path("taskType").asText())) {
                    filtered.add(item);
                }
            }
            assertThat(filtered).hasSize(5);
            for (JsonNode item : filtered) {
                assertThat(expectedDurations).containsEntry(item.path("version").asText(),
                        item.path("maxDurationSeconds").asInt());
            }
        }

        ApiResponse pricing = get("/api/pricing", null);
        assertThat(pricing.body().path("videoPerSecond").path("seedance-2.0-fast").decimalValue())
                .isEqualByComparingTo("120");
        assertThat(pricing.body().path("videoPerSecond").path("seedance-2.0-mini").decimalValue())
                .isEqualByComparingTo("75");

        String token = registerAndLogin("fivemodelsuser", "Passw0rd!");
        long userId = get("/api/auth/me", token).body().path("id").asLong();
        rechargeViaNotify(userId, token, "50.00", "TRADE-FIVE-MODELS-1");
        Map<String, Object> base = mapOf("originText", "雨夜霓虹街道", "taskType", "VIDEO", "aspectRatio", "16:9");
        Map<String, Object> fastTooLong = new LinkedHashMap<>(base);
        fastTooLong.put("modelVersion", "seedance-2.0-fast");
        fastTooLong.put("duration", 16);
        assertThat(postJson("/api/prompt/direct", token, fastTooLong).status()).isEqualTo(400);

        Map<String, Object> miniTooLong = new LinkedHashMap<>(base);
        miniTooLong.put("modelVersion", "seedance-2.0-mini");
        miniTooLong.put("duration", 16);
        assertThat(postJson("/api/prompt/direct", token, miniTooLong).status()).isEqualTo(400);

        Map<String, Object> fastOk = new LinkedHashMap<>(base);
        fastOk.put("modelVersion", "seedance-2.0-fast");
        fastOk.put("duration", 5);
        ApiResponse fastResp = postJson("/api/prompt/direct", token, fastOk);
        assertThat(fastResp.status()).as(fastResp.raw()).isEqualTo(200);
        assertThat(fastResp.body().path("costAmount").decimalValue()).isEqualByComparingTo("600.00");

        Map<String, Object> miniComic = new LinkedHashMap<>(fastOk);
        miniComic.put("taskType", "COMIC");
        miniComic.put("modelVersion", "seedance-2.0-mini");
        miniComic.put("duration", 5);
        miniComic.put("segmentDuration", 5);
        ApiResponse miniResp = postJson("/api/prompt/direct", token, miniComic);
        assertThat(miniResp.status()).isEqualTo(200);
        assertThat(miniResp.body().path("costAmount").decimalValue()).isEqualByComparingTo("375.00");
    }

    @Test
    void pointsRatioAndOptimizeCostFollowModelUsage() throws Exception {
        ApiResponse pricing = get("/api/pricing", null);
        assertThat(pricing.status()).isEqualTo(200);
        assertThat(pricing.body().path("pointsPerYuan").decimalValue()).isEqualByComparingTo("100");
        assertThat(pricing.body().path("optimizeModel").asText()).isEqualTo("kimi-k3.1-pro");
        assertThat(pricing.body().path("optimizeInputPointsPerMillion").decimalValue())
                .isEqualByComparingTo("1950");
        assertThat(pricing.body().path("optimizeOutputPointsPerMillion").decimalValue())
                .isEqualByComparingTo("10200");
        assertThat(pricing.body().path("videoPerSecond").path("seedance-2.0").decimalValue())
                .isEqualByComparingTo("150");
        assertThat(pricing.body().path("imageCost").path("seedream-5.0").decimalValue())
                .isEqualByComparingTo("30");

        String token = registerAndLogin("pointsuser", "Passw0rd!");
        long userId = get("/api/auth/me", token).body().path("id").asLong();
        rechargeViaNotify(userId, token, "1.00", "TRADE-POINTS-1");
        assertThat(currentBalance("pointsuser")).isEqualByComparingTo("100.0000");

        ApiResponse optimize = postJson("/api/prompt/optimize", token, mapOf(
                "originText", "雨夜霓虹街道", "taskType", "VIDEO",
                "modelVersion", "seedance-2.0", "duration", 5));
        assertThat(optimize.status()).isEqualTo(200);
        BigDecimal expectedOptimizeCost = optimizeCostOf(optimize.body());
        assertThat(expectedOptimizeCost).isGreaterThan(BigDecimal.ZERO);
        assertThat(optimize.body().path("balanceAfter").decimalValue())
                .isEqualByComparingTo(new BigDecimal("100.00").subtract(expectedOptimizeCost));
        // Seedance 2.0 720P = 150 积分/秒 × 5 秒
        assertThat(optimize.body().path("estimatedCost").decimalValue()).isEqualByComparingTo("750.00");
        assertThat(balanceLedgerRepository.findByUserIdAndOrderNoOrderByCreatedAtDesc(
                userId, "OPT-" + optimize.body().path("draftId").asLong()))
                .singleElement()
                .satisfies(ledger -> {
                    assertThat(ledger.getBizType()).isEqualTo("CONSUME");
                    assertThat(ledger.getChangeAmount()).isEqualByComparingTo(expectedOptimizeCost.negate());
                    assertThat(ledger.getRemark()).contains("AI优化提示词", "kimi-k3.1-pro", "tokens");
                });
    }

    /* ---------------- 测试辅助 ---------------- */

    /** 分镜任务逐段异步执行，循环调度直至进入终态。 */
    private void runUntilTerminal(long taskId) throws Exception {
        for (int i = 0; i < 100; i++) {
            AiTask task = aiTaskRepository.findById(taskId).orElseThrow();
            if (task.getStatus() == TaskStatus.SUCCEEDED || task.getStatus() == TaskStatus.FAILED) {
                return;
            }
            taskExecutionService.dispatchQueued();
            taskExecutionService.pollRunning();
            Thread.sleep(100);
        }
        throw new AssertionError("任务未在预期时间内完成 taskId=" + taskId);
    }

    private BigDecimal optimizeCostOf(JsonNode body) {
        BigDecimal expected = pricingService.optimizeCost(
                body.path("promptTokens").asLong(), body.path("completionTokens").asLong());
        assertThat(body.path("optimizeCost").decimalValue()).isEqualByComparingTo(expected);
        return expected;
    }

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

    /** 签名 URL 里的域名是配置的对外前缀，测试需改回随机端口的实际地址。 */
    private ApiResponse getSigned(String signedUrl) throws Exception {
        URI target = URI.create(signedUrl);
        return get(target.getRawPath() + "?" + target.getRawQuery(), null);
    }

    private ApiResponse getRange(String signedUrlOrPath, String range) throws Exception {
        URI target = URI.create(signedUrlOrPath);
        String path = target.getRawPath() + (target.getRawQuery() == null ? "" : "?" + target.getRawQuery());
        HttpRequest request = HttpRequest.newBuilder(uri(path))
                .header("Range", range)
                .GET()
                .build();
        return send(request);
    }

    private ApiResponse delete(String path, String token) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(uri(path)).DELETE();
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
        return new ApiResponse(response.statusCode(), body,
                node == null ? jsonMapper.createObjectNode() : node, response.headers());
    }

    private URI uri(String path) {
        String port = environment.getProperty("local.server.port");
        return URI.create("http://localhost:" + port + path);
    }

    private record ApiResponse(int status, String raw, JsonNode body, HttpHeaders headers) {
    }
}
