package com.example.aishell.config;

import java.math.BigDecimal;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 积分定价配置：充值比例与图像/视频单价对齐字节跳动火山引擎「剧创」Seedance/Seedream 官方口径；
 * AI 优化提示词按千匠星枢 kimi-k3.1-pro 实际 token 用量与平台单价结算。
 * 1 元 = 100 积分（1 积分 = 0.01 元）。
 */
@ConfigurationProperties(prefix = "app.pricing")
public class PricingProperties {

    /** 充值兑换比例：1 元 = 100 积分。 */
    private BigDecimal pointsPerYuan = new BigDecimal("100");

    /** AI 优化提示词使用的文本模型。 */
    private String optimizeModel = "kimi-k3.1-pro";

    /** 优化模型输入单价（积分/百万 tokens）：星枢云 ¥19.50/MTok × 100 积分/元。 */
    private BigDecimal optimizeInputPointsPerMillion = new BigDecimal("1950");

    /** 优化模型输出单价（积分/百万 tokens）：星枢云 ¥102.00/MTok × 100 积分/元。 */
    private BigDecimal optimizeOutputPointsPerMillion = new BigDecimal("10200");

    /** 图像生成单价（积分/张）：Seedream 5.0 Pro 1K=30，Seedream 5.5 1.5K=13。 */
    private Map<String, BigDecimal> imageCost = Map.of(
            "seedream-5.0", new BigDecimal("30"),
            "seedream-5.5", new BigDecimal("13"));

    /** 视频/漫剧生成单价（积分/秒，720P 无视频素材输入）：2.0=150，2.0 fast=120，2.0 mini=75，2.5=227，2.5 flash=149。 */
    private Map<String, BigDecimal> videoPerSecond = Map.of(
            "seedance-2.0", new BigDecimal("150"),
            "seedance-2.0-fast", new BigDecimal("120"),
            "seedance-2.0-mini", new BigDecimal("75"),
            "seedance-2.5", new BigDecimal("227"),
            "seedance-2.6", new BigDecimal("149"));

    private BigDecimal defaultImageCost = new BigDecimal("30");
    private BigDecimal defaultVideoPerSecond = new BigDecimal("150");

    public BigDecimal getPointsPerYuan() {
        return pointsPerYuan;
    }

    public void setPointsPerYuan(BigDecimal pointsPerYuan) {
        this.pointsPerYuan = pointsPerYuan;
    }

    public String getOptimizeModel() {
        return optimizeModel;
    }

    public void setOptimizeModel(String optimizeModel) {
        this.optimizeModel = optimizeModel;
    }

    public BigDecimal getOptimizeInputPointsPerMillion() {
        return optimizeInputPointsPerMillion;
    }

    public void setOptimizeInputPointsPerMillion(BigDecimal optimizeInputPointsPerMillion) {
        this.optimizeInputPointsPerMillion = optimizeInputPointsPerMillion;
    }

    public BigDecimal getOptimizeOutputPointsPerMillion() {
        return optimizeOutputPointsPerMillion;
    }

    public void setOptimizeOutputPointsPerMillion(BigDecimal optimizeOutputPointsPerMillion) {
        this.optimizeOutputPointsPerMillion = optimizeOutputPointsPerMillion;
    }

    public Map<String, BigDecimal> getImageCost() {
        return imageCost;
    }

    public void setImageCost(Map<String, BigDecimal> imageCost) {
        this.imageCost = imageCost;
    }

    public Map<String, BigDecimal> getVideoPerSecond() {
        return videoPerSecond;
    }

    public void setVideoPerSecond(Map<String, BigDecimal> videoPerSecond) {
        this.videoPerSecond = videoPerSecond;
    }

    public BigDecimal getDefaultImageCost() {
        return defaultImageCost;
    }

    public void setDefaultImageCost(BigDecimal defaultImageCost) {
        this.defaultImageCost = defaultImageCost;
    }

    public BigDecimal getDefaultVideoPerSecond() {
        return defaultVideoPerSecond;
    }

    public void setDefaultVideoPerSecond(BigDecimal defaultVideoPerSecond) {
        this.defaultVideoPerSecond = defaultVideoPerSecond;
    }
}
