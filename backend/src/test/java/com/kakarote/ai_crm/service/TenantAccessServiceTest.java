package com.kakarote.ai_crm.service;

import com.kakarote.ai_crm.common.tenant.TenantContextHolder;
import com.kakarote.ai_crm.entity.BO.LoginUser;
import com.kakarote.ai_crm.entity.PO.CrmTenant;
import com.kakarote.ai_crm.entity.PO.ManagerUser;
import com.kakarote.ai_crm.mapper.CrmTenantMapper;
import com.kakarote.ai_crm.mapper.ManageUserMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class TenantAccessServiceTest {
    @AfterEach void clear() { TenantContextHolder.clear(); }
    @Test void legacySessionWithoutTenantIsRejected() {
        LoginUser session = new LoginUser(); session.setUser(new ManagerUser());
        assertThat(new TenantAccessService(mock(CrmTenantMapper.class), mock(ManageUserMapper.class)).validateSession(session)).isFalse();
    }
    @Test void suspendedTenantInvalidatesExistingSession() {
        var tenants = mock(CrmTenantMapper.class);
        var tenant = new CrmTenant(); tenant.setTenantId(2L); tenant.setStatus("suspended");
        when(tenants.selectById(2L)).thenReturn(tenant);
        var user = new ManagerUser(); user.setTenantId(2L); user.setUserId(3L);
        var login = new LoginUser(); login.setUser(user);
        assertThat(new TenantAccessService(tenants, mock(ManageUserMapper.class)).validateSession(login)).isFalse();
        assertThat(TenantContextHolder.getTenantIdOrNull()).isNull();
    }
    @Test void validationRestoresCallingTenantAndReloadsMembership() {
        var tenants = mock(CrmTenantMapper.class); var users = mock(ManageUserMapper.class);
        var tenant = new CrmTenant(); tenant.setTenantId(2L); tenant.setStatus("active"); tenant.setOwnerUserId(3L);
        when(tenants.selectById(2L)).thenReturn(tenant);
        var user = new ManagerUser(); user.setTenantId(2L); user.setUserId(3L); user.setStatus(1);
        when(users.selectById(3L)).thenAnswer(call -> { assertThat(TenantContextHolder.requireTenantId()).isEqualTo(2L); return user; });
        var login = new LoginUser(); login.setUser(user);
        try (var scope = TenantContextHolder.use(1L, 1L)) {
            assertThat(new TenantAccessService(tenants, users).validateSession(login)).isTrue();
            assertThat(TenantContextHolder.requireTenantId()).isEqualTo(1L);
        }
    }
}
