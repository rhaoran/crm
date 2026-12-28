package com.kakarote.ai_crm.service;

import com.kakarote.ai_crm.common.tenant.TenantContextHolder;
import com.kakarote.ai_crm.entity.PO.CrmTenant;
import com.kakarote.ai_crm.mapper.CrmTenantMapper;
import com.kakarote.ai_crm.mapper.TenantFileObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class TenantFileServiceTest {
    @AfterEach void clear() { TenantContextHolder.clear(); }
    @Test void pathsAreServerScopedAndForeignPathsAreRejected() {
        var service = new TenantFileService(mock(TenantFileObjectMapper.class), mock(CrmTenantMapper.class));
        try (var scope = TenantContextHolder.use(2L, 20L)) {
            assertThat(service.writeKey("files/a.txt")).isEqualTo("tenants/2/files/a.txt");
            assertThatThrownBy(() -> service.writeKey("tenants/1/files/a.txt")).isInstanceOf(RuntimeException.class);
            assertThatThrownBy(() -> service.writeKey("../files/a.txt")).isInstanceOf(RuntimeException.class);
            assertThatThrownBy(() -> service.writeKey("/etc/passwd")).isInstanceOf(RuntimeException.class);
            assertThatThrownBy(() -> service.readKey("unregistered.txt")).isInstanceOf(RuntimeException.class);
        }
    }
    @Test void quotaIsCheckedWhileTenantRowIsLocked() {
        var mapper = mock(TenantFileObjectMapper.class); var tenants = mock(CrmTenantMapper.class);
        var tenant = new CrmTenant(); tenant.setStorageLimitBytes(100L);
        when(tenants.lockById(2L)).thenReturn(tenant); when(mapper.usedBytes()).thenReturn(90L);
        var service = new TenantFileService(mapper, tenants);
        try (var scope = TenantContextHolder.use(2L, 20L)) {
            assertThatThrownBy(() -> service.reserve("tenants/2/a", 11)).hasMessageContaining("存储额度不足");
            verify(tenants).lockById(2L);
            verify(mapper, never()).insert(any(com.kakarote.ai_crm.entity.PO.TenantFileObject.class));
        }
    }
}
