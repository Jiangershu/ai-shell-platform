package com.example.aishell.task.gateway;

import com.example.aishell.common.BusinessException;
import com.example.aishell.config.AiProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.databind.json.JsonMapper;

/**
 * 生成网关装配：
 * <ul>
 *   <li>app.ai.provider=mock：本地模拟生成，不调用外部模型、不消耗额度；</li>
 *   <li>app.ai.provider=live（兼容旧值 ark）：真实调用千星 OpenAI 兼容网关。</li>
 * </ul>
 */
@Configuration
public class ModelGatewayConfig {

    @Bean
    public ModelGateway modelGateway(AiProperties properties, JsonMapper jsonMapper) {
        String provider = properties.getProvider() == null ? "" : properties.getProvider().trim();
        if ("mock".equalsIgnoreCase(provider)) {
            return new MockModelGateway(properties, jsonMapper);
        }
        if ("live".equalsIgnoreCase(provider) || "ark".equalsIgnoreCase(provider)) {
            ArkModelGateway ark = new ArkModelGateway(properties, jsonMapper);
            if (properties.getImage() != null && properties.getImage().isEnabled()) {
                return new DelegatingImageModelGateway(properties, jsonMapper, ark);
            }
            return ark;
        }
        throw new BusinessException("不支持的 app.ai.provider：" + provider + "，可选 mock / live");
    }
}
