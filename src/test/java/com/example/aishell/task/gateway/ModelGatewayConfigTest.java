package com.example.aishell.task.gateway;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.aishell.common.BusinessException;
import com.example.aishell.config.AiProperties;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class ModelGatewayConfigTest {

    private final ModelGatewayConfig config = new ModelGatewayConfig();
    private final JsonMapper jsonMapper = new JsonMapper();

    @Test
    void mockProviderUsesMockGateway() {
        AiProperties properties = new AiProperties();
        properties.setProvider("mock");
        assertThat(config.modelGateway(properties, jsonMapper)).isInstanceOf(MockModelGateway.class);
    }

    @Test
    void liveProviderUsesRealGateway() {
        AiProperties properties = new AiProperties();
        properties.setProvider("live");
        properties.setApiKey("test-key");
        assertThat(config.modelGateway(properties, jsonMapper)).isInstanceOf(ArkModelGateway.class);
    }

    @Test
    void legacyArkProviderStillWorks() {
        AiProperties properties = new AiProperties();
        properties.setProvider("ark");
        properties.setApiKey("test-key");
        assertThat(config.modelGateway(properties, jsonMapper)).isInstanceOf(ArkModelGateway.class);
    }

    @Test
    void unknownProviderIsRejected() {
        AiProperties properties = new AiProperties();
        properties.setProvider("unknown");
        assertThatThrownBy(() -> config.modelGateway(properties, jsonMapper))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("mock / live");
    }
}
