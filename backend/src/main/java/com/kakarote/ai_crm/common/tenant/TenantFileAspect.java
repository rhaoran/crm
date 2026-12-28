package com.kakarote.ai_crm.common.tenant;

import com.kakarote.ai_crm.service.TenantFileService;
import lombok.RequiredArgsConstructor;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.springframework.stereotype.Component;
import org.springframework.web.multipart.MultipartFile;

@Aspect @Component @RequiredArgsConstructor
public class TenantFileAspect {
    private final TenantFileService files;

    @Around("execution(* com.kakarote.ai_crm.service.FileStorageService+.*(..))")
    public Object scope(ProceedingJoinPoint joinPoint) throws Throwable {
        String method = joinPoint.getSignature().getName();
        if (method.equals("getStorageType")) return joinPoint.proceed();
        Object[] args = joinPoint.getArgs().clone();
        boolean upload = method.equals("upload");
        if (upload) {
            int pathIndex = args[0] instanceof MultipartFile ? 1 : 2;
            long size = args[0] instanceof MultipartFile file ? file.getSize() : ((Number) args[1]).longValue();
            String key = files.writeKey((String) args[pathIndex]);
            args[pathIndex] = key;
            files.reserve(key, size);
            try { return joinPoint.proceed(args); }
            catch (Throwable e) { files.release(key); throw e; }
        }
        if (method.equals("getPresignedUploadUrl")) {
            throw new com.kakarote.ai_crm.common.exception.BusinessException(
                    com.kakarote.ai_crm.common.result.SystemCodeEnum.SYSTEM_NO_VALID, "请通过企业文件上传接口上传");
        }
        String key = method.equals("delete") ? files.ownedKey((String) args[0]) : files.readKey((String) args[0]);
        args[0] = key;
        Object result = joinPoint.proceed(args);
        if (method.equals("delete")) files.release(key);
        return result;
    }
}
