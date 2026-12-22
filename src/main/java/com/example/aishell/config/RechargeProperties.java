package com.example.aishell.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "app.recharge")
public class RechargeProperties {

    /** mock：内置模拟外部充值接口；http：调用真实外部可复用充值接口。 */
    private String provider = "mock";
    private String secret = "";
    private String notifyUrl = "";
    private String mockPayBaseUrl = "http://localhost:8080";
    private long pendingTimeoutSeconds = 120;
    private Http http = new Http();

    public String getProvider() {
        return provider;
    }

    public void setProvider(String provider) {
        this.provider = provider;
    }

    public String getSecret() {
        return secret;
    }

    public void setSecret(String secret) {
        this.secret = secret;
    }

    public String getNotifyUrl() {
        return notifyUrl;
    }

    public void setNotifyUrl(String notifyUrl) {
        this.notifyUrl = notifyUrl;
    }

    public String getMockPayBaseUrl() {
        return mockPayBaseUrl;
    }

    public void setMockPayBaseUrl(String mockPayBaseUrl) {
        this.mockPayBaseUrl = mockPayBaseUrl;
    }

    public long getPendingTimeoutSeconds() {
        return pendingTimeoutSeconds;
    }

    public void setPendingTimeoutSeconds(long pendingTimeoutSeconds) {
        this.pendingTimeoutSeconds = pendingTimeoutSeconds;
    }

    public Http getHttp() {
        return http;
    }

    public void setHttp(Http http) {
        this.http = http;
    }

    public static class Http {

        private String baseUrl = "";
        private String createPath = "/orders";
        private String queryPath = "/orders/{orderNo}";
        private int timeoutSeconds = 10;

        public String getBaseUrl() {
            return baseUrl;
        }

        public void setBaseUrl(String baseUrl) {
            this.baseUrl = baseUrl;
        }

        public String getCreatePath() {
            return createPath;
        }

        public void setCreatePath(String createPath) {
            this.createPath = createPath;
        }

        public String getQueryPath() {
            return queryPath;
        }

        public void setQueryPath(String queryPath) {
            this.queryPath = queryPath;
        }

        public int getTimeoutSeconds() {
            return timeoutSeconds;
        }

        public void setTimeoutSeconds(int timeoutSeconds) {
            this.timeoutSeconds = timeoutSeconds;
        }
    }
}
