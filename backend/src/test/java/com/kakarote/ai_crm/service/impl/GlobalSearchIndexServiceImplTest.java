package com.kakarote.ai_crm.service.impl;

import com.kakarote.ai_crm.entity.BO.GlobalSearchQueryBO;
import com.kakarote.ai_crm.service.PermissionService;
import com.kakarote.ai_crm.service.DataPermissionService;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

@org.junit.jupiter.api.extension.ExtendWith(com.kakarote.ai_crm.support.LegacyTenantExtension.class)
class GlobalSearchIndexServiceImplTest {

    @Test
    void relationSearchStaysDisabledEvenWhenRequested() {
        GlobalSearchIndexServiceImpl service = new GlobalSearchIndexServiceImpl();
        PermissionService permissionService = mock(PermissionService.class);
        ReflectionTestUtils.setField(service, "permissionService", permissionService);
        DataPermissionService dataPermissionService = mock(DataPermissionService.class);
        ReflectionTestUtils.setField(service, "dataPermissionService", dataPermissionService);

        GlobalSearchQueryBO queryBO = new GlobalSearchQueryBO();
        queryBO.setRelationEnabled(true);

        ReflectionTestUtils.invokeMethod(service, "applyPermissionScope", queryBO);

        assertThat(queryBO.getRelationEnabled()).isFalse();
        verifyNoInteractions(dataPermissionService);
    }
}
