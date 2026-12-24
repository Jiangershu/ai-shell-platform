package com.example.aishell.storage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.aishell.config.StorageProperties;
import org.junit.jupiter.api.Test;

class S3CompatibleArtifactStorageTest {

    private StorageProperties properties(String endpoint, String region) {
        StorageProperties properties = new StorageProperties();
        properties.setProvider("s3");
        properties.setLocalDir("./target/test-storage");
        StorageProperties.S3 s3 = properties.getS3();
        s3.setEndpoint(endpoint);
        s3.setRegion(region);
        s3.setBucket("test-bucket");
        s3.setAccessKey("ak");
        s3.setSecretKey("sk");
        return properties;
    }

    @Test
    void supportsPathStyleProvidersLikeTosAndMinio() {
        StorageProperties properties = properties("https://tos-cn-beijing.volces.com", "cn-beijing");
        assertThat(new S3CompatibleArtifactStorage(properties).provider()).isEqualTo("s3");
    }

    @Test
    void failsFastWhenS3ConfigurationIsIncomplete() {
        StorageProperties properties = properties("", "cn-beijing");
        assertThatThrownBy(() -> new S3CompatibleArtifactStorage(properties))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("endpoint/bucket/access-key/secret-key");
    }
}
