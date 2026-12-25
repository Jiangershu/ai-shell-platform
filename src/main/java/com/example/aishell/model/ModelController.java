package com.example.aishell.model;

import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/models")
public class ModelController {

    private final ModelCatalog modelCatalog;

    public ModelController(ModelCatalog modelCatalog) {
        this.modelCatalog = modelCatalog;
    }

    @GetMapping
    public List<ModelView> list() {
        return modelCatalog.list().stream()
                .map(spec -> new ModelView(spec.taskType(), spec.version(), spec.displayName(), spec.modelId(),
                        ModelCatalog.maxDurationByModelId(spec.modelId())))
                .toList();
    }

    public record ModelView(TaskType taskType, String version, String displayName, String modelId,
                            int maxDurationSeconds) {
    }
}
