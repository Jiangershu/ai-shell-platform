package com.example.aishell.prompt;

import com.example.aishell.common.BusinessException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 漫剧分镜计划：每个分镜对应一次独立的 Seedance 内容生成任务，最终各自落一条 generation_record。
 * 分镜提示词只描述本镜特有的动作/景别/情绪，全局角色与风格锚点保存在 ai_task.prompt，
 * 由执行器逐段拼接，避免用户编辑主提示词时与分镜表内容不一致。
 */
public final class Storyboard {

    public static final int MIN_SEGMENT_SECONDS = 4;
    public static final int MAX_SEGMENT_SECONDS = 15;
    public static final int MAX_SEGMENT_COUNT = 8;

    /** 单个分镜：序号、时长（秒）、本镜专属画面描述。 */
    public record Segment(int no, int duration, String prompt) {
    }

    /** 分镜计划：items 为执行顺序，planning 标记来源（AI_STORYBOARD / EVEN_SPLIT）。 */
    public record Plan(List<Segment> items, String planning) {
        public Plan {
            items = List.copyOf(items);
        }

        public int totalSeconds() {
            return items.stream().mapToInt(Segment::duration).sum();
        }
    }

    private Storyboard() {
    }

    /** 按参考分镜时长做均分配平，保证每段 4-15 秒且总和等于 totalDuration。 */
    public static Plan even(int totalDuration, int targetSegmentDuration, int maxModelDuration) {
        if (totalDuration < MIN_SEGMENT_SECONDS) {
            throw new BusinessException("生成时长需在 5-" + maxModelDuration + " 秒之间");
        }
        int target = Math.max(MIN_SEGMENT_SECONDS, Math.min(MAX_SEGMENT_SECONDS, targetSegmentDuration));
        int cap = Math.min(MAX_SEGMENT_SECONDS, maxModelDuration);
        int count = Math.min(MAX_SEGMENT_COUNT,
                Math.min(totalDuration / MIN_SEGMENT_SECONDS, (totalDuration + target - 1) / target));
        count = Math.max(1, count);
        while (count > 1 && Math.ceil(totalDuration / (double) count) > cap) {
            count--;
        }
        int base = totalDuration / count;
        int remainder = totalDuration % count;
        List<Segment> items = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            int duration = base + (i < remainder ? 1 : 0);
            items.add(new Segment(i + 1, duration, defaultSegmentPrompt(i + 1, count, duration)));
        }
        return new Plan(items, "EVEN_SPLIT");
    }

    private static String defaultSegmentPrompt(int no, int total, int duration) {
        if (no == 1) {
            return "第 1 镜（共 " + total + " 镜，约 " + duration + " 秒）：开场建立场景与主体，"
                    + "保持角色形象、服装、场景光线与整体风格一致，为后续镜头做好衔接。";
        }
        return "第 " + no + " 镜（共 " + total + " 镜，约 " + duration + " 秒）：承接上一镜的动作与视线，"
                + "推进剧情并展现新的景别或运动，保持角色形象、场景与光影风格统一。";
    }

    /** 解析前端提交或 AI 返回的分镜表，强制校验时长、段数与总时长。 */
    public static Plan parse(String json, JsonMapper mapper, int totalDuration, int maxModelDuration) {
        if (json == null || json.isBlank()) {
            throw new BusinessException("分镜表不能为空");
        }
        JsonNode root;
        try {
            root = mapper.readTree(json);
        } catch (RuntimeException ex) {
            throw new BusinessException("分镜表不是合法 JSON：" + ex.getMessage());
        }
        JsonNode array = root.has("segments") ? root.path("segments") : root.path("items");
        if (!array.isArray()) {
            throw new BusinessException("分镜表缺少 segments 数组");
        }
        if (array.isEmpty() || array.size() > MAX_SEGMENT_COUNT) {
            throw new BusinessException("分镜数量需在 1-" + MAX_SEGMENT_COUNT + " 个之间");
        }
        int cap = Math.min(MAX_SEGMENT_SECONDS, maxModelDuration);
        List<Segment> items = new ArrayList<>();
        int sum = 0;
        for (int i = 0; i < array.size(); i++) {
            JsonNode node = array.get(i);
            int duration = node.path("duration").asInt(-1);
            if (duration < MIN_SEGMENT_SECONDS || duration > cap) {
                throw new BusinessException("分镜 " + (i + 1) + " 时长需在 " + MIN_SEGMENT_SECONDS + "-" + cap + " 秒之间");
            }
            String prompt = node.path("prompt").asText("").trim();
            if (prompt.isBlank()) {
                throw new BusinessException("分镜 " + (i + 1) + " 缺少画面描述");
            }
            sum += duration;
            items.add(new Segment(i + 1, duration, prompt));
        }
        if (sum != totalDuration) {
            throw new BusinessException("分镜时长之和（" + sum + " 秒）需等于总时长（" + totalDuration + " 秒）");
        }
        return new Plan(items, "AI_STORYBOARD");
    }

    /** 用户只填写分镜表时，从各镜描述拼出主提示词，便于任务历史展示与后续继续优化。 */
    public static String composeTextFromStoryboard(String json, JsonMapper mapper) {
        if (json == null || json.isBlank()) {
            return "";
        }
        try {
            JsonNode root = mapper.readTree(json);
            JsonNode array = root.has("segments") ? root.path("segments") : root.path("items");
            if (!array.isArray()) {
                return "";
            }
            StringBuilder text = new StringBuilder();
            for (int i = 0; i < array.size(); i++) {
                String prompt = array.get(i).path("prompt").asText("").trim();
                if (!prompt.isBlank()) {
                    if (text.length() > 0) {
                        text.append('\n');
                    }
                    text.append("镜 ").append(i + 1).append("：").append(prompt);
                }
            }
            return text.toString();
        } catch (RuntimeException ex) {
            return "";
        }
    }

    /** 输出保存在 ai_task.extra_json 中的执行计划（含逐段执行状态）。 */
    public static String toPlanJson(Plan plan, int totalDuration, int targetSegmentDuration, JsonMapper mapper) {
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("totalDuration", totalDuration);
        root.put("segmentDuration", targetSegmentDuration);
        root.put("segments", plan.items().size());
        root.put("planning", plan.planning());
        List<Map<String, Object>> items = new ArrayList<>();
        for (Segment segment : plan.items()) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("no", segment.no());
            item.put("duration", segment.duration());
            item.put("prompt", segment.prompt());
            item.put("status", "PENDING");
            item.put("attempts", 0);
            item.put("startedAt", 0L);
            items.add(item);
        }
        root.put("items", items);
        return writeJson(root, mapper);
    }

    /** 输出给前端的轻量分镜表（仅序号、时长、描述）。 */
    public static String toStoryboardJson(Plan plan, JsonMapper mapper) {
        Map<String, Object> root = new LinkedHashMap<>();
        List<Map<String, Object>> items = new ArrayList<>();
        for (Segment segment : plan.items()) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("no", segment.no());
            item.put("duration", segment.duration());
            item.put("prompt", segment.prompt());
            items.add(item);
        }
        root.put("segments", items);
        return writeJson(root, mapper);
    }

    private static String writeJson(Object value, JsonMapper mapper) {
        try {
            return mapper.writeValueAsString(value);
        } catch (RuntimeException ex) {
            throw new IllegalStateException("序列化分镜计划失败", ex);
        }
    }

    /** 逐段拼接最终提示词：全局锚点 + 上一分镜摘要 + 本镜专属描述，实现文本层衔接。 */
    public static String composePrompt(String globalAnchor, List<Segment> items, int index) {
        Segment current = items.get(index);
        StringBuilder prompt = new StringBuilder();
        if (globalAnchor != null && !globalAnchor.isBlank()) {
            prompt.append(globalAnchor.trim()).append('\n');
        }
        if (index > 0) {
            prompt.append("上一分镜：").append(items.get(index - 1).prompt().trim()).append('\n');
        }
        prompt.append("本镜要求：").append(current.prompt().trim());
        return prompt.toString();
    }

    /** 分镜计划执行状态（用于 TaskExecutionService 状态机）。 */
    public static final class ExecutionPlan {
        public final int totalDuration;
        public final int targetSegmentDuration;
        public final String planning;
        public final List<Item> items;

        private ExecutionPlan(int totalDuration, int targetSegmentDuration, String planning, List<Item> items) {
            this.totalDuration = totalDuration;
            this.targetSegmentDuration = targetSegmentDuration;
            this.planning = planning;
            this.items = items;
        }

        public static ExecutionPlan parse(String extraJson, JsonMapper mapper) {
            if (extraJson == null || extraJson.isBlank()) {
                return null;
            }
            JsonNode root;
            try {
                root = mapper.readTree(extraJson);
            } catch (RuntimeException ex) {
                return null;
            }
            JsonNode array = root.path("items");
            if (!array.isArray() || array.isEmpty()) {
                return null;
            }
            int total = root.path("totalDuration").asInt(0);
            int target = root.path("segmentDuration").asInt(5);
            String planning = root.path("planning").asText("AI_STORYBOARD");
            List<Item> items = new ArrayList<>();
            for (JsonNode node : array) {
                items.add(new Item(
                        node.path("no").asInt(items.size() + 1),
                        node.path("duration").asInt(5),
                        node.path("prompt").asText(""),
                        node.path("status").asText("PENDING").toUpperCase(Locale.ROOT),
                        node.path("providerTaskId").asText(""),
                        node.path("attempts").asInt(0),
                        node.path("startedAt").asLong(0L)));
            }
            return new ExecutionPlan(total, target, planning, items);
        }

        public String toJson(JsonMapper mapper) {
            Map<String, Object> root = new LinkedHashMap<>();
            root.put("totalDuration", totalDuration);
            root.put("segmentDuration", targetSegmentDuration);
            root.put("segments", items.size());
            root.put("planning", planning);
            List<Map<String, Object>> serialized = new ArrayList<>();
            for (Item item : items) {
                Map<String, Object> map = new LinkedHashMap<>();
                map.put("no", item.no);
                map.put("duration", item.duration);
                map.put("prompt", item.prompt);
                map.put("status", item.status);
                map.put("providerTaskId", item.providerTaskId);
                map.put("attempts", item.attempts);
                map.put("startedAt", item.startedAt);
                if (item.errorMessage != null) {
                    map.put("errorMessage", item.errorMessage);
                }
                serialized.add(map);
            }
            root.put("items", serialized);
            return writeJson(root, mapper);
        }

        public Item pendingItem() {
            return items.stream().filter(item -> "PENDING".equals(item.status)).findFirst().orElse(null);
        }

        public Item runningItem() {
            return items.stream().filter(item -> "RUNNING".equals(item.status)).findFirst().orElse(null);
        }

        public boolean allSucceeded() {
            return items.stream().allMatch(item -> "SUCCEEDED".equals(item.status));
        }

        public int successfulSeconds() {
            return items.stream()
                    .filter(item -> "SUCCEEDED".equals(item.status))
                    .mapToInt(item -> item.duration)
                    .sum();
        }

        public static final class Item {
            public final int no;
            public final int duration;
            public final String prompt;
            public String status;
            public String providerTaskId;
            public int attempts;
            public long startedAt;
            public String errorMessage;

            private Item(int no, int duration, String prompt, String status, String providerTaskId,
                         int attempts, long startedAt) {
                this.no = no;
                this.duration = duration;
                this.prompt = prompt;
                this.status = status;
                this.providerTaskId = providerTaskId;
                this.attempts = attempts;
                this.startedAt = startedAt;
            }
        }
    }
}
