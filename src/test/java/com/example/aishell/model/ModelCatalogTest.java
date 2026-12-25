package com.example.aishell.model;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.aishell.config.AiProperties;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ModelCatalogTest {

    @Test
    void defaultCatalogUsesGatewayModelIds() {
        ModelCatalog catalog = new ModelCatalog(new AiProperties());
        assertThat(catalog.resolve(TaskType.IMAGE, "seedream-5.0").modelId())
                .isEqualTo("dola-seedream-5-0-pro-260628");
        assertThat(catalog.resolve(TaskType.VIDEO, "seedance-2.0-fast").modelId())
                .isEqualTo("doubao-seedance-2-0-fast-260128");
        assertThat(catalog.resolve(TaskType.VIDEO, "seedance-2.0-mini").modelId())
                .isEqualTo("doubao-seedance-2-0-mini-260615");
        assertThat(catalog.resolve(TaskType.VIDEO, "seedance-2.6").modelId())
                .isEqualTo("doubao-seedance-2-5-flash-261115");
        assertThat(catalog.resolve(TaskType.COMIC, "seedance-2.0-fast").modelId())
                .isEqualTo("doubao-seedance-2-0-fast-260128");
        assertThat(catalog.resolve(TaskType.COMIC, "seedance-2.0-mini").modelId())
                .isEqualTo("doubao-seedance-2-0-mini-260615");
        assertThat(catalog.resolve(TaskType.COMIC, "seedance-2.0").modelId())
                .isEqualTo("doubao-seedance-2-0-260128");
        assertThat(catalog.resolve(TaskType.COMIC, "seedance-2.5").modelId())
                .isEqualTo("doubao-seedance-2-5-260628");
        assertThat(catalog.resolve(TaskType.COMIC, "seedance-2.6").modelId())
                .isEqualTo("doubao-seedance-2-5-flash-261115");
    }

    @Test
    void overridesWorkForBothPlainAndBracketedKeysAndApplyToComic() {
        AiProperties properties = new AiProperties();
        properties.setModels(Map.of(
                "seedream-5.0", "custom-image-model",
                "[seedance-2.0]", "custom-video-model"));
        ModelCatalog catalog = new ModelCatalog(properties);
        assertThat(catalog.resolve(TaskType.IMAGE, "seedream-5.0").modelId()).isEqualTo("custom-image-model");
        assertThat(catalog.resolve(TaskType.VIDEO, "seedance-2.0").modelId()).isEqualTo("custom-video-model");
        assertThat(catalog.resolve(TaskType.COMIC, "seedance-2.0").modelId()).isEqualTo("custom-video-model");
    }

    @Test
    void maxDurationFollowsModelCapability() {
        assertThat(ModelCatalog.maxDurationSeconds("seedance-2.0")).isEqualTo(15);
        assertThat(ModelCatalog.maxDurationSeconds("seedance-2.0-fast")).isEqualTo(15);
        assertThat(ModelCatalog.maxDurationSeconds("seedance-2.0-mini")).isEqualTo(15);
        assertThat(ModelCatalog.maxDurationSeconds("seedance-2.5")).isEqualTo(30);
        assertThat(ModelCatalog.maxDurationSeconds("seedance-2.6")).isEqualTo(30);
        assertThat(ModelCatalog.maxDurationByModelId("doubao-seedance-2-0-fast-260128")).isEqualTo(15);
        assertThat(ModelCatalog.maxDurationByModelId("doubao-seedance-2-5-flash-261115")).isEqualTo(30);
    }

    @Test
    void catalogExposesAllFiveVideoAndComicModels() {
        ModelCatalog catalog = new ModelCatalog(new AiProperties());
        assertThat(catalog.listByType(TaskType.VIDEO)).hasSize(5);
        assertThat(catalog.listByType(TaskType.COMIC)).hasSize(5);
    }
}
