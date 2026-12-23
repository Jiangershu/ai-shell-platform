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
        String comicModelId = aiProperties.getComicModelId();
        List<ModelSpec> list = new ArrayList<>();
        list.add(image("seedream-5.0", "Seedream 5.0", "doubao-seedream-5-0-pro-260628", overrides));
        list.add(image("seedream-5.5", "Seedream 5.5", "doubao-seedream-5-5-pro-260628", overrides));
        list.add(video("seedance-2.0", "Seedance 2.0", "doubao-seedance-2-0-260128", overrides));
        list.add(video("seedance-2.5", "Seedance 2.5", "doubao-seedance-2-5-260628", overrides));
        list.add(video("seedance-2.6", "Seedance 2.6", "doubao-seedance-2-5-flash-261115", overrides));
        list.add(new ModelSpec(TaskType.COMIC, "seedance-2.0", "Seedance 2.0 漫剧", comicModelId));
        list.add(new ModelSpec(TaskType.COMIC, "seedance-2.5", "Seedance 2.5 漫剧", comicModelId));
        list.add(new ModelSpec(TaskType.COMIC, "seedance-2.6", "Seedance 2.6 漫剧", comicModelId));
        this.specs = List.copyOf(list);
    }

    private ModelSpec image(String version, String displayName, String defaultModelId, Map<String, String> overrides) {
        return new ModelSpec(TaskType.IMAGE, version, displayName, overrides.getOrDefault(version, defaultModelId));
    }

    private ModelSpec video(String version, String displayName, String defaultModelId, Map<String, String> overrides) {
        return new ModelSpec(TaskType.VIDEO, version, displayName, overrides.getOrDefault(version, defaultModelId));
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
