package com.kakarote.ai_crm.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.kakarote.ai_crm.common.exception.BusinessException;
import com.kakarote.ai_crm.common.result.SystemCodeEnum;
import com.kakarote.ai_crm.common.tenant.TenantContextHolder;
import com.kakarote.ai_crm.entity.PO.TenantFileObject;
import com.kakarote.ai_crm.mapper.CrmTenantMapper;
import com.kakarote.ai_crm.mapper.TenantFileObjectMapper;
import com.kakarote.ai_crm.utils.UserUtil;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.function.Supplier;

@Service @RequiredArgsConstructor
public class TenantFileService {
    static final String CUSTOMER_CONTRACT_DIRECTORY = "customer-contracts";
    private final ThreadLocal<Boolean> contractAccess = new ThreadLocal<>();
    private final TenantFileObjectMapper mapper;
    private final CrmTenantMapper tenantMapper;

    public String writeKey(String path) {
        validate(path);
        requireContractAccess(path);
        String prefix = "tenants/" + TenantContextHolder.requireTenantId() + "/";
        if (path.startsWith("tenants/")) {
            if (!path.startsWith(prefix)) throw denied();
            return path;
        }
        return prefix + path;
    }

    public String readKey(String path) {
        validate(path);
        requireContractAccess(path);
        TenantContextHolder.requireTenantId();
        String shared = mapper.sharedKnowledgeKey(path);
        if (shared != null) return shared;
        return ownedKey(path);
    }

    public String ownedKey(String path) {
        validate(path);
        requireContractAccess(path);
        // Explicit registry entries preserve access to legacy paths for their owning tenant.
        if (find(path) != null) return path;
        String scoped = writeKey(path);
        if (find(scoped) == null) throw denied();
        return scoped;
    }

    <T> T withCustomerContractAccess(Supplier<T> operation) {
        contractAccess.set(true);
        try {
            return operation.get();
        } finally {
            contractAccess.remove();
        }
    }

    private void requireContractAccess(String path) {
        String[] parts = Arrays.stream(path.split("/"))
                .filter(part -> !part.isEmpty() && !part.equals("."))
                .toArray(String[]::new);
        int directory = parts.length > 2 && parts[0].equals("tenants") ? 2 : 0;
        if (parts.length > directory && CUSTOMER_CONTRACT_DIRECTORY.equalsIgnoreCase(parts[directory])
                && !Boolean.TRUE.equals(contractAccess.get())) {
            throw denied();
        }
    }

    @Transactional(rollbackFor = Exception.class)
    public void reserve(String key, long size) {
        if (size < 0) throw new BusinessException(SystemCodeEnum.SYSTEM_NO_VALID, "文件大小无效");
        var tenant = tenantMapper.lockById(TenantContextHolder.requireTenantId());
        TenantFileObject existing = find(key);
        long previous = existing == null ? 0 : existing.getFileSize();
        if (previous > 0) throw new BusinessException(SystemCodeEnum.SYSTEM_NO_VALID, "文件已上传，请重新选择上传位置");
        long used = mapper.usedBytes();
        if (size > tenant.getStorageLimitBytes() - used + previous) {
            throw new BusinessException(SystemCodeEnum.SYSTEM_NO_VALID, "企业存储额度不足");
        }
        if (existing == null) {
            existing = new TenantFileObject();
            existing.setObjectKey(key);
            existing.setFileSize(size);
            existing.setCreateUserId(UserUtil.getUserIdOrNull());
            existing.setCreateTime(LocalDateTime.now());
            mapper.insert(existing);
        } else {
            existing.setFileSize(size);
            mapper.updateById(existing);
        }
    }

    @Transactional(rollbackFor = Exception.class)
    public void release(String key) {
        tenantMapper.lockById(TenantContextHolder.requireTenantId());
        mapper.delete(new LambdaQueryWrapper<TenantFileObject>().eq(TenantFileObject::getObjectKey, key));
    }
    private TenantFileObject find(String key) {
        return mapper.selectOne(new LambdaQueryWrapper<TenantFileObject>().eq(TenantFileObject::getObjectKey, key));
    }
    private void validate(String path) {
        if (path == null || path.isBlank() || path.startsWith("/") || path.contains("\\")
                || path.contains(":") || path.contains("\u0000")
                || java.util.Arrays.asList(path.split("/")).contains("..")) throw denied();
    }
    private BusinessException denied() { return new BusinessException(SystemCodeEnum.SYSTEM_NO_AUTH, "无权访问该企业文件"); }
}
