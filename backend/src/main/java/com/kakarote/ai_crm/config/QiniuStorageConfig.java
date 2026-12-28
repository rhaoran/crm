package com.kakarote.ai_crm.config;

import com.kakarote.ai_crm.service.impl.S3FileStorageService;
import io.minio.MinioClient;
import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.util.Assert;
import org.springframework.util.StringUtils;

import java.net.URI;

@Getter
@Setter
@Configuration(proxyBeanMethods = false)
@ConfigurationProperties(prefix = "qiniu")
@ConditionalOnProperty(name = "qiniu.enabled", havingValue = "true")
public class QiniuStorageConfig {

    private String region;
    private String endpoint;
    private String bucket;
    private String accessKey;
    private String secretKey;
    private int presignedExpiry = 3600;

    @Bean
    public S3FileStorageService qiniuFileStorageService() {
        Assert.isTrue(region != null && region.matches("[a-z0-9]+(?:-[a-z0-9]+)+"),
                "qiniu.region must be the Kodo S3 region ID");
        Assert.hasText(bucket, "qiniu.bucket must be the Kodo S3 bucket name");
        Assert.hasText(accessKey, "qiniu.access-key is required");
        Assert.hasText(secretKey, "qiniu.secret-key is required");
        Assert.isTrue(presignedExpiry > 0 && presignedExpiry <= 604800,
                "qiniu.presigned-expiry must be between 1 and 604800 seconds");

        String s3Endpoint = StringUtils.hasText(endpoint)
                ? endpoint : "https://s3." + region + ".qiniucs.com";
        URI uri = URI.create(s3Endpoint);
        Assert.isTrue("https".equalsIgnoreCase(uri.getScheme()) && uri.getHost() != null,
                "qiniu.endpoint must be an HTTPS S3 endpoint");

        MinioClient client = MinioClient.builder()
                .endpoint(s3Endpoint)
                .region(region)
                .credentials(accessKey, secretKey)
                .build();
        client.disableVirtualStyleEndpoint();

        return new S3FileStorageService(client, new S3FileStorageService.BucketConfig(
                "qiniu", bucket, presignedExpiry, false, s3Endpoint, null));
    }
}
