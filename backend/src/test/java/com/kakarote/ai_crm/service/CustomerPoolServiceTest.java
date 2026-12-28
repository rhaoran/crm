package com.kakarote.ai_crm.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;
import com.kakarote.ai_crm.common.auth.DataPermissionContext;
import com.kakarote.ai_crm.common.exception.BusinessException;
import com.kakarote.ai_crm.common.tenant.TenantContextHolder;
import com.kakarote.ai_crm.config.MybatisPlusConfig;
import com.kakarote.ai_crm.config.TenantSqlSupport;
import com.kakarote.ai_crm.config.auth.GlobalDataPermissionHandler;
import com.kakarote.ai_crm.entity.BO.CustomerPoolQueryBO;
import com.kakarote.ai_crm.entity.PO.Customer;
import com.kakarote.ai_crm.mapper.ChatSessionMapper;
import com.kakarote.ai_crm.mapper.CustomerMapper;
import com.kakarote.ai_crm.mapper.CustomerPoolLifecycleMapper;
import com.kakarote.ai_crm.mapper.CustomerPoolMapper;
import com.kakarote.ai_crm.service.impl.ChatServiceImpl;
import com.kakarote.ai_crm.utils.UserUtil;
import org.h2.jdbcx.JdbcDataSource;
import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import java.util.List;
import java.util.HashMap;
import java.util.UUID;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class CustomerPoolServiceTest {
    final CustomerPoolMapper mapper = mock(CustomerPoolMapper.class);
    final CustomerMapper customers = mock(CustomerMapper.class);
    final ChatSessionMapper chats = mock(ChatSessionMapper.class);
    final IGlobalSearchIndexService index = mock(IGlobalSearchIndexService.class);
    final PermissionService permissionsService = mock(PermissionService.class);
    final CustomerPoolService service = new CustomerPoolService(mapper, customers, chats, index, permissionsService);
    @AfterEach void clear() { TenantContextHolder.clear(); }

    @Test void invalidBatchDoesNotAccessDatabase() {
        assertThatThrownBy(() -> service.claim(List.of())).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.claim(List.of(-1L))).isInstanceOf(BusinessException.class);
        verifyNoInteractions(mapper, index);
    }

    @Test void missingTenantFailsClosed() {
        assertThatThrownBy(() -> service.query(new CustomerPoolQueryBO())).isInstanceOf(BusinessException.class);
        verifyNoInteractions(mapper);
    }

    @Test void claimDeduplicatesSortsAndWritesAuditInCurrentTenant() {
        TenantContextHolder.restore(new TenantContextHolder.Context(7L, 8L));
        try (var user = mockStatic(UserUtil.class)) {
            user.when(UserUtil::getUserId).thenReturn(9L);
            when(mapper.claim(anyLong(), eq(7L), eq(9L))).thenReturn(1);
            when(chats.insertEmptyCustomerSession(anyLong(), eq(7L), anyLong(), eq(9L))).thenReturn(1);
            assertThat(service.claim(List.of(20L, 10L, 20L))).isEqualTo(2);
            var order = inOrder(mapper);
            order.verify(mapper).claim(10L, 7L, 9L);
            order.verify(mapper).logClaim(anyLong(), eq(10L), eq(7L), eq(9L));
            order.verify(mapper).claim(20L, 7L, 9L);
            order.verify(mapper).logClaim(anyLong(), eq(20L), eq(7L), eq(9L));
            verify(index).refreshCustomerIndex(10L);
            verify(index).refreshCustomerIndex(20L);
            verify(chats).insertEmptyCustomerSession(anyLong(), eq(7L), eq(10L), eq(9L));
            verify(chats).insertEmptyCustomerSession(anyLong(), eq(7L), eq(20L), eq(9L));
        }
    }

    @Test void staleOrForeignCustomerRejectsClaimWithoutAudit() {
        TenantContextHolder.restore(new TenantContextHolder.Context(7L, 8L));
        try (var user = mockStatic(UserUtil.class)) {
            user.when(UserUtil::getUserId).thenReturn(9L);
            assertThatThrownBy(() -> service.claim(List.of(10L))).isInstanceOf(BusinessException.class);
            verify(mapper, never()).logClaim(anyLong(), anyLong(), anyLong(), anyLong());
            verifyNoInteractions(index);
        }
    }

    @Test void closedCustomerRejectsReturnWithoutAuditOrIndexChanges() {
        TenantContextHolder.restore(new TenantContextHolder.Context(7L, 8L));
        try (var user = mockStatic(UserUtil.class)) {
            user.when(UserUtil::getUserId).thenReturn(9L);
            var customer = new Customer();
            customer.setStage("closed");
            when(customers.selectById(10L)).thenReturn(customer);

            assertThatThrownBy(() -> service.returnToPool(10L))
                    .isInstanceOf(BusinessException.class)
                    .hasMessage("已成交的客户不能退回公海池");
            verifyNoInteractions(mapper, index);
        }
    }

    @Test void lifecycleQueriesRemainTenantScopedWhenParsedByMyBatis() throws Exception {
        var configuration = new MybatisConfiguration();
        var mapperName = CustomerPoolLifecycleMapper.class.getName();
        var xml = new ClassPathResource("mapper/CustomerPoolLifecycleMapper.xml");
        try (var input = xml.getInputStream(); var tenant = TenantContextHolder.use(7L, 8L)) {
            new XMLMapperBuilder(input, configuration, xml.getPath(), configuration.getSqlFragments()).parse();
            var params = new HashMap<String, Object>();
            params.put("customerId", 10L);
            params.put("tenantId", 7L);
            params.put("now", java.time.LocalDateTime.of(2026, 7, 1, 0, 0));
            params.put("afterId", 0L);
            params.put("limit", 1);
            params.put("ownerId", 9L);
            for (String operation : List.of("findDueCycles", "returnIfOverdue")) {
                String sql = configuration.getMappedStatement(mapperName + "." + operation).getBoundSql(params).getSql();
                assertThat(TenantSqlSupport.interceptor().parserSingle(sql, null)).contains("c.tenant_id = 7");
            }
        }
    }

    @Test void returnUsesExistingRowAndRespectsStageTenantAndOwnerScope() throws Exception {
        var dataSource = new JdbcDataSource();
        dataSource.setURL("jdbc:h2:mem:" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1;MODE=PostgreSQL");
        var jdbc = new JdbcTemplate(dataSource);
        jdbc.execute("CREATE ALIAS CLOCK_TIMESTAMP FOR \"java.time.LocalDateTime.now()\"");
        jdbc.execute("""
                CREATE TABLE crm_customer (
                    customer_id BIGINT PRIMARY KEY, tenant_id BIGINT, company_name VARCHAR(100),
                    stage VARCHAR(20), status SMALLINT, owner_id BIGINT,
                    pool_status VARCHAR(20) DEFAULT 'assigned', pool_entered_at TIMESTAMP,
                    claimed_at TIMESTAMP, update_user_id BIGINT, update_time TIMESTAMP,
                    legal_representative VARCHAR, primary_contact_phone VARCHAR, unified_social_credit_code VARCHAR,
                    industry VARCHAR, address VARCHAR, province_code VARCHAR, city_code VARCHAR,
                    district_code VARCHAR, intent_level VARCHAR, source VARCHAR
                )
                """);
        jdbc.execute("""
                CREATE TABLE crm_customer_pool_log (
                    id BIGINT PRIMARY KEY, tenant_id BIGINT, customer_id BIGINT,
                    action VARCHAR(20), operator_id BIGINT, to_owner_id BIGINT
                )
                """);
        jdbc.execute("""
                CREATE TABLE crm_chat_session (
                    session_id BIGINT PRIMARY KEY, tenant_id BIGINT NOT NULL, user_id BIGINT NOT NULL,
                    customer_id BIGINT, title VARCHAR(100), app_code VARCHAR(50), pinned BOOLEAN,
                    status INTEGER, create_time TIMESTAMP, update_time TIMESTAMP, pinned_time TIMESTAMP,
                    agent_id BIGINT, employee_id BIGINT, relation_id BIGINT, product_id BIGINT,
                    candidate_id BIGINT, project_id BIGINT, project_task_id BIGINT
                )
                """);
        jdbc.execute("CREATE TABLE crm_chat_message (message_id BIGINT PRIMARY KEY, session_id BIGINT)");
        jdbc.update("""
                INSERT INTO crm_customer (customer_id, tenant_id, company_name, stage, status, owner_id)
                VALUES (10, 7, 'In progress', 'proposal', 1, 9), (11, 7, 'Won', 'closed', 1, 9),
                       (12, 8, 'Other enterprise', 'lead', 1, 9), (13, 7, 'Other owner', 'lead', 1, 8),
                       (14, 7, 'Previously claimed', 'negotiation', 1, 9)
                """);
        jdbc.update("UPDATE crm_customer SET claimed_at = TIMESTAMP '2025-01-02 00:00:00' WHERE customer_id = 14");
        jdbc.update("""
                INSERT INTO crm_chat_session (session_id, tenant_id, user_id, customer_id, create_time, update_time)
                VALUES (100, 7, 9, 10, TIMESTAMP '2025-01-01 00:00:00', TIMESTAMP '2099-01-01 00:00:00'),
                       (101, 7, 9, 14, TIMESTAMP '2025-01-01 00:00:00', TIMESTAMP '2099-01-01 00:00:00')
                """);
        jdbc.update("INSERT INTO crm_chat_message (message_id, session_id) VALUES (201, 100)");
        var scopeService = mock(DataPermissionService.class);
        when(scopeService.createContext("customer")).thenReturn(DataPermissionContext.users(List.of(9L)));
        var permissions = new GlobalDataPermissionHandler();
        @SuppressWarnings("unchecked")
        ObjectProvider<DataPermissionService> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(scopeService);
        ReflectionTestUtils.setField(permissions, "dataPermissionServiceProvider", provider);
        var configuration = new MybatisConfiguration();
        configuration.addMapper(CustomerMapper.class);
        configuration.addMapper(CustomerPoolMapper.class);
        configuration.addMapper(ChatSessionMapper.class);
        var factory = new MybatisSqlSessionFactoryBean();
        factory.setDataSource(dataSource);
        factory.setConfiguration(configuration);
        factory.setPlugins(new MybatisPlusConfig().mybatisPlusInterceptor(permissions));

        try (var session = factory.getObject().openSession(true);
             var tenant = TenantContextHolder.use(7L, 8L);
             var user = mockStatic(UserUtil.class)) {
            user.when(UserUtil::getUserId).thenReturn(9L);
            var customerMapper = session.getMapper(CustomerMapper.class);
            var poolMapper = session.getMapper(CustomerPoolMapper.class);
            var sessionMapper = session.getMapper(ChatSessionMapper.class);
            var pool = new CustomerPoolService(poolMapper, customerMapper, sessionMapper, index, permissionsService);
            var chatService = new ChatServiceImpl();
            ReflectionTestUtils.setField(chatService, "customerMapper", customerMapper);
            ReflectionTestUtils.setField(chatService, "chatSessionMapper", sessionMapper);
            pool.returnToPool(10L);
            assertThat(poolMapper.countPublic(7L)).isEqualTo(1);
            assertThat(pool.query(new CustomerPoolQueryBO()).getRecords())
                    .singleElement().satisfies(row -> assertThat(row).containsEntry("customerId", "10"));
            assertThat(customerMapper.returnToPool(10L, 7L, 9L, "closed", false)).isZero();
            assertThat(customerMapper.returnToPool(11L, 7L, 9L, "closed", false)).isZero();
            assertThat(customerMapper.returnToPool(12L, 8L, 9L, "closed", true)).isZero();
            assertThat(customerMapper.returnToPool(13L, 7L, 9L, "closed", true)).isZero();
            when(scopeService.createContext("customer")).thenReturn(DataPermissionContext.all());
            assertThat(customerMapper.returnToPool(13L, 7L, 9L, "closed", false)).isZero();
            when(scopeService.createContext("customer")).thenReturn(DataPermissionContext.users(List.of(9L)));
            assertThat(jdbc.queryForList("SELECT customer_id FROM crm_customer WHERE owner_id IS NULL", Long.class))
                    .containsExactly(10L);
            assertThat(jdbc.queryForList("SELECT customer_id FROM crm_customer_pool_log WHERE action = 'return'", Long.class))
                    .containsExactly(10L);
            assertThat(pool.claim(List.of(10L))).isEqualTo(1);
            assertThat(pool.query(new CustomerPoolQueryBO()).getRecords()).isEmpty();
            assertThat(jdbc.queryForObject("SELECT owner_id FROM crm_customer WHERE customer_id = 10", Long.class))
                    .isEqualTo(9L);
            assertThat(jdbc.queryForObject("SELECT stage FROM crm_customer WHERE customer_id = 10", String.class))
                    .isEqualTo("lead");

            Long claimedSessionId = chatService.openCustomerSession(10L).getSessionId();
            assertThat(claimedSessionId).isNotEqualTo(100L);
            assertThat(chatService.openCustomerSession(10L).getSessionId()).isEqualTo(claimedSessionId);
            assertThat(jdbc.queryForList("SELECT session_id FROM crm_chat_message", Long.class))
                    .containsExactly(100L);

            pool.returnToPool(10L);
            assertThat(pool.claim(List.of(10L))).isEqualTo(1);
            assertThat(chatService.openCustomerSession(10L).getSessionId()).isNotIn(100L, claimedSessionId);

            Long legacyClaimSessionId = chatService.openCustomerSession(14L).getSessionId();
            assertThat(legacyClaimSessionId).isNotEqualTo(101L);
            assertThat(chatService.openCustomerSession(14L).getSessionId()).isEqualTo(legacyClaimSessionId);
            assertThatThrownBy(() -> chatService.openCustomerSession(12L)).isInstanceOf(BusinessException.class);
            assertThatThrownBy(() -> chatService.openCustomerSession(13L)).isInstanceOf(BusinessException.class);
        }
    }
}
