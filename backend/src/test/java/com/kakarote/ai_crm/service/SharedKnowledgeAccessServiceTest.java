package com.kakarote.ai_crm.service;

import com.kakarote.ai_crm.common.exception.BusinessException;
import com.kakarote.ai_crm.common.tenant.TenantContextHolder;
import com.kakarote.ai_crm.entity.PO.CrmTenant;
import com.kakarote.ai_crm.entity.PO.ManagerUser;
import com.kakarote.ai_crm.mapper.CrmTenantMapper;
import com.kakarote.ai_crm.mapper.ManageUserMapper;
import com.kakarote.ai_crm.mapper.ManagerRoleMapper;
import com.kakarote.ai_crm.service.impl.KnowledgeServiceImpl;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class SharedKnowledgeAccessServiceTest {
    private final CrmTenantMapper tenants = mock(CrmTenantMapper.class);
    private final ManageUserMapper users = mock(ManageUserMapper.class);
    private final ManagerRoleMapper roles = mock(ManagerRoleMapper.class);
    private final SharedKnowledgeAccessService access = new SharedKnowledgeAccessService(tenants, users, roles);

    @AfterEach void clear() { TenantContextHolder.clear(); }

    private void user(Long tenantId, String code, Long ownerId, Long userId) {
        var tenant = new CrmTenant();
        tenant.setTenantId(tenantId); tenant.setTenantCode(code); tenant.setOwnerUserId(ownerId);
        var user = new ManagerUser();
        user.setTenantId(tenantId); user.setUserId(userId); user.setUsername("admin"); user.setStatus(1);
        user.setPlatformAdmin(true);
        when(tenants.selectById(tenantId)).thenReturn(tenant);
        when(users.selectById(userId)).thenReturn(user);
        TenantContextHolder.restore(new TenantContextHolder.Context(tenantId, ownerId));
    }

    @Test void anotherTenantsAdminCannotManageEvenWithPlatformFlagAndAdminUsername() {
        user(2L, "other", 20L, 20L);
        assertThat(access.canManage(20L)).isFalse();
        verifyNoInteractions(roles);
    }

    @Test void defaultOwnerAndAdministratorRoleCanManageButOrdinaryStaffCannot() {
        user(1L, "default", 1L, 1L);
        assertThat(access.canManage(1L)).isTrue();
        user(1L, "default", 1L, 9L);
        users.selectById(9L).setPlatformAdmin(false);
        assertThat(access.canManage(9L)).isFalse();
        when(roles.isAdministrator(9L)).thenReturn(true);
        assertThat(access.canManage(9L)).isTrue();
    }

    @Test void allPublishingAndMaintenancePathsRejectUnauthorizedCallsBeforeReadingOrWriting() {
        var denied = mock(SharedKnowledgeAccessService.class);
        doThrow(new BusinessException(401, "denied")).when(denied).requireManager();
        var service = new KnowledgeServiceImpl();
        ReflectionTestUtils.setField(service, "sharedKnowledgeAccess", denied);
        assertThatThrownBy(() -> service.uploadFile(null, null, null, null)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.uploadFile(null, null, null, null, null, null, null)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.archiveExistingFile(null, null, null, null, null, null)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.archiveExistingEmployeeFile(null, null, null, null, 1L, null)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.archiveExistingRelationFile(null, null, null, null, 1L, null)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.archiveExistingCandidateFile(null, null, null, null, 1L, null)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.archiveText(null, null, null, null, null)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.deleteKnowledge(1L)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.updateCustomer(1L, null)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.addTag(1L, "tag")).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.reparseKnowledge(1L)).isInstanceOf(BusinessException.class);
    }

    @Test void cachedRoleGrantsRemainReadOnlyForNonAdministrators() {
        var access = mock(SharedKnowledgeAccessService.class);
        var roles = new com.kakarote.ai_crm.service.impl.ManagerRoleServiceImpl();
        ReflectionTestUtils.setField(roles, "sharedKnowledgeAccess", access);
        var grants = com.alibaba.fastjson.JSON.parseObject("""
                {"knowledge":{"knowledge:view":true,"knowledge:upload":true,"knowledge:delete":true}}
                """);
        com.alibaba.fastjson.JSONObject filtered = ReflectionTestUtils.invokeMethod(
                roles, "filterKnowledgeWritePermissions", grants, 20L);
        assertThat(filtered.getJSONObject("knowledge").getBoolean("knowledge:view")).isTrue();
        assertThat(filtered.getJSONObject("knowledge").getBoolean("knowledge:upload")).isFalse();
        assertThat(filtered.getJSONObject("knowledge").getBoolean("knowledge:delete")).isFalse();
        assertThat(grants.getJSONObject("knowledge").getBoolean("knowledge:upload")).isTrue();
    }
}
