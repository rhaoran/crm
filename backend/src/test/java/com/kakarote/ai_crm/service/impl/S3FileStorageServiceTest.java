package com.kakarote.ai_crm.service.impl;

import com.kakarote.ai_crm.config.MinioConfig;
import com.kakarote.ai_crm.config.QiniuStorageConfig;
import com.kakarote.ai_crm.service.FileStorageService;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.context.ConfigurationPropertiesAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.test.util.ReflectionTestUtils;

import java.net.URI;

import static org.assertj.core.api.Assertions.assertThat;

class S3FileStorageServiceTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(ConfigurationPropertiesAutoConfiguration.class))
            .withUserConfiguration(QiniuStorageConfig.class, MinioConfig.class, LocalFileStorageService.class);

    @Test
    void publicEndpointCanBeRelativeAndKeepsSignedObjectPathStable() {
        S3FileStorageService service = new S3FileStorageService(null, new S3FileStorageService.BucketConfig(
                "minio", "ai-crm", 3600, true, "http://minio:9000", "/s3/"));

        String publicUrl = ReflectionTestUtils.invokeMethod(
                service,
                "toPublicUrl",
                "http://minio:9000/ai-crm/chat/test.png?X-Amz-Signature=abc"
        );

        assertThat(publicUrl).isEqualTo("/s3/ai-crm/chat/test.png?X-Amz-Signature=abc");
    }

    @Test
    void qiniuTakesPrecedenceAndSignsForTheConfiguredRegion() {
        contextRunner.withPropertyValues(
                "minio.enabled=true",
                "qiniu.enabled=true",
                "qiniu.region=cn-south-1",
                "qiniu.bucket=crm-testing",
                "qiniu.access-key=test-access",
                "qiniu.secret-key=test-secret"
        ).run(context -> {
            assertThat(context).hasSingleBean(FileStorageService.class);
            FileStorageService storage = context.getBean(FileStorageService.class);
            assertThat(storage.getStorageType()).isEqualTo("qiniu");

            URI url = URI.create(storage.getUrl("tenants/1/chat/测试 file.txt"));
            assertThat(url.getHost()).isEqualTo("s3.cn-south-1.qiniucs.com");
            assertThat(url.getPath()).isEqualTo("/crm-testing/tenants/1/chat/测试 file.txt");
            assertThat(url.getQuery()).contains("/cn-south-1/s3/aws4_request", "X-Amz-Signature=");
        });
    }

    @Test
    void legacyStorageSelectionStillWorksWhenQiniuIsDisabled() {
        contextRunner.run(context -> {
            assertThat(context).hasSingleBean(FileStorageService.class);
            assertThat(context.getBean(FileStorageService.class).getStorageType()).isEqualTo("local");
        });
        contextRunner.withPropertyValues(
                "minio.enabled=true",
                "minio.endpoint=http://localhost:9000",
                "minio.bucket=crm-testing",
                "minio.access-key=test-access",
                "minio.secret-key=test-secret"
        ).run(context -> {
            assertThat(context).hasSingleBean(FileStorageService.class);
            assertThat(context.getBean(FileStorageService.class).getStorageType()).isEqualTo("minio");
        });
    }
}
