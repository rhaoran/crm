package com.kakarote.ai_crm.service;

import cn.hutool.core.util.IdUtil;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.kakarote.ai_crm.common.BasePage;
import com.kakarote.ai_crm.common.exception.BusinessException;
import com.kakarote.ai_crm.common.result.SystemCodeEnum;
import com.kakarote.ai_crm.common.tenant.TenantContextHolder;
import com.kakarote.ai_crm.entity.BO.EnterpriseConfigUpdateBO;
import com.kakarote.ai_crm.entity.BO.TenantCreateBO;
import com.kakarote.ai_crm.entity.BO.TenantQueryBO;
import com.kakarote.ai_crm.entity.BO.TenantUpdateBO;
import com.kakarote.ai_crm.entity.PO.*;
import com.kakarote.ai_crm.mapper.*;
import com.kakarote.ai_crm.utils.UserUtil;
import lombok.RequiredArgsConstructor;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.time.LocalDateTime;
import java.util.Date;
import java.util.List;
import java.util.Objects;

/** Tenant administration is intentionally separate from all tenant RBAC permissions. */
@Service
@RequiredArgsConstructor
public class SaasTenantService {
    private final CrmTenantMapper tenantMapper;
    private final SaasPlanMapper planMapper;
    private final SaasAdminAuditMapper auditMapper;
    private final ManageUserMapper userMapper;
    private final ManagerDeptMapper deptMapper;
    private final ManagerRoleMapper roleMapper;
    private final ManagerUserRoleMapper userRoleMapper;
    private final ManagerRoleMenuMapper roleMenuMapper;
    private final ManagerMenuMapper menuMapper;
    private final SystemConfigMapper configMapper;
    private final AiAgentMapper agentMapper;
    private final PasswordEncoder passwordEncoder;

    @org.springframework.beans.factory.annotation.Autowired
    @org.springframework.context.annotation.Lazy
    private ICustomFieldService customFieldService;

    @org.springframework.beans.factory.annotation.Autowired
    @org.springframework.context.annotation.Lazy
    private ISystemConfigService systemConfigService;

    public void assertPlatformAdmin() {
        ManagerUser user = userMapper.selectById(UserUtil.getUserId());
        if (user == null || !Boolean.TRUE.equals(user.getPlatformAdmin())) {
            throw new BusinessException(SystemCodeEnum.SYSTEM_NO_AUTH, "仅平台管理员可以管理企业");
        }
    }

    public List<CrmTenant> list() {
        assertPlatformAdmin();
        return tenantMapper.selectList(new LambdaQueryWrapper<CrmTenant>().orderByDesc(CrmTenant::getCreateTime).last("LIMIT 200"));
    }

    public BasePage<CrmTenant> page(TenantQueryBO query) {
        assertPlatformAdmin();
        if (query.getPage() < 1 || query.getLimit() < 1) {
            throw new BusinessException(SystemCodeEnum.SYSTEM_NO_VALID, "分页参数无效");
        }
        var wrapper = new LambdaQueryWrapper<CrmTenant>();
        if (query.getKeyword() != null && !query.getKeyword().isBlank()) {
            String keyword = query.getKeyword().trim().replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
            wrapper.apply("(name ILIKE {0} OR tenant_code ILIKE {0})", "%" + keyword + "%");
        }
        LocalDateTime now = LocalDateTime.now();
        if ("suspended".equals(query.getStatus())) {
            wrapper.eq(CrmTenant::getStatus, "suspended");
        } else if ("expired".equals(query.getStatus())) {
            wrapper.eq(CrmTenant::getStatus, "active").le(CrmTenant::getExpiresAt, now);
        } else if ("active".equals(query.getStatus())) {
            wrapper.eq(CrmTenant::getStatus, "active")
                    .and(w -> w.isNull(CrmTenant::getExpiresAt).or().gt(CrmTenant::getExpiresAt, now));
        }
        wrapper.orderByDesc(CrmTenant::getCreateTime).orderByDesc(CrmTenant::getTenantId);
        return tenantMapper.selectPage(query.parse(), wrapper);
    }

    public List<SaasPlan> plans() { return planMapper.selectList(null); }

    @Transactional(rollbackFor = Exception.class)
    public CrmTenant create(TenantCreateBO bo) {
        assertPlatformAdmin();
        if (tenantMapper.selectCount(new LambdaQueryWrapper<CrmTenant>().eq(CrmTenant::getTenantCode, bo.getTenantCode())) > 0) {
            throw new BusinessException(SystemCodeEnum.SYSTEM_NO_VALID, "企业编码已存在");
        }
        validateExpiry(bo.getExpiresAt());
        CrmTenant tenant = new CrmTenant();
        tenant.setTenantId(IdUtil.getSnowflakeNextId());
        tenant.setTenantCode(bo.getTenantCode());
        tenant.setName(bo.getName().trim());
        tenant.setStatus("active");
        tenant.setOwnerUserId(IdUtil.getSnowflakeNextId());
        applyPlan(tenant, bo.getPlanCode(), bo.getSeatLimit(), bo.getStorageLimitBytes());
        tenant.setExpiresAt(bo.getExpiresAt());
        tenant.setCreateTime(LocalDateTime.now());
        tenant.setUpdateTime(tenant.getCreateTime());
        tenantMapper.insert(tenant);

        try (var ignored = TenantContextHolder.use(tenant.getTenantId(), tenant.getOwnerUserId())) {
            ManagerDept dept = new ManagerDept();
            dept.setDeptId(IdUtil.getSnowflakeNextId());
            dept.setDeptName(tenant.getName());
            dept.setParentId(0L);
            dept.setSortOrder(0);
            deptMapper.insert(dept);

            ManagerUser owner = new ManagerUser();
            owner.setUserId(tenant.getOwnerUserId());
            owner.setUsername(bo.getAdminUsername().trim());
            owner.setRealname(bo.getAdminName().trim());
            owner.setPassword(passwordEncoder.encode(bo.getAdminPassword()));
            owner.setDeptId(dept.getDeptId());
            owner.setStatus(1);
            owner.setEmployeeStatus("active");
            owner.setPlatformAdmin(false);
            owner.setCreateTime(new Date());
            userMapper.insert(owner);

            ManagerRole role = new ManagerRole();
            role.setRoleId(IdUtil.getSnowflakeNextId());
            role.setRoleName("企业管理员");
            role.setRealm("super_admin");
            role.setDataType(5);
            role.setCreateUserId(owner.getUserId());
            role.setCreateTime(LocalDateTime.now());
            roleMapper.insert(role);
            ManagerUserRole assignment = new ManagerUserRole();
            assignment.setUserId(owner.getUserId());
            assignment.setRoleId(role.getRoleId());
            assignment.setCreateUserId(owner.getUserId());
            assignment.setCreateTime(LocalDateTime.now());
            userRoleMapper.insert(assignment);
            for (ManagerMenu menu : menuMapper.selectList(null)) {
                ManagerRoleMenu grant = new ManagerRoleMenu();
                grant.setRoleId(role.getRoleId());
                grant.setMenuId(menu.getMenuId());
                grant.setDataScope(5);
                grant.setCreateUserId(owner.getUserId());
                roleMenuMapper.insert(grant);
            }

            putConfig("enterprise_name", tenant.getName(), "enterprise");
            putConfig("ai_mode", "custom", "ai");
            putConfig("ai_provider", "dashscope", "ai");
            putConfig("ai_api_key", "", "ai");
            putConfig("ai_model", "qwen3.6-plus", "ai");
            putConfig("weknora_enabled", "false", "weknora");

            AiAgent agent = new AiAgent();
            agent.setLabel("企业 AI 助手");
            agent.setIconName("smart_toy");
            agent.setPrompt("你是企业 CRM 助手。根据当前用户有权访问的信息协助管理客户、任务和知识。");
            agent.setEnabled(1);
            agent.setSortOrder(0);
            agent.setCategory("default");
            agent.setCreateUserId(owner.getUserId());
            agent.setUpdateUserId(owner.getUserId());
            agentMapper.insert(agent);
            var previousAuthentication = org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();
            var ownerLogin = new com.kakarote.ai_crm.entity.BO.LoginUser();
            ownerLogin.setUser(owner);
            try {
                org.springframework.security.core.context.SecurityContextHolder.getContext().setAuthentication(
                        new org.springframework.security.authentication.UsernamePasswordAuthenticationToken(ownerLogin, null, java.util.List.of()));
                for (String entity : List.of("customer", "contact", "relation", "product", "candidate")) {
                    customFieldService.initializeSystemFields(entity);
                }
            } finally {
                org.springframework.security.core.context.SecurityContextHolder.getContext().setAuthentication(previousAuthentication);
            }
        }
        audit(tenant.getTenantId(), "CREATE", tenant.getTenantCode());
        return tenant;
    }

    @Transactional(rollbackFor = Exception.class)
    public CrmTenant update(Long tenantId, TenantUpdateBO bo) {
        assertPlatformAdmin();
        CrmTenant tenant = tenantMapper.lockById(tenantId);
        if (tenant == null) throw new BusinessException(SystemCodeEnum.SYSTEM_NO_VALID, "企业不存在");
        boolean current = tenantId.equals(TenantContextHolder.requireTenantId());
        if (current && !"active".equals(bo.getStatus())) {
            throw new BusinessException(SystemCodeEnum.SYSTEM_NO_VALID, "不能停用平台管理员当前所在企业");
        }
        // An expired tenant can still be edited without renewing it.
        boolean resuming = "suspended".equals(tenant.getStatus()) && "active".equals(bo.getStatus());
        LocalDateTime previousExpiry = tenant.getExpiresAt() == null ? null : tenant.getExpiresAt().withNano(0);
        if (current || resuming || !Objects.equals(previousExpiry, bo.getExpiresAt())) {
            validateExpiry(bo.getExpiresAt());
        }
        boolean renamed = !tenant.getName().equals(bo.getName().trim());
        tenant.setName(bo.getName().trim());
        tenant.setStatus(bo.getStatus());
        applyPlan(tenant, bo.getPlanCode(), bo.getSeatLimit(), bo.getStorageLimitBytes());
        tenant.setExpiresAt(bo.getExpiresAt());
        tenant.setUpdateTime(LocalDateTime.now());
        tenantMapper.updateById(tenant);
        if (renamed) {
            try (var scope = TenantContextHolder.use(tenantId, tenant.getOwnerUserId())) {
                var config = new EnterpriseConfigUpdateBO();
                config.setName(tenant.getName());
                systemConfigService.updateEnterpriseConfig(config);
            }
        }
        audit(tenantId, "UPDATE", "status=" + tenant.getStatus() + ", plan=" + tenant.getPlanCode());
        return tenant;
    }

    private void validateExpiry(LocalDateTime expiresAt) {
        if (expiresAt != null && !expiresAt.isAfter(LocalDateTime.now())) {
            throw new BusinessException(SystemCodeEnum.SYSTEM_NO_VALID, "到期时间必须晚于当前时间，留空则长期有效");
        }
    }

    private void applyPlan(CrmTenant tenant, String code, Integer seatLimit, Long storageLimitBytes) {
        SaasPlan plan = planMapper.selectById(code);
        if (plan == null) throw new BusinessException(SystemCodeEnum.SYSTEM_NO_VALID, "套餐不存在");
        tenant.setPlanCode(plan.getPlanCode());
        tenant.setSeatLimit(seatLimit == null ? plan.getSeatLimit() : seatLimit);
        tenant.setStorageLimitBytes(storageLimitBytes == null ? plan.getStorageLimitBytes() : storageLimitBytes);
    }

    private void putConfig(String key, String value, String type) {
        SystemConfig config = new SystemConfig();
        config.setConfigKey(key);
        config.setConfigValue(value);
        config.setConfigType(type);
        configMapper.insert(config);
    }

    private void audit(Long tenantId, String action, String detail) {
        SaasAdminAudit audit = new SaasAdminAudit();
        audit.setOperatorId(UserUtil.getUserId());
        audit.setOperatorTenantId(TenantContextHolder.requireTenantId());
        audit.setTargetTenantId(tenantId);
        audit.setAction(action);
        audit.setDetail(detail);
        audit.setCreateTime(LocalDateTime.now());
        auditMapper.insert(audit);
    }
}
