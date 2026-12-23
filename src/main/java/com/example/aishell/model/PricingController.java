package com.example.aishell.model;

import com.example.aishell.config.PricingProperties;
import java.math.BigDecimal;
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 前端定价信息：统一由后端下发充值比例、AI 优化提示词 token 单价与各生成模型积分单价。 */
@RestController
@RequestMapping("/api/pricing")
public class PricingController {

    private final PricingProperties properties;

    public PricingController(PricingProperties properties) {
        this.properties = properties;
    }

    @GetMapping
    public PricingView get() {
        return new PricingView(
                properties.getPointsPerYuan(),
                properties.getOptimizeModel(),
                properties.getOptimizeInputPointsPerMillion(),
                properties.getOptimizeOutputPointsPerMillion(),
                properties.getImageCost(),
                properties.getVideoPerSecond());
    }

    public record PricingView(BigDecimal pointsPerYuan,
                              String optimizeModel,
                              BigDecimal optimizeInputPointsPerMillion,
                              BigDecimal optimizeOutputPointsPerMillion,
                              Map<String, BigDecimal> imageCost,
                              Map<String, BigDecimal> videoPerSecond) {
    }
}
