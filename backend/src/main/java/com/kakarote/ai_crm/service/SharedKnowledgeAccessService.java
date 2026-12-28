package com.kakarote.ai_crm.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.kakarote.ai_crm.common.exception.BusinessException;
import com.kakarote.ai_crm.common.result.SystemCodeEnum;
import com.kakarote.ai_crm.common.tenant.TenantContextHolder;
import com.kakarote.ai_crm.entity.PO.CrmTenant;
import com.kakarote.ai_crm.mapper.CrmTenantMapper;
import com.kakarote.ai_crm.mapper.ManageUserMapper;
import com.kakarote.ai_crm.mapper.ManagerRoleMapper;
import com.kakarote.ai_crm.utils.UserUtil;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.Objects;

@Service
@RequiredArgsConstructor
public class SharedKnowledgeAccessService {
    private final CrmTenantMapper tenantMapper;
    private final ManageUserMapper userMapper;
    private final ManagerRoleMapper roleMapper;

    public CrmTenant defaultTenant() {
        return tenantMapper.selectOne(new LambdaQueryWrapper<CrmTenant>().eq(CrmTenant::getTenantCode, "default"));
    }

    public boolean canManage() {
        return canManage(UserUtil.getUserIdOrNull());
    }

    public boolean canManage(Long userId) {
        Long tenantId = TenantContextHolder.getTenantIdOrNull();
        if (userId == null || tenantId == null) return false;
        CrmTenant tenant = tenantMapper.selectById(tenantId);
        if (tenant == null || !"default".equals(tenant.getTenantCode())) return false;
        var user = userMapper.selectById(userId);
        return user != null && Integer.valueOf(1).equals(user.getStatus())
                && Objects.equals(user.getTenantId(), tenantId)
                && (Objects.equals(tenant.getOwnerUserId(), userId)
                    || Boolean.TRUE.equals(user.getPlatformAdmin())
                    || roleMapper.isAdministrator(userId));
    }

    public void requireManager() {
        if (!canManage()) {
            throw new BusinessException(SystemCodeEnum.SYSTEM_NO_AUTH, "仅 default 租户的管理员可以维护共享知识库");
        }
    }
}
