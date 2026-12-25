package com.example.aishell.model;

import com.example.aishell.common.BusinessException;
import com.example.aishell.config.PricingProperties;
import java.math.BigDecimal;
import java.math.RoundingMode;
import org.springframework.stereotype.Service;

/**
 * 积分计价服务：所有金额单位均为积分（1 元 = 100 积分，按火山引擎 Seedance 官方购买比例）。
 * 图像按张计费，视频/漫剧按秒计费，单价按所选模型版本区分。
 */
@Service
public class PricingService {

    private final PricingProperties properties;

    public PricingService(PricingProperties properties) {
        this.properties = properties;
    }

    /** 充值兑换比例：1 元对应多少积分。 */
    public BigDecimal pointsPerYuan() {
        return properties.getPointsPerYuan();
    }

    /** 支付金额（元）换算为到账积分；最小充值 0.01 元对应 1 积分。 */
    public BigDecimal toPoints(BigDecimal yuanAmount) {
        if (yuanAmount == null) {
            return BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        }
        return yuanAmount.multiply(properties.getPointsPerYuan()).setScale(2, RoundingMode.HALF_UP);
    }

    /** AI 优化提示词使用的文本模型。 */
    public String optimizeModel() {
        return properties.getOptimizeModel();
    }

    /** 优化模型输入单价（积分/百万 tokens）。 */
    public BigDecimal optimizeInputPointsPerMillion() {
        return properties.getOptimizeInputPointsPerMillion();
    }

    /** 优化模型输出单价（积分/百万 tokens）。 */
    public BigDecimal optimizeOutputPointsPerMillion() {
        return properties.getOptimizeOutputPointsPerMillion();
    }

    /**
     * 按 kimi-k3.1-pro 实际 token 用量计算 AI 优化提示词消耗的积分。
     * 输入/输出分开计价，折算后不足 0.01 积分按 0.01 积分向上取整，避免零扣费。
     */
    public BigDecimal optimizeCost(long promptTokens, long completionTokens) {
        BigDecimal input = properties.getOptimizeInputPointsPerMillion()
                .multiply(BigDecimal.valueOf(Math.max(0L, promptTokens)));
        BigDecimal output = properties.getOptimizeOutputPointsPerMillion()
                .multiply(BigDecimal.valueOf(Math.max(0L, completionTokens)));
        BigDecimal cost = input.add(output)
                .divide(BigDecimal.valueOf(1_000_000L), 10, RoundingMode.HALF_UP);
        return cost.max(new BigDecimal("0.01")).setScale(2, RoundingMode.CEILING);
    }

    /** 计算任务消耗的积分（未指定模型版本时使用默认单价）。 */
    public BigDecimal estimate(TaskType taskType, Integer duration) {
        return estimate(taskType, null, duration);
    }

    /** 计算指定模型版本任务消耗的积分。 */
    public BigDecimal estimate(TaskType taskType, String modelVersion, Integer duration) {
        if (taskType == null) {
            throw new BusinessException("任务类型不能为空");
        }
        BigDecimal cost = switch (taskType) {
            case IMAGE -> imageCostFor(modelVersion);
            case VIDEO -> videoCostFor(modelVersion, duration, 4, ModelCatalog.maxDurationSeconds(modelVersion));
            case COMIC -> videoCostFor(modelVersion, duration, 5, ModelCatalog.maxDurationSeconds(modelVersion));
        };
        return cost.setScale(2, RoundingMode.HALF_UP);
    }

    private BigDecimal imageCostFor(String modelVersion) {
        if (modelVersion != null && properties.getImageCost() != null) {
            BigDecimal value = properties.getImageCost().get(modelVersion);
            if (value != null) {
                return value;
            }
        }
        return properties.getDefaultImageCost();
    }

    private BigDecimal videoCostFor(String modelVersion, Integer duration, int min, int max) {
        BigDecimal rate = properties.getDefaultVideoPerSecond();
        if (modelVersion != null && properties.getVideoPerSecond() != null) {
            BigDecimal value = properties.getVideoPerSecond().get(modelVersion);
            if (value != null) {
                rate = value;
            }
        }
        return rate.multiply(BigDecimal.valueOf(requireDuration(duration, min, max)));
    }

    private int requireDuration(Integer duration, int min, int max) {
        if (duration == null) {
            throw new BusinessException("请设置生成时长（秒）");
        }
        if (duration < min || duration > max) {
            throw new BusinessException("生成时长需在 " + min + "-" + max + " 秒之间");
        }
        return duration;
    }
}
