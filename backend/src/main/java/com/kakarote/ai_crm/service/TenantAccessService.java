package com.kakarote.ai_crm.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.kakarote.ai_crm.common.exception.BusinessException;
import com.kakarote.ai_crm.common.result.SystemCodeEnum;
import com.kakarote.ai_crm.common.tenant.TenantContextHolder;
import com.kakarote.ai_crm.entity.BO.LoginUser;
import com.kakarote.ai_crm.entity.PO.CrmTenant;
import com.kakarote.ai_crm.entity.PO.ManagerUser;
import com.kakarote.ai_crm.mapper.CrmTenantMapper;
import com.kakarote.ai_crm.mapper.ManageUserMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import java.util.Locale;

@Service
@RequiredArgsConstructor
public class TenantAccessService {
    private final CrmTenantMapper tenantMapper;
    private final ManageUserMapper userMapper;

    public CrmTenant resolve(String code) {
        if (code == null || code.isBlank()) throw denied("请输入企业编码");
        CrmTenant tenant = tenantMapper.selectOne(new LambdaQueryWrapper<CrmTenant>()
                .eq(CrmTenant::getTenantCode, code.trim().toLowerCase(Locale.ROOT)));
        requireActive(tenant);
        return tenant;
    }

    public CrmTenant requireActive(Long tenantId) {
        CrmTenant tenant = tenantId == null ? null : tenantMapper.selectById(tenantId);
        requireActive(tenant);
        return tenant;
    }

    private void requireActive(CrmTenant tenant) {
        if (tenant == null || !"active".equals(tenant.getStatus()) || tenant.isExpired()) {
            throw denied("企业不存在、已停用或服务已到期");
        }
    }

    public TenantContextHolder.Scope use(CrmTenant tenant) {
        return TenantContextHolder.use(tenant.getTenantId(), tenant.getOwnerUserId());
    }

    /** Re-read membership on every transport authentication so disabled users/tenants lose access. */
    public boolean validateSession(LoginUser login) {
        if (login == null || login.getUser() == null || login.getUser().getTenantId() == null) return false;
        try {
            CrmTenant tenant = requireActive(login.getUser().getTenantId());
            try (var ignored = use(tenant)) {
                ManagerUser user = userMapper.selectById(login.getUser().getUserId());
                if (user == null || !Integer.valueOf(1).equals(user.getStatus())) return false;
                login.setUser(user);
                return true;
            }
        } catch (BusinessException e) { return false; }
    }

    private BusinessException denied(String message) {
        return new BusinessException(SystemCodeEnum.SYSTEM_NOT_LOGIN, message);
    }
}
