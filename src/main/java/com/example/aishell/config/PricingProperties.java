package com.example.aishell.config;

import java.math.BigDecimal;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "app.pricing")
public class PricingProperties {

    private BigDecimal imageCost = new BigDecimal("2.0");
    private BigDecimal videoPerSecond = new BigDecimal("1.0");
    private BigDecimal comicPerSecond = new BigDecimal("1.5");

    public BigDecimal getImageCost() {
        return imageCost;
    }

    public void setImageCost(BigDecimal imageCost) {
        this.imageCost = imageCost;
    }

    public BigDecimal getVideoPerSecond() {
        return videoPerSecond;
    }

    public void setVideoPerSecond(BigDecimal videoPerSecond) {
        this.videoPerSecond = videoPerSecond;
    }

    public BigDecimal getComicPerSecond() {
        return comicPerSecond;
    }

    public void setComicPerSecond(BigDecimal comicPerSecond) {
        this.comicPerSecond = comicPerSecond;
    }
}
