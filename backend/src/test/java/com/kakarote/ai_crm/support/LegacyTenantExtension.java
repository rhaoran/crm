package com.kakarote.ai_crm.support;

import com.kakarote.ai_crm.common.tenant.TenantContextHolder;
import org.junit.jupiter.api.extension.AfterEachCallback;
import org.junit.jupiter.api.extension.BeforeEachCallback;
import org.junit.jupiter.api.extension.ExtensionContext;

/** Existing business fixtures model the legacy enterprise; make that scope explicit. */
public class LegacyTenantExtension implements BeforeEachCallback, AfterEachCallback {
    @Override public void beforeEach(ExtensionContext context) { TenantContextHolder.restore(new TenantContextHolder.Context(1L, 1L)); }
    @Override public void afterEach(ExtensionContext context) { TenantContextHolder.clear(); }
}
