package com.kakarote.ai_crm.controller;

import com.kakarote.ai_crm.common.tenant.TenantContextHolder;
import com.kakarote.ai_crm.config.OidcConfig;
import com.kakarote.ai_crm.config.security.service.TokenService;
import com.kakarote.ai_crm.entity.BO.LoginUser;
import com.kakarote.ai_crm.entity.BO.LoginUserBO;
import com.kakarote.ai_crm.entity.PO.CrmTenant;
import com.kakarote.ai_crm.entity.PO.ManagerUser;
import com.kakarote.ai_crm.service.OidcService;
import com.kakarote.ai_crm.service.TenantAccessService;
import com.kakarote.ai_crm.service.impl.ExternalAiProviderRegistrationService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.util.ReflectionTestUtils;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class TenantLoginTest {
    @AfterEach void clear() { TenantContextHolder.clear(); }
    @Test void enterpriseLoginDoesNotRequireCaptchaAndKeepsPasswordWhitespace() {
        var controller = new AuthController();
        var tenants = mock(TenantAccessService.class);
        var tenant = new CrmTenant(); tenant.setTenantId(2L); tenant.setTenantCode("example"); tenant.setName("Example"); tenant.setOwnerUserId(20L);
        when(tenants.resolve("example")).thenReturn(tenant);
        when(tenants.use(tenant)).thenAnswer(call -> TenantContextHolder.use(2L, 20L));
        var user = new ManagerUser(); user.setUserId(20L); user.setTenantId(2L); user.setUsername("admin");
        var login = new LoginUser(); login.setUser(user);
        var authentication = mock(AuthenticationManager.class);
        when(authentication.authenticate(any())).thenAnswer(call -> {
            org.springframework.security.core.Authentication token = call.getArgument(0);
            assertThat(token.getCredentials()).isEqualTo(" password with spaces ");
            assertThat(TenantContextHolder.requireTenantId()).isEqualTo(2L);
            return new UsernamePasswordAuthenticationToken(login, null, java.util.List.of());
        });
        var tokens = mock(TokenService.class); when(tokens.createToken(login)).thenReturn("test-token");
        var oidc = mock(OidcService.class); when(oidc.createSession(login)).thenReturn("test-session");
        ReflectionTestUtils.setField(controller, "tenantAccessService", tenants);
        ReflectionTestUtils.setField(controller, "authenticationManager", authentication);
        ReflectionTestUtils.setField(controller, "tokenService", tokens);
        ReflectionTestUtils.setField(controller, "oidcService", oidc);
        ReflectionTestUtils.setField(controller, "oidcConfig", new OidcConfig());
        ReflectionTestUtils.setField(controller, "externalAiProviderRegistrationService", mock(ExternalAiProviderRegistrationService.class));
        var request = new LoginUserBO(); request.setTenantCode("example"); request.setUsername("admin"); request.setPassword(" password with spaces ");
        var result = controller.login(request, new MockHttpServletResponse());
        assertThat(result.hasSuccess()).isTrue();
        assertThat(result.getData()).containsEntry("token", "test-token");
        assertThat(TenantContextHolder.getTenantIdOrNull()).isNull();
    }
}
