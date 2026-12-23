package com.example.aishell.model;

import com.example.aishell.common.BusinessException;
import com.example.aishell.config.AiProperties;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

/**
 * 模型目录：产品层统一包装为 Seedream / Seedance 系列能力，底层按任务类型路由到对应方舟模型ID。
 * Seedance 只用于视频生成，图片生成必须走 Seedream；漫剧统一路由到 Managed Agent 模型。
 */
@Component
public class ModelCatalog {

    private final List<ModelSpec> specs;

    public ModelCatalog(AiProperties aiProperties) {
        Map<String, String> overrides = aiProperties.getModels() == null ? Map.of() : aiProperties.getModels();
        List<ModelSpec> list = new ArrayList<>();
        list.add(image("seedream-5.0", "Seedream 5.0", "dola-seedream-5-0-pro-260628", overrides));
        list.add(image("seedream-5.5", "Seedream 5.5", "dola-seedream-5-0-pro-260628", overrides));
        List<ModelSpec> videoSpecs = List.of(
                video("seedance-2.0", "Seedance 2.0", "doubao-seedance-2-0-260128", overrides),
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
