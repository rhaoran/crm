package com.kakarote.ai_crm.config;

import com.kakarote.ai_crm.common.tenant.TenantContextHolder;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import static org.assertj.core.api.Assertions.*;

class TenantIsolationTest {
    private JdbcDataSource source;
    private JdbcTemplate scoped;

    @BeforeEach void setup() {
        source = new JdbcDataSource();
        source.setURL("jdbc:h2:mem:" + java.util.UUID.randomUUID() + ";DB_CLOSE_DELAY=-1;MODE=PostgreSQL");
        new JdbcTemplate(source).execute("CREATE TABLE crm_customer (customer_id BIGINT PRIMARY KEY, company_name VARCHAR(100), tenant_id BIGINT NOT NULL)");
        scoped = new TenantJdbcConfig().jdbcTemplate(source);
    }
    @AfterEach void clear() { TenantContextHolder.clear(); }

    @Test void readsWritesAndOrPredicatesStayInsideTenant() {
        try (var scope = TenantContextHolder.use(1L, 10L)) {
            scoped.update("INSERT INTO crm_customer (customer_id, company_name) VALUES (?, ?)", 101L, "A");
        }
        try (var scope = TenantContextHolder.use(2L, 20L)) {
            scoped.update("INSERT INTO crm_customer (customer_id, company_name) VALUES (?, ?)", 202L, "B");
            assertThat(scoped.queryForList("SELECT company_name FROM crm_customer WHERE company_name = ? OR 1 = 1", String.class, "A")).containsExactly("B");
            assertThat(scoped.update("UPDATE crm_customer SET company_name = ? WHERE customer_id = ?", "stolen", 101L)).isZero();
            assertThat(scoped.update("DELETE FROM crm_customer WHERE customer_id = ?", 101L)).isZero();
        }
        try (var scope = TenantContextHolder.use(1L, 10L)) {
            assertThat(scoped.queryForObject("SELECT company_name FROM crm_customer", String.class)).isEqualTo("A");
        }
    }

    @Test void rawJdbcParticipatesInTheSameTransactionAsTheApplicationDataSource() {
        try (var scope = TenantContextHolder.use(1L, 10L)) {
            TransactionTemplate transaction = new TransactionTemplate(new DataSourceTransactionManager(source));
            transaction.execute(status -> {
                scoped.update("INSERT INTO crm_customer (customer_id, company_name) VALUES (?, ?)", 101L, "rolled back");
                assertThat(new JdbcTemplate(source).queryForObject("SELECT COUNT(*) FROM crm_customer", Integer.class)).isEqualTo(1);
                status.setRollbackOnly();
                return null;
            });
            assertThat(scoped.queryForObject("SELECT COUNT(*) FROM crm_customer", Integer.class)).isZero();
        }
    }

    @Test void missingTenantFailsClosedAndDoesNotReusePreviousScope() {
        try (var scope = TenantContextHolder.use(2L, 20L)) {
            assertThat(TenantSqlSupport.scopeJdbcSql("SELECT * FROM crm_customer")).contains("tenant_id = 2");
        }
        assertThatThrownBy(() -> scoped.queryForList("SELECT * FROM crm_customer")).isInstanceOf(RuntimeException.class);
        assertThat(TenantContextHolder.getTenantIdOrNull()).isNull();
    }

    @Test void tenantOwnershipCannotBeReassigned() {
        try (var scope = TenantContextHolder.use(1L, 10L)) {
            assertThatThrownBy(() -> TenantSqlSupport.scopeJdbcSql("UPDATE crm_customer SET tenant_id = 2 WHERE customer_id = 1"))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test void joinedTablesAndSearchUpsertsIncludeTenant() {
        try (var scope = TenantContextHolder.use(7L, 70L)) {
            String join = TenantSqlSupport.scopeJdbcSql("SELECT c.customer_id FROM crm_customer c LEFT JOIN crm_contact x ON x.customer_id = c.customer_id");
            assertThat(join).contains("c.tenant_id = 7", "x.tenant_id = 7");
            String upsert = TenantSqlSupport.scopeJdbcSql("INSERT INTO crm_global_search_index (entity_type, entity_id) VALUES ('customer', 101) ON CONFLICT (tenant_id, entity_type, entity_id) DO UPDATE SET entity_id = EXCLUDED.entity_id");
            assertThat(upsert).contains("tenant_id").contains("7");
        }
    }

    @Test void allProjectCollaborationJdbcStatementsAcceptTenantIsolation() throws Exception {
        String source = java.nio.file.Files.readString(java.nio.file.Path.of(
                "src/main/java/com/kakarote/ai_crm/service/impl/ProjectServiceImpl.java"));
        var matcher = java.util.regex.Pattern.compile("jdbcTemplate\\.(?:query|update)\\(\"\"\"(.*?)\"\"\"", java.util.regex.Pattern.DOTALL).matcher(source);
        int statements = 0;
        try (var scope = TenantContextHolder.use(4L, 40L)) {
            while (matcher.find()) {
                assertThat(TenantSqlSupport.scopeJdbcSql(matcher.group(1))).contains("tenant_id");
                statements++;
            }
        }
        assertThat(statements).isGreaterThan(10);
    }
}
