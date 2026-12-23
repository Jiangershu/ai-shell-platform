package com.example.aishell.storage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.ByteArrayInputStream;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.Resource;
import software.amazon.awssdk.core.ResponseInputStream;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;

class S3ObjectResourceTest {

    @Test
    void rangeResourcePassesByteRangeToGetObjectAndReportsRangeLength() throws Exception {
        S3Client s3Client = mock(S3Client.class);
        when(s3Client.getObject(any(GetObjectRequest.class))).thenAnswer(invocation -> {
            GetObjectRequest request = invocation.getArgument(0);
            assertThat(request.range()).isEqualTo("bytes=10-19");
            return new ResponseInputStream<>(GetObjectResponse.builder().build(),
                    new ByteArrayInputStream("0123456789".getBytes()));
        });

        S3ObjectResource full = new S3ObjectResource(s3Client, "bucket", "tasks/1/seg-1.mp4", 100);
        assertThat(full.contentLength()).isEqualTo(100);

        Resource range = full.range(10, 19);
        assertThat(range.contentLength()).isEqualTo(10);
        assertThat(range.getInputStream().readAllBytes()).hasSize(10);
        verify(s3Client).getObject(any(GetObjectRequest.class));
    }
}
