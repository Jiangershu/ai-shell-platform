package com.example.aishell.model;

import com.example.aishell.common.BusinessException;
import com.example.aishell.config.AiProperties;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

/**
 * 模型目录：产品层统一包装为 Seedream / Seedance 系列能力，底层按任务类型路由到对应方舟模型ID。
 * 视频与漫剧共用千星 Seedance 内容生成接口，完整接入模型广场已上线的 5 个 Seedance 模型。
 */
@Component
public class ModelCatalog {

    /** 前端展示版本 → 默认真实模型 ID（与 application.yml 中 app.ai.models 一致）。 */
    private static final Map<String, String> DEFAULT_MODEL_IDS = Map.of(
            "seedance-2.0", "doubao-seedance-2-0-260128",
            "seedance-2.0-fast", "doubao-seedance-2-0-fast-260128",
            "seedance-2.0-mini", "doubao-seedance-2-0-mini-260615",
            "seedance-2.5", "doubao-seedance-2-5-260628",
            "seedance-2.6", "doubao-seedance-2-5-flash-261115");

    /** 真实模型 ID → 单次内容生成时长上限（秒）：2.0 全系 15 秒，2.5 / 2.5-flash 为 30 秒。 */
    private static final Map<String, Integer> MAX_DURATION_BY_MODEL_ID = Map.of(
            "doubao-seedance-2-0-260128", 15,
            "doubao-seedance-2-0-fast-260128", 15,
            "doubao-seedance-2-0-mini-260615", 15,
            "doubao-seedance-2-5-260628", 30,
            "doubao-seedance-2-5-flash-261115", 30);

    private final List<ModelSpec> specs;

    public ModelCatalog(AiProperties aiProperties) {
        Map<String, String> overrides = aiProperties.getModels() == null ? Map.of() : aiProperties.getModels();
        List<ModelSpec> list = new ArrayList<>();
        list.add(image("seedream-5.0", "Seedream 5.0", "dola-seedream-5-0-pro-260628", overrides));
        list.add(image("seedream-5.5", "Seedream 5.5", "dola-seedream-5-0-pro-260628", overrides));
        List<ModelSpec> videoSpecs = List.of(
                video("seedance-2.0", "Seedance 2.0", "doubao-seedance-2-0-260128", overrides),
                video("seedance-2.0-fast", "Seedance 2.0 Fast", "doubao-seedance-2-0-fast-260128", overrides),
                video("seedance-2.0-mini", "Seedance 2.0 Mini", "doubao-seedance-2-0-mini-260615", overrides),
                video("seedance-2.5", "Seedance 2.5", "doubao-seedance-2-5-260628", overrides),
                video("seedance-2.6", "Seedance 2.6", "doubao-seedance-2-5-flash-261115", overrides));
        list.addAll(videoSpecs);
        // 漫剧与视频共用 Seedance 内容生成接口，必须与所选版本一致，避免按 2.0 扣积分却调用 2.5
        for (ModelSpec videoSpec : videoSpecs) {
            list.add(new ModelSpec(TaskType.COMIC, videoSpec.version(),
                    videoSpec.displayName() + " 漫剧", videoSpec.modelId()));
        }
        this.specs = List.copyOf(list);
    }

    private ModelSpec image(String version, String displayName, String defaultModelId, Map<String, String> overrides) {
        return new ModelSpec(TaskType.IMAGE, version, displayName, override(overrides, version, defaultModelId));
    }

    private ModelSpec video(String version, String displayName, String defaultModelId, Map<String, String> overrides) {
        return new ModelSpec(TaskType.VIDEO, version, displayName, override(overrides, version, defaultModelId));
    }

    /** 兼容 "seedream-5.0" 与 "[seedream-5.0]" 两种配置键。 */
    private String override(Map<String, String> overrides, String version, String defaultModelId) {
        String value = overrides.get(version);
        if (value == null || value.isBlank()) {
            value = overrides.get("[" + version + "]");
        }
        return value == null || value.isBlank() ? defaultModelId : value.trim();
    }

    /** 按真实模型 ID 查询单次生成时长上限（秒）；未知自定义覆盖模型按 30 秒处理。 */
    public static int maxDurationByModelId(String modelId) {
        Integer seconds = MAX_DURATION_BY_MODEL_ID.get(modelId);
        return seconds == null ? 30 : seconds;
    }

    /**
     * 按前端展示版本查询时长上限（秒）：先映射到对应真实模型 ID，再取该模型能力上限。
     * 视频与漫剧共用同一内容生成接口且每次仅提交一个任务，因此上限必须一致。
     */
    public static int maxDurationSeconds(String modelVersion) {
        String modelId = DEFAULT_MODEL_IDS.get(modelVersion);
        return modelId == null ? 30 : maxDurationByModelId(modelId);
    }

    public List<ModelSpec> list() {
        return specs;
    }

    public List<ModelSpec> listByType(TaskType taskType) {
        return specs.stream().filter(spec -> spec.taskType() == taskType).toList();
    }

    public ModelSpec resolve(TaskType taskType, String version) {
        if (taskType == null || version == null) {
            throw new BusinessException("任务类型和模型版本不能为空");
        }
        String normalized = version.trim();
        return specs.stream()
                .filter(spec -> spec.taskType() == taskType && spec.version().equalsIgnoreCase(normalized))
                .findFirst()
                .orElseThrow(() -> new BusinessException("不支持的模型版本：" + taskType + " / " + version));
    }
}
