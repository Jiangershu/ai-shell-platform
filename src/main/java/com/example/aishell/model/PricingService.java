package com.example.aishell.model;

import com.example.aishell.common.BusinessException;
import com.example.aishell.config.PricingProperties;
import java.math.BigDecimal;
import java.math.RoundingMode;
import org.springframework.stereotype.Service;

@Service
public class PricingService {

    private final PricingProperties properties;

    public PricingService(PricingProperties properties) {
        this.properties = properties;
    }

    /** 计算任务费用（单价见 app.pricing 配置），图片按张计费，视频/漫剧按秒计费。 */
    public BigDecimal estimate(TaskType taskType, Integer duration) {
        if (taskType == null) {
            throw new BusinessException("任务类型不能为空");
        }
        BigDecimal cost = switch (taskType) {
            case IMAGE -> properties.getImageCost();
            case VIDEO -> properties.getVideoPerSecond().multiply(BigDecimal.valueOf(requireDuration(duration, 2, 120)));
            case COMIC -> properties.getComicPerSecond().multiply(BigDecimal.valueOf(requireDuration(duration, 5, 600)));
        };
        return cost.setScale(4, RoundingMode.HALF_UP);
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
