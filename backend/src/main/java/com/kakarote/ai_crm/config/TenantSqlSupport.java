package com.kakarote.ai_crm.config;

import com.baomidou.mybatisplus.extension.plugins.handler.TenantLineHandler;
import com.baomidou.mybatisplus.extension.plugins.inner.TenantLineInnerInterceptor;
import com.kakarote.ai_crm.common.tenant.TenantContextHolder;
import com.kakarote.ai_crm.common.tenant.TenantTables;
import net.sf.jsqlparser.expression.Expression;
import net.sf.jsqlparser.expression.LongValue;
import net.sf.jsqlparser.parser.CCJSqlParserUtil;
import net.sf.jsqlparser.schema.Table;

/** Shared SQL policy for MyBatis and the JDBC paths used by project collaboration. */
public final class TenantSqlSupport {
    private TenantSqlSupport() {}

    public static TenantLineInnerInterceptor interceptor() {
        return new TenantLineInnerInterceptor(new TenantLineHandler() {
            @Override public Expression getTenantId() { return new LongValue(TenantContextHolder.requireTenantId()); }
            @Override public boolean ignoreTable(String tableName) { return !TenantTables.isTenantTable(tableName); }
        }) {
            @Override
            public Expression buildTableExpression(Table table, Expression where, String whereSegment) {
                String name = table.getName().replace("\"", "").toLowerCase(java.util.Locale.ROOT);
                if (name.equals("crm_knowledge") || name.equals("crm_knowledge_tag")) {
                    TenantContextHolder.requireTenantId();
                    try {
                        return CCJSqlParserUtil.parseCondExpression(getAliasColumn(table)
                                + " = (SELECT tenant_id FROM crm_tenant WHERE tenant_code = 'default')");
                    } catch (net.sf.jsqlparser.JSQLParserException e) {
                        throw new IllegalStateException("共享知识库查询条件无效", e);
                    }
                }
                return super.buildTableExpression(table, where, whereSegment);
            }
        };
    }

    public static String scopeJdbcSql(String sql) {
        String statement = sql.stripLeading();
        if (statement.matches("(?is)^UPDATE\\s+.*?\\bSET\\b.*?\\btenant_id\\s*=.*")) {
            throw new IllegalArgumentException("Tenant ownership cannot be changed by a JDBC update");
        }
        // Physical field slots and catalog queries are platform schema, not tenant data.
        if (statement.matches("(?is)^(ALTER\\s+TABLE|COMMENT\\s+ON).*")) return sql;
        return interceptor().parserSingle(sql, null);
    }
}
