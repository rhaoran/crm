package com.kakarote.ai_crm.service.impl;

import cn.hutool.core.util.StrUtil;
import com.kakarote.ai_crm.common.exception.BusinessException;
import com.kakarote.ai_crm.common.result.SystemCodeEnum;
import com.kakarote.ai_crm.service.FileStorageService;
import io.minio.BucketExistsArgs;
import io.minio.GetObjectArgs;
import io.minio.GetPresignedObjectUrlArgs;
import io.minio.MakeBucketArgs;
import io.minio.MinioClient;
import io.minio.PutObjectArgs;
import io.minio.RemoveObjectArgs;
import io.minio.http.Method;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;

@Slf4j
public class S3FileStorageService implements FileStorageService {

    public record BucketConfig(String storageType, String name, int presignedExpiry,
                               boolean autoCreate, String endpoint, String publicEndpoint) {}

    private final MinioClient client;
    private final BucketConfig bucket;
    private final Object bucketLock = new Object();
    private volatile boolean bucketInitialized;

    public S3FileStorageService(MinioClient client, BucketConfig bucket) {
        this.client = client;
        this.bucket = bucket;
    }

    private void ensureBucketExists() {
        if (!bucket.autoCreate() || bucketInitialized) {
            return;
        }
        synchronized (bucketLock) {
            if (bucketInitialized) {
                return;
            }
            try {
                if (!client.bucketExists(BucketExistsArgs.builder().bucket(bucket.name()).build())) {
                    client.makeBucket(MakeBucketArgs.builder().bucket(bucket.name()).build());
                    log.info("S3 bucket created: {}", bucket.name());
                }
                bucketInitialized = true;
            } catch (Exception e) {
                log.error("S3 bucket initialization failed: bucket={}", bucket.name(), e);
                throw new BusinessException(SystemCodeEnum.SYSTEM_ERROR, "文件存储服务不可用，请稍后重试");
            }
        }
    }

    @Override
    public String upload(MultipartFile file, String path) {
        try {
            return upload(file.getInputStream(), file.getSize(), path, file.getContentType());
        } catch (IOException e) {
            log.error("Could not open upload stream: path={}", path, e);
            throw new BusinessException(SystemCodeEnum.SYSTEM_ERROR, "文件上传失败");
        }
    }

    @Override
    public String upload(InputStream inputStream, long size, String path, String contentType) {
        try (InputStream stream = inputStream) {
            ensureBucketExists();
            client.putObject(PutObjectArgs.builder()
                    .bucket(bucket.name())
                    .object(path)
                    .stream(stream, size, -1)
                    .contentType(StrUtil.blankToDefault(contentType, "application/octet-stream"))
                    .build());
            return path;
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            log.error("S3 upload failed: provider={}, path={}", bucket.storageType(), path, e);
            throw new BusinessException(SystemCodeEnum.SYSTEM_ERROR, "文件上传失败");
        }
    }

    @Override
    public void delete(String path) {
        ensureBucketExists();
        try {
            client.removeObject(RemoveObjectArgs.builder().bucket(bucket.name()).object(path).build());
        } catch (Exception e) {
            log.error("S3 delete failed: provider={}, path={}", bucket.storageType(), path, e);
            throw new BusinessException(SystemCodeEnum.SYSTEM_ERROR, "文件删除失败");
        }
    }

    @Override
    public String getUrl(String path) {
        ensureBucketExists();
        try {
            return presign(Method.GET, path, bucket.presignedExpiry());
        } catch (Exception e) {
            log.error("S3 download signing failed: provider={}, path={}", bucket.storageType(), path, e);
            throw new BusinessException(SystemCodeEnum.SYSTEM_ERROR, "获取文件链接失败");
        }
    }

    @Override
    public InputStream getFileStream(String path) {
        ensureBucketExists();
        try {
            return client.getObject(GetObjectArgs.builder().bucket(bucket.name()).object(path).build());
        } catch (Exception e) {
            log.error("S3 download failed: provider={}, path={}", bucket.storageType(), path, e);
            throw new BusinessException(SystemCodeEnum.SYSTEM_ERROR, "文件下载失败");
        }
    }

    @Override
    public InputStream getFileRangeStream(String path, long offset, long length) {
        if (offset < 0 || length < 0) {
            throw new BusinessException(SystemCodeEnum.SYSTEM_NO_VALID, "文件范围无效");
        }
        ensureBucketExists();
        try {
            return client.getObject(GetObjectArgs.builder()
                    .bucket(bucket.name())
                    .object(path)
                    .offset(offset)
                    .length(length)
                    .build());
        } catch (Exception e) {
            log.error("S3 range download failed: provider={}, path={}, offset={}, length={}",
                    bucket.storageType(), path, offset, length, e);
            throw new BusinessException(SystemCodeEnum.SYSTEM_ERROR, "文件范围读取失败");
        }
    }

    @Override
    public String getLocalPath(String path) {
        return null;
    }

    @Override
    public String getStorageType() {
        return bucket.storageType();
    }

    @Override
    public PresignedUploadInfo getPresignedUploadUrl(String path, String contentType, int expiry) {
        ensureBucketExists();
        try {
            return new PresignedUploadInfo(presign(Method.PUT, path, expiry), "PUT", bucket.name(), path, expiry);
        } catch (Exception e) {
            log.error("S3 upload signing failed: provider={}, path={}", bucket.storageType(), path, e);
            throw new BusinessException(SystemCodeEnum.SYSTEM_ERROR, "生成上传签名失败");
        }
    }

    private String presign(Method method, String path, int expiry) throws Exception {
        String url = client.getPresignedObjectUrl(GetPresignedObjectUrlArgs.builder()
                .method(method)
                .bucket(bucket.name())
                .object(path)
                .expiry(expiry)
                .build());
        return toPublicUrl(url);
    }

    private String toPublicUrl(String internalUrl) {
        if (StrUtil.isBlank(bucket.publicEndpoint())) {
            return internalUrl;
        }
        String internalEndpoint = stripTrailingSlash(bucket.endpoint());
        if (internalEndpoint.isEmpty() || !internalUrl.startsWith(internalEndpoint + "/")) {
            return internalUrl;
        }
        return stripTrailingSlash(bucket.publicEndpoint()) + internalUrl.substring(internalEndpoint.length());
    }

    private String stripTrailingSlash(String endpoint) {
        return StrUtil.trimToEmpty(endpoint).replaceFirst("/+$", "");
    }
}
