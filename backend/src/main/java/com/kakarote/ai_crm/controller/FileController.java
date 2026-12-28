package com.kakarote.ai_crm.controller;

import cn.hutool.core.io.FileUtil;
import cn.hutool.core.util.IdUtil;
import com.kakarote.ai_crm.common.exception.BusinessException;
import com.kakarote.ai_crm.common.result.Result;
import com.kakarote.ai_crm.common.result.SystemCodeEnum;
import com.kakarote.ai_crm.common.tenant.TenantContextHolder;
import com.kakarote.ai_crm.entity.BO.PresignedUploadBO;
import com.kakarote.ai_crm.entity.VO.PresignedUploadVO;
import com.kakarote.ai_crm.service.FileStorageService;
import com.kakarote.ai_crm.service.TenantFileService;
import com.kakarote.ai_crm.utils.UserUtil;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import java.time.Duration;
import java.time.LocalDate;
import java.util.Map;

/** Upload grants keep the frontend flow while enforcing actual byte quotas on the server. */
@RestController @RequestMapping("/file") @RequiredArgsConstructor
public class FileController {
    private final FileStorageService storage;
    private final TenantFileService files;
    private final StringRedisTemplate redis;

    @PostMapping("/presigned-upload")
    public Result<PresignedUploadVO> prepare(@Valid @RequestBody PresignedUploadBO bo) {
        String prefix = bo.getPrefix() == null || bo.getPrefix().isBlank() ? LocalDate.now().toString() : bo.getPrefix();
        String ext = FileUtil.extName(bo.getFileName());
        if (ext != null && !ext.isEmpty() && !ext.matches("[a-zA-Z0-9]{1,16}")) {
            throw new BusinessException(SystemCodeEnum.SYSTEM_NO_VALID, "文件扩展名无效");
        }
        String key = files.writeKey(prefix + "/" + IdUtil.fastSimpleUUID() + (ext == null || ext.isEmpty() ? "" : "." + ext));
        files.reserve(key, 0);
        String grant = IdUtil.fastSimpleUUID();
        redis.opsForValue().set("tenant:upload:" + grant,
                TenantContextHolder.requireTenantId() + "|" + UserUtil.getUserId() + "|" + key, Duration.ofMinutes(10));
        PresignedUploadVO result = new PresignedUploadVO();
        result.setUploadUrl("crm-upload:" + grant);
        result.setMethod("POST");
        result.setBucket("");
        result.setObjectKey(key);
        result.setExpiry(600);
        result.setAccessUrl(storage.getUrl(key));
        return Result.ok(result);
    }

    @PostMapping("/upload/{grant}")
    public Result<String> upload(@PathVariable String grant, @RequestPart("file") MultipartFile file) {
        String value = redis.opsForValue().getAndDelete("tenant:upload:" + grant);
        if (value == null) throw new BusinessException(SystemCodeEnum.SYSTEM_NO_VALID, "上传凭证已过期，请重试");
        String[] parts = value.split("\\|", 3);
        if (parts.length != 3 || !parts[0].equals(TenantContextHolder.requireTenantId().toString())
                || !parts[1].equals(UserUtil.getUserId().toString())) {
            throw new BusinessException(SystemCodeEnum.SYSTEM_NO_AUTH);
        }
        return Result.ok(storage.upload(file, parts[2]));
    }

    @GetMapping("/storage-info")
    public Result<Map<String, Object>> info() {
        return Result.ok(Map.of("enabled", true, "storageType", storage.getStorageType(), "supportPresignedUpload", true));
    }
}
