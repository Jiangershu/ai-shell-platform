package com.example.aishell.model;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.aishell.config.PricingProperties;
import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

class PricingServiceTest {

    private final PricingService pricingService = new PricingService(new PricingProperties());

    @Test
    void optimizeCostUsesKimiK31ProInputAndOutputTokenRates() {
        // 星枢云 kimi-k3.1-pro：输入 19.50 元/MTok、输出 102.00 元/MTok；1 元 = 100 积分
        assertThat(pricingService.optimizeModel()).isEqualTo("kimi-k3.1-pro");
        assertThat(pricingService.optimizeInputPointsPerMillion()).isEqualByComparingTo("1950");
        assertThat(pricingService.optimizeOutputPointsPerMillion()).isEqualByComparingTo("10200");

        // 86 × 1950 + 90 × 10200 = 1,085,700 积分/百万 = 1.0857 → 向上取整 1.09 积分
        assertThat(pricingService.optimizeCost(86, 90)).isEqualByComparingTo("1.09");
        assertThat(pricingService.optimizeCost(1_000_000, 1_000_000)).isEqualByComparingTo("12150.00");
        assertThat(pricingService.optimizeCost(0, 0)).isEqualByComparingTo("0.01");
    }

    @Test
    void rechargeConvertsYuanToPointsAtSeedanceRatio() {
        assertThat(pricingService.pointsPerYuan()).isEqualByComparingTo("100");
        assertThat(pricingService.toPoints(new BigDecimal("19.50"))).isEqualByComparingTo("1950.00");
        assertThat(pricingService.toPoints(new BigDecimal("102.00"))).isEqualByComparingTo("10200.00");
    }
}
