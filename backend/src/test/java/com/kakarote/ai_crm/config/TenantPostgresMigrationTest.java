package com.kakarote.ai_crm.config;

import com.kakarote.ai_crm.common.exception.BusinessException;
import com.kakarote.ai_crm.common.tenant.TenantContextHolder;
import com.kakarote.ai_crm.config.auth.GlobalDataPermissionHandler;
import com.kakarote.ai_crm.entity.BO.TenantQueryBO;
import com.kakarote.ai_crm.entity.BO.TenantUpdateBO;
import com.kakarote.ai_crm.entity.PO.CrmTenant;
import com.kakarote.ai_crm.mapper.SystemConfigMapper;
import com.kakarote.ai_crm.service.SaasTenantService;
import com.kakarote.ai_crm.service.impl.SystemConfigServiceImpl;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import javax.sql.DataSource;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Starts its own temporary Postgres; application.yml and deployed services are never loaded. */
@EnabledIfSystemProperty(named = "saas.pg.verify", matches = "true")
class TenantPostgresMigrationTest {
    @Test void legacyDatabaseMigratesAndCrossTenantAccessIsRejected() throws Exception {
        Class<?> pgClass = Class.forName("io.zonky.test.db.postgres.embedded.EmbeddedPostgres");
        Object builder = pgClass.getMethod("builder").invoke(null);
        builder.getClass().getMethod("setServerConfig", String.class, String.class).invoke(builder, "log_min_error_statement", "panic");
        builder.getClass().getMethod("setLocaleConfig", String.class, String.class).invoke(builder, "encoding", "UTF-8");
        builder.getClass().getMethod("setLocaleConfig", String.class, String.class).invoke(builder, "locale", "C");
        Object pg = builder.getClass().getMethod("start").invoke(builder);
        try (AutoCloseable server = (AutoCloseable) pg) {
            DataSource source = (DataSource) pgClass.getMethod("getPostgresDatabase").invoke(pg);
            JdbcTemplate raw = new JdbcTemplate(source);
            runScript(raw, Path.of("..", "database_init_all.sql"));
            int legacyCustomers = raw.queryForObject("SELECT COUNT(*) FROM crm_customer", Integer.class);
            runScript(raw, Path.of("src/main/resources/db/migration/V49__saas_tenant_isolation.sql"));
            runScript(raw, Path.of("src/main/resources/db/migration/V50__tenant_file_ownership_and_references.sql"));
            assertThat(raw.queryForObject("SELECT COUNT(*) FROM crm_customer WHERE tenant_id = 1", Integer.class)).isEqualTo(legacyCustomers);
            assertThatThrownBy(() -> raw.update("INSERT INTO manager_dept (dept_id, dept_name, tenant_id) VALUES (990099, 'Unknown enterprise', 999999)"))
                    .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
            raw.update("INSERT INTO crm_tenant (tenant_id, tenant_code, name, owner_user_id) VALUES (2, 'other', 'Other', 20)");
            raw.update("INSERT INTO manager_user (user_id, username, password, create_time, realname, status, tenant_id) VALUES (20, 'admin', 'test', CURRENT_TIMESTAMP, 'Other admin', 1, 2)");
            JdbcTemplate scoped = new TenantJdbcConfig().jdbcTemplate(source);
            try (var scope = TenantContextHolder.use(1L, 1L)) {
                scoped.update("INSERT INTO crm_customer (customer_id, company_name, owner_id) VALUES (9001, 'A only', 1)");
                scoped.update("INSERT INTO crm_product (product_id, product_name, product_code, owner_id) VALUES (9001, 'A product', 'SAME', 1)");
            }
            try (var scope = TenantContextHolder.use(2L, 20L)) {
                scoped.update("INSERT INTO crm_customer (customer_id, company_name, owner_id) VALUES (9002, 'B only', 20)");
                scoped.update("INSERT INTO crm_product (product_id, product_name, product_code, owner_id) VALUES (9002, 'B product', 'SAME', 20)");
                assertThat(scoped.queryForList("SELECT company_name FROM crm_customer", String.class)).containsExactly("B only");
                assertThat(scoped.update("UPDATE crm_customer SET company_name = 'stolen' WHERE customer_id = 9001")).isZero();
                assertThatThrownBy(() -> scoped.update("INSERT INTO crm_contact (contact_id, customer_id, name) VALUES (9900, 9001, 'foreign')"))
                        .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
                scoped.update("INSERT INTO crm_global_search_index (entity_type, entity_id, title) VALUES ('customer', 9002, 'B') ON CONFLICT (tenant_id, entity_type, entity_id) DO UPDATE SET title = EXCLUDED.title");
                scoped.update("INSERT INTO crm_global_search_index (entity_type, entity_id, title) VALUES ('customer', 9002, 'B revised') ON CONFLICT (tenant_id, entity_type, entity_id) DO UPDATE SET title = EXCLUDED.title");
                assertThat(scoped.queryForObject("SELECT title FROM crm_global_search_index WHERE entity_id = 9002", String.class)).isEqualTo("B revised");
            }
            verifyMybatisIsolation(source, raw);
            verifySharedKnowledge(source, raw);
            verifyTenantProvisioning(source, raw);
            TenantContextHolder.clear();
            assertThatThrownBy(() -> scoped.queryForList("SELECT * FROM crm_customer")).isInstanceOf(RuntimeException.class);
        } finally { TenantContextHolder.clear(); }
    }
    private void verifyMybatisIsolation(DataSource source, JdbcTemplate raw) throws Exception {
        var configuration = new com.baomidou.mybatisplus.core.MybatisConfiguration();
        configuration.setMapUnderscoreToCamelCase(true);
        configuration.addMapper(com.kakarote.ai_crm.mapper.CustomerMapper.class);
        var plugin = new com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor();
        plugin.addInnerInterceptor(new TenantWriteGuard());
        plugin.addInnerInterceptor(TenantSqlSupport.interceptor());
        var factory = new com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean();
        factory.setDataSource(source);
        factory.setConfiguration(configuration);
        factory.setPlugins(plugin);
        factory.setGlobalConfig(new com.baomidou.mybatisplus.core.config.GlobalConfig().setMetaObjectHandler(new MyMetaObjectHandler()));
        try (var session = factory.getObject().openSession(true); var scope = TenantContextHolder.use(1L, 1L)) {
            var customers = session.getMapper(com.kakarote.ai_crm.mapper.CustomerMapper.class);
            assertThat(customers.selectById(9002L)).isNull();
            var customer = new com.kakarote.ai_crm.entity.PO.Customer();
            customer.setCustomerId(9003L); customer.setCompanyName("Server assigned tenant"); customer.setOwnerId(1L);
            customer.setTenantId(2L);
            customers.insert(customer);
            assertThat(customer.getTenantId()).isEqualTo(1L);
            customer.setTenantId(2L); customer.setCompanyName("Updated name");
            customers.updateById(customer);
            assertThat(raw.queryForObject("SELECT tenant_id FROM crm_customer WHERE customer_id = 9003", Long.class)).isEqualTo(1L);
        }
    }
    private void verifySharedKnowledge(DataSource source, JdbcTemplate raw) throws Exception {
        raw.update("""
                INSERT INTO crm_knowledge (knowledge_id, name, type, file_path, status, tenant_id, upload_user_id, customer_id)
                VALUES (990001, 'Shared policy', 'document', 'shared/policy.txt', 1, 1, 1, 9001),
                       (990002, 'Other tenant legacy', 'document', 'other/legacy.txt', 1, 2, 20, NULL)
                """);
        raw.update("INSERT INTO crm_knowledge_tag (id, knowledge_id, tag_name, tenant_id) VALUES (990001, 990001, 'shared-tag', 1)");
        raw.update("""
                INSERT INTO crm_file_object (object_key, file_size, tenant_id) VALUES
                ('tenants/1/shared/policy.txt', 10, 1), ('tenants/1/private.txt', 10, 1)
                """);
        raw.update("""
                INSERT INTO crm_global_search_index (entity_type, entity_id, title, tenant_id, customer_name) VALUES
                ('knowledge', 990001, 'SharedVerification shared policy', 1, 'Private customer name'),
                ('knowledge', 990002, 'SharedVerification other tenant legacy', 2, NULL),
                ('customer', 990001, 'SharedVerification default private customer', 1, NULL),
                ('customer', 990002, 'SharedVerification other private customer', 2, NULL)
                """);
        var configuration = new com.baomidou.mybatisplus.core.MybatisConfiguration();
        configuration.setMapUnderscoreToCamelCase(true);
        var global = new com.baomidou.mybatisplus.core.config.GlobalConfig()
                .setDbConfig(new com.baomidou.mybatisplus.core.config.GlobalConfig.DbConfig())
                .setMetaObjectHandler(new MyMetaObjectHandler());
        com.baomidou.mybatisplus.core.toolkit.GlobalConfigUtils.setGlobalConfig(configuration, global);
        for (Class<?> mapper : java.util.List.of(
                com.kakarote.ai_crm.mapper.KnowledgeMapper.class, com.kakarote.ai_crm.mapper.KnowledgeTagMapper.class,
                com.kakarote.ai_crm.mapper.TenantFileObjectMapper.class, com.kakarote.ai_crm.mapper.CrmTenantMapper.class,
                com.kakarote.ai_crm.mapper.GlobalSearchIndexMapper.class)) configuration.addMapper(mapper);
        var factory = new com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean();
        factory.setDataSource(source); factory.setConfiguration(configuration); factory.setGlobalConfig(global);
        factory.setPlugins(new MybatisPlusConfig().mybatisPlusInterceptor(new GlobalDataPermissionHandler()));
        factory.setMapperLocations(new org.springframework.core.io.ClassPathResource("mapper/KnowledgeMapper.xml"),
                new org.springframework.core.io.ClassPathResource("mapper/KnowledgeTagMapper.xml"),
                new org.springframework.core.io.ClassPathResource("mapper/GlobalSearchIndexMapper.xml"));
        try (var session = factory.getObject().openSession(true); var scope = TenantContextHolder.use(2L, 20L)) {
            var knowledge = session.getMapper(com.kakarote.ai_crm.mapper.KnowledgeMapper.class);
            assertThat(knowledge.selectById(990001L).getName()).isEqualTo("Shared policy");
            assertThat(knowledge.selectById(990002L)).isNull();
            var query = new com.kakarote.ai_crm.entity.BO.KnowledgeQueryBO();
            query.setKeyword("Shared policy");
            var documents = knowledge.queryPageList(query.parse(), query).getRecords();
            assertThat(documents).hasSize(1);
            assertThat(documents.getFirst().getCustomerName()).isNull();
            assertThat(session.getMapper(com.kakarote.ai_crm.mapper.KnowledgeTagMapper.class)
                    .getTagsByKnowledgeId(990001L)).containsExactly("shared-tag");
            var files = new com.kakarote.ai_crm.service.TenantFileService(
                    session.getMapper(com.kakarote.ai_crm.mapper.TenantFileObjectMapper.class),
                    session.getMapper(com.kakarote.ai_crm.mapper.CrmTenantMapper.class));
            assertThat(files.readKey("shared/policy.txt")).isEqualTo("tenants/1/shared/policy.txt");
            assertThat(files.readKey("tenants/1/shared/policy.txt")).isEqualTo("tenants/1/shared/policy.txt");
            assertThatThrownBy(() -> files.ownedKey("tenants/1/shared/policy.txt")).isInstanceOf(BusinessException.class);
            assertThatThrownBy(() -> files.readKey("tenants/1/private.txt")).isInstanceOf(BusinessException.class);
            assertThat(TenantContextHolder.requireTenantId()).isEqualTo(2L);
            var search = session.getMapper(com.kakarote.ai_crm.mapper.GlobalSearchIndexMapper.class);
            var searchQuery = new com.kakarote.ai_crm.entity.BO.GlobalSearchQueryBO();
            searchQuery.setCurrentTenantId(2L); searchQuery.setKnowledgeEnabled(true);
            searchQuery.setKeyword("SharedVerification");
            searchQuery.setCustomerEnabled(true); searchQuery.setCustomerAllData(true);
            assertThat(search.queryPageCount(searchQuery)).isEqualTo(2);
            var hits = search.queryPageList(new com.kakarote.ai_crm.common.BasePage<>(1, 20), searchQuery).getRecords();
            assertThat(hits).extracting(com.kakarote.ai_crm.entity.VO.GlobalSearchResultVO::getTitle)
                    .containsExactlyInAnyOrder("SharedVerification shared policy", "SharedVerification other private customer");
            assertThat(hits).allSatisfy(hit -> assertThat(hit.getCustomerName()).isNull());
        }
    }

    private void runScript(JdbcTemplate jdbc, Path path) throws Exception {
        try { jdbc.execute(Files.readString(path)); }
        catch (org.springframework.dao.DataAccessException e) {
            throw new IllegalStateException(path.getFileName() + ": " + org.springframework.core.NestedExceptionUtils.getMostSpecificCause(e).getMessage(),
                    org.springframework.core.NestedExceptionUtils.getMostSpecificCause(e));
        }
    }

    private void verifyTenantProvisioning(DataSource source, JdbcTemplate raw) throws Exception {
        var configuration = new com.baomidou.mybatisplus.core.MybatisConfiguration();
        configuration.setMapUnderscoreToCamelCase(true);
        var global = new com.baomidou.mybatisplus.core.config.GlobalConfig()
                .setDbConfig(new com.baomidou.mybatisplus.core.config.GlobalConfig.DbConfig())
                .setMetaObjectHandler(new MyMetaObjectHandler());
        com.baomidou.mybatisplus.core.toolkit.GlobalConfigUtils.setGlobalConfig(configuration, global);
        for (Class<?> mapper : java.util.List.of(
                com.kakarote.ai_crm.mapper.CrmTenantMapper.class, com.kakarote.ai_crm.mapper.SaasPlanMapper.class,
                com.kakarote.ai_crm.mapper.SaasAdminAuditMapper.class, com.kakarote.ai_crm.mapper.ManageUserMapper.class,
                com.kakarote.ai_crm.mapper.ManagerDeptMapper.class, com.kakarote.ai_crm.mapper.ManagerRoleMapper.class,
                com.kakarote.ai_crm.mapper.ManagerUserRoleMapper.class, com.kakarote.ai_crm.mapper.ManagerRoleMenuMapper.class,
                com.kakarote.ai_crm.mapper.ManagerMenuMapper.class, com.kakarote.ai_crm.mapper.SystemConfigMapper.class,
                com.kakarote.ai_crm.mapper.AiAgentMapper.class, com.kakarote.ai_crm.mapper.CustomFieldMapper.class)) configuration.addMapper(mapper);
        var plugin = new MybatisPlusConfig().mybatisPlusInterceptor(new GlobalDataPermissionHandler());
        var factory = new com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean();
        factory.setDataSource(source); factory.setConfiguration(configuration); factory.setGlobalConfig(global); factory.setPlugins(plugin);
        try (var session = factory.getObject().openSession(true); var scope = TenantContextHolder.use(1L, 1L)) {
            var users = session.getMapper(com.kakarote.ai_crm.mapper.ManageUserMapper.class);
            var root = new com.kakarote.ai_crm.entity.BO.LoginUser(); root.setUser(users.selectById(1L));
            com.kakarote.ai_crm.ai.context.AiContextHolder.clear();
            org.springframework.security.core.context.SecurityContextHolder.getContext().setAuthentication(
                    new org.springframework.security.authentication.UsernamePasswordAuthenticationToken(root, null, java.util.List.of()));
            var service = new com.kakarote.ai_crm.service.SaasTenantService(
                    session.getMapper(com.kakarote.ai_crm.mapper.CrmTenantMapper.class),
                    session.getMapper(com.kakarote.ai_crm.mapper.SaasPlanMapper.class),
                    session.getMapper(com.kakarote.ai_crm.mapper.SaasAdminAuditMapper.class), users,
                    session.getMapper(com.kakarote.ai_crm.mapper.ManagerDeptMapper.class),
                    session.getMapper(com.kakarote.ai_crm.mapper.ManagerRoleMapper.class),
                    session.getMapper(com.kakarote.ai_crm.mapper.ManagerUserRoleMapper.class),
                    session.getMapper(com.kakarote.ai_crm.mapper.ManagerRoleMenuMapper.class),
                    session.getMapper(com.kakarote.ai_crm.mapper.ManagerMenuMapper.class),
                    session.getMapper(com.kakarote.ai_crm.mapper.SystemConfigMapper.class),
                    session.getMapper(com.kakarote.ai_crm.mapper.AiAgentMapper.class),
                    new org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder());
            var fields = new com.kakarote.ai_crm.service.impl.CustomFieldServiceImpl();
            org.springframework.test.util.ReflectionTestUtils.setField(fields, "baseMapper", session.getMapper(com.kakarote.ai_crm.mapper.CustomFieldMapper.class));
            org.springframework.test.util.ReflectionTestUtils.setField(service, "customFieldService", fields);
            var request = new com.kakarote.ai_crm.entity.BO.TenantCreateBO();
            request.setTenantCode("provisioned"); request.setName("Provisioned enterprise"); request.setPlanCode("starter");
            request.setAdminUsername("admin"); request.setAdminName("Enterprise owner"); request.setAdminPassword("Example-test-9284");
            request.setSeatLimit(15);
            request.setExpiresAt(LocalDateTime.now().plusDays(10).withNano(0));
            var tenant = service.create(request);
            assertThat(TenantContextHolder.requireTenantId()).isEqualTo(1L);
            assertThat(tenant.getSeatLimit()).isEqualTo(15);
            assertThat(tenant.getStorageLimitBytes()).isEqualTo(1073741824L);
            assertThatThrownBy(() -> service.create(request)).isInstanceOf(BusinessException.class);
            verifyTenantManagement(raw, service, tenant, session.getMapper(SystemConfigMapper.class));
            try (var other = TenantContextHolder.use(tenant.getTenantId(), tenant.getOwnerUserId())) {
                var owner = users.selectById(tenant.getOwnerUserId());
                assertThat(owner.getTenantId()).isEqualTo(tenant.getTenantId());
                assertThat(owner.getPlatformAdmin()).isFalse();
                assertThat(raw.queryForObject("SELECT COUNT(*) FROM crm_custom_field WHERE tenant_id = ?", Integer.class, tenant.getTenantId())).isPositive();
                var tenantLogin = new com.kakarote.ai_crm.entity.BO.LoginUser(); tenantLogin.setUser(owner);
                org.springframework.security.core.context.SecurityContextHolder.getContext().setAuthentication(
                        new org.springframework.security.authentication.UsernamePasswordAuthenticationToken(tenantLogin, null, java.util.List.of()));
                assertThatThrownBy(service::list).isInstanceOf(BusinessException.class);
                assertThatThrownBy(() -> service.page(new TenantQueryBO())).isInstanceOf(BusinessException.class);
                assertThatThrownBy(() -> service.create(request)).isInstanceOf(BusinessException.class)
                        .hasMessage("仅平台管理员可以管理企业");
                assertThatThrownBy(() -> service.update(1L, new TenantUpdateBO())).isInstanceOf(BusinessException.class);
            }
            assertThat(raw.queryForObject("SELECT COUNT(*) FROM saas_admin_audit WHERE target_tenant_id = ?", Integer.class, tenant.getTenantId())).isEqualTo(3);
        } finally { org.springframework.security.core.context.SecurityContextHolder.clearContext(); }
    }

    private void verifyTenantManagement(JdbcTemplate raw, SaasTenantService service, CrmTenant tenant, SystemConfigMapper mapper) {
        var redis = mock(StringRedisTemplate.class);
        var configs = new SystemConfigServiceImpl();
        ReflectionTestUtils.setField(configs, "baseMapper", mapper);
        ReflectionTestUtils.setField(configs, "redisTemplate", redis);
        ReflectionTestUtils.setField(service, "systemConfigService", configs);

        var change = new TenantUpdateBO();
        change.setName("新企业");
        change.setPlanCode("standard");
        change.setStatus("suspended");
        assertThatThrownBy(() -> service.update(1L, change)).isInstanceOf(BusinessException.class);
        service.update(tenant.getTenantId(), change);
        assertThat(raw.queryForObject("SELECT config_value FROM crm_system_config WHERE tenant_id = ? AND config_key = 'enterprise_name' AND config_type = 'enterprise'",
                String.class, tenant.getTenantId())).isEqualTo("新企业");
        verify(redis).delete("system:config:" + tenant.getTenantId() + ":enterprise_name");
        assertThat(TenantContextHolder.requireTenantId()).isEqualTo(1L);

        var query = new TenantQueryBO();
        query.setKeyword("PROVISION");
        query.setStatus("suspended");
        CrmTenant saved = service.page(query).getList().getFirst();
        assertThat(saved.getTenantId()).isEqualTo(tenant.getTenantId());
        assertThat(saved.getExpiresAt()).isNull();
        assertThat(saved.getSeatLimit()).isEqualTo(100);
        change.setSeatLimit(25);
        change.setStorageLimitBytes(2147483648L);
        change.setStatus("active");
        change.setExpiresAt(LocalDateTime.now().minusDays(1));
        assertThatThrownBy(() -> service.update(tenant.getTenantId(), change)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.update(1L, change)).isInstanceOf(BusinessException.class);
        change.setExpiresAt(null);
        service.update(tenant.getTenantId(), change);
        verifyNoMoreInteractions(redis);
        assertThat(service.page(query).getTotal()).isZero();
        query.setKeyword("新企");
        query.setStatus("active");
        saved = service.page(query).getList().getFirst();
        assertThat(saved.getSeatLimit()).isEqualTo(25);
        assertThat(saved.getStorageLimitBytes()).isEqualTo(2147483648L);

        raw.update("UPDATE crm_tenant SET expires_at = CURRENT_TIMESTAMP - INTERVAL '1 day' WHERE tenant_id = 2");
        query.setKeyword("other");
        assertThat(service.page(query).getTotal()).isZero();
        query.setStatus("expired");
        assertThat(service.page(query).getList().getFirst().isExpired()).isTrue();
        query.setKeyword("%");
        assertThat(service.page(query).getTotal()).isZero();
        raw.update("INSERT INTO crm_tenant (tenant_id, tenant_code, name) SELECT 1000+i, 'demo-'||i, 'Demo' FROM generate_series(1, 201) i");
        query.setKeyword("demo-");
        query.setStatus(null);
        query.setLimit(20);
        query.setPage(11);
        var page = service.page(query);
        assertThat(page.getTotal()).isEqualTo(201);
        assertThat(page.getList()).extracting(CrmTenant::getTenantCode).containsExactly("demo-1");
    }
}
