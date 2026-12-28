package com.kakarote.ai_crm.common.tenant;

import java.util.Locale;
import java.util.Set;

public final class TenantTables {
    private TenantTables() {}

    // Only these tables are shared. New business tables are isolated by default.
    public static final Set<String> GLOBAL = Set.of(
            "manager_menu", "crm_custom_field_pool", "crm_tenant", "saas_plan",
            "saas_admin_audit", "crm_access_log", "crm_error_log", "flyway_schema_history");

    public static boolean isTenantTable(String name) {
        String table = name.replace("\"", "").toLowerCase(Locale.ROOT);
        if (table.contains(".")) table = table.substring(table.lastIndexOf('.') + 1);
        return (table.startsWith("crm_") || table.startsWith("manager_") || table.startsWith("saas_"))
                && !GLOBAL.contains(table);
    }
}
