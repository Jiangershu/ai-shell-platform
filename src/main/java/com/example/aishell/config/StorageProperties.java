package com.example.aishell.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "app.storage")
public class StorageProperties {

    /** local：本地磁盘存储（开发兜底）；s3：OSS/TOS 等 S3 兼容对象存储（生产默认）。 */
    private String provider = "local";
    private String localDir = "./data/storage";
    /** 产物签名 URL 的对外访问前缀，通常是本服务对外域名。 */
    private String publicBaseUrl = "http://localhost:8080";
    private int maxDownloadMb = 300;
    /** 产物签名 URL 有效期（秒），过期后前端需重新拉取列表换取新链接。 */
    private long signedUrlTtlSeconds = 1800;
    private String signSecret = "aishell-dev-artifact-sign-secret";
    private S3 s3 = new S3();

    public String getProvider() {
        return provider;
    }

    public void setProvider(String provider) {
        this.provider = provider;
    }

    public String getLocalDir() {
        return localDir;
    }

    public void setLocalDir(String localDir) {
        this.localDir = localDir;
    }

    public String getPublicBaseUrl() {
        return publicBaseUrl;
    }

    public void setPublicBaseUrl(String publicBaseUrl) {
        this.publicBaseUrl = publicBaseUrl;
    }

    public int getMaxDownloadMb() {
        return maxDownloadMb;
    }

    public void setMaxDownloadMb(int maxDownloadMb) {
        this.maxDownloadMb = maxDownloadMb;
    }

    public long getSignedUrlTtlSeconds() {
        return signedUrlTtlSeconds;
    }

    public void setSignedUrlTtlSeconds(long signedUrlTtlSeconds) {
        this.signedUrlTtlSeconds = signedUrlTtlSeconds;
    }

    public String getSignSecret() {
        return signSecret;
    }

    public void setSignSecret(String signSecret) {
        this.signSecret = signSecret;
    }

    public S3 getS3() {
        return s3;
    }

    public void setS3(S3 s3) {
        this.s3 = s3;
    }

    public static class S3 {

        private String endpoint = "";
        private String region = "cn-beijing";
        private String bucket = "";
        private String accessKey = "";
        private String secretKey = "";

        public String getEndpoint() {
            return endpoint;
        }

        public void setEndpoint(String endpoint) {
            this.endpoint = endpoint;
        }

        public String getRegion() {
            return region;
        }

        public void setRegion(String region) {
            this.region = region;
        }

        public String getBucket() {
            return bucket;
        }

        public void setBucket(String bucket) {
            this.bucket = bucket;
        }

        public String getAccessKey() {
            return accessKey;
        }

        public void setAccessKey(String accessKey) {
            this.accessKey = accessKey;
        }

        public String getSecretKey() {
            return secretKey;
        }

        public void setSecretKey(String secretKey) {
            this.secretKey = secretKey;
        }
    }
}
