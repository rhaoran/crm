package com.kakarote.ai_crm.config;

import com.kakarote.ai_crm.common.tenant.TenantContextHolder;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class TenantKnowledgeConfigTest {
    @AfterEach void clear() { TenantContextHolder.clear(); }
    @Test void otherTenantsReadDefaultRagConfigAndKeepTheirOwnContext() {
        var access = mock(com.kakarote.ai_crm.service.SharedKnowledgeAccessService.class);
        var mapper = mock(com.kakarote.ai_crm.mapper.SystemConfigMapper.class);
        var tenant = new com.kakarote.ai_crm.entity.PO.CrmTenant();
        tenant.setTenantId(5L); tenant.setOwnerUserId(50L); tenant.setTenantCode("default");
        when(access.defaultTenant()).thenReturn(tenant);
        when(mapper.selectOne(any(com.baomidou.mybatisplus.core.conditions.Wrapper.class))).thenAnswer(call -> {
            assertThat(TenantContextHolder.requireTenantId()).isEqualTo(5L);
            var value = new com.kakarote.ai_crm.entity.PO.SystemConfig();
            value.setConfigValue("shared-api-key");
            return value;
        });
        var config = new WeKnoraConfig();
        org.springframework.test.util.ReflectionTestUtils.setField(config, "sharedKnowledgeAccess", access);
        org.springframework.test.util.ReflectionTestUtils.setField(config, "systemConfigMapper", mapper);
        try (var scope = TenantContextHolder.use(2L, 20L)) {
            assertThat(config.getApiKey()).isEqualTo("shared-api-key");
            assertThat(TenantContextHolder.requireTenantId()).isEqualTo(2L);
            assertThat(TenantContextHolder.getOwnerUserId()).isEqualTo(20L);
        }
    }
    @Test void startupBindingDoesNotNeedTenantOrQueryItsDatabase() {
        var config = new WeKnoraConfig();
        var source = new MapConfigurationPropertySource(java.util.Map.of(
                "weknora.api-key", "legacy-key", "weknora.knowledge-base-id", "legacy-kb",
                "weknora.search.match-count", "7"));
        new Binder(source).bind("weknora", Bindable.ofInstance(config));
        assertThat(config.getApiKey()).isNull();
        assertThat(config.getKnowledgeBaseId()).isNull();
        assertThat(config.getSearch().getMatchCount()).isEqualTo(7);
        try (var scope = TenantContextHolder.use(1L, 1L)) {
            assertThat(config.getApiKey()).isEqualTo("legacy-key");
        }
        try (var scope = TenantContextHolder.use(2L, 20L)) {
            assertThat(config.getApiKey()).isEqualTo("legacy-key");
            assertThat(config.getKnowledgeBaseId()).isEqualTo("legacy-kb");
        }
    }
}
