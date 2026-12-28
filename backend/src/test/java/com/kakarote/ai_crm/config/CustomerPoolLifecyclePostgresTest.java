package com.kakarote.ai_crm.config;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;
import com.kakarote.ai_crm.common.auth.DataPermissionContext;
import com.kakarote.ai_crm.common.exception.BusinessException;
import com.kakarote.ai_crm.common.tenant.TenantFileAspect;
import com.kakarote.ai_crm.common.tenant.TenantContextHolder;
import com.kakarote.ai_crm.config.auth.GlobalDataPermissionHandler;
import com.kakarote.ai_crm.entity.BO.CustomerPoolQueryBO;
import com.kakarote.ai_crm.entity.BO.LoginUser;
import com.kakarote.ai_crm.entity.PO.ManagerUser;
import com.kakarote.ai_crm.entity.VO.ScheduleVO;
import com.kakarote.ai_crm.mapper.ChatSessionMapper;
import com.kakarote.ai_crm.mapper.ContactMapper;
import com.kakarote.ai_crm.mapper.CrmTenantMapper;
import com.kakarote.ai_crm.mapper.CustomFieldMapper;
import com.kakarote.ai_crm.mapper.CustomerMapper;
import com.kakarote.ai_crm.mapper.CustomerCloseApprovalMapper;
import com.kakarote.ai_crm.mapper.CustomerPoolLifecycleMapper;
import com.kakarote.ai_crm.mapper.CustomerPoolMapper;
import com.kakarote.ai_crm.mapper.CustomerTagMapper;
import com.kakarote.ai_crm.mapper.GlobalSearchIndexMapper;
import com.kakarote.ai_crm.mapper.KnowledgeMapper;
import com.kakarote.ai_crm.mapper.ManageUserMapper;
import com.kakarote.ai_crm.mapper.ScheduleMapper;
import com.kakarote.ai_crm.mapper.TaskMapper;
import com.kakarote.ai_crm.mapper.TenantFileObjectMapper;
import com.kakarote.ai_crm.service.CustomerCloseApprovalService;
import com.kakarote.ai_crm.service.CustomerPoolLifecycleScheduler;
import com.kakarote.ai_crm.service.CustomerPoolLifecycleService;
import com.kakarote.ai_crm.service.CustomerPoolService;
import com.kakarote.ai_crm.service.DataPermissionService;
import com.kakarote.ai_crm.service.FileStorageService;
import com.kakarote.ai_crm.service.ITaskService;
import com.kakarote.ai_crm.service.ICustomerService;
import com.kakarote.ai_crm.service.PermissionService;
import com.kakarote.ai_crm.service.TenantFileService;
import com.kakarote.ai_crm.service.impl.CustomFieldServiceImpl;
import com.kakarote.ai_crm.service.impl.CustomerServiceImpl;
import com.kakarote.ai_crm.service.impl.GlobalSearchIndexServiceImpl;
import com.kakarote.ai_crm.service.impl.LocalFileStorageService;
import com.kakarote.ai_crm.service.impl.ScheduleServiceImpl;
import com.kakarote.ai_crm.utils.UserUtil;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.FlywayException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.aop.aspectj.annotation.AspectJProxyFactory;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.support.TransactionTemplate;

import javax.sql.DataSource;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Runs the real scheduler and calendar/pool queries against a disposable PostgreSQL database. */
@EnabledIfSystemProperty(named = "saas.pg.verify", matches = "true")
class CustomerPoolLifecyclePostgresTest {
    private static final long TENANT_ID = 1L;
    private static final long OWNER_ID = 950002L;
    private static final long OTHER_USER_ID = 950003L;
    private static final long CUSTOMER_ID = 950001L;
    private static final String CUSTOMER_NAME = "公海池流程测试客户";
    @TempDir
    Path uploads;

    @Test
    void claimWithoutInteractionCreatesOwnerReminderAndReturnsAtThreeMonths() throws Exception {
        Class<?> pgClass = Class.forName("io.zonky.test.db.postgres.embedded.EmbeddedPostgres");
        Object builder = pgClass.getMethod("builder").invoke(null);
        builder.getClass().getMethod("setLocaleConfig", String.class, String.class).invoke(builder, "locale", "C");
        builder.getClass().getMethod("setLocaleConfig", String.class, String.class).invoke(builder, "encoding", "UTF-8");
        try (AutoCloseable postgres = (AutoCloseable) builder.getClass().getMethod("start").invoke(builder)) {
            DataSource source = (DataSource) pgClass.getMethod("getPostgresDatabase").invoke(postgres);
            JdbcTemplate jdbc = new JdbcTemplate(source);
            initialize(jdbc);
            verifyExistingApprovalMigration(source, jdbc);

            DataPermissionService access = mock(DataPermissionService.class);
            when(access.createContextByPermission("schedule:view"))
                    .thenAnswer(call -> DataPermissionContext.users(List.of(UserUtil.getUserId())));
            when(access.createContext("customer"))
                    .thenAnswer(call -> DataPermissionContext.users(List.of(UserUtil.getUserId())));
            SqlSessionTemplate sql = sessionFactory(source, access);
            var customerMapper = sql.getMapper(CustomerMapper.class);
            var poolMapper = sql.getMapper(CustomerPoolMapper.class);
            var scheduleMapper = sql.getMapper(ScheduleMapper.class);
            var lifecycleMapper = sql.getMapper(CustomerPoolLifecycleMapper.class);
            var searchIndex = searchIndex(sql);
            var transactionManager = new DataSourceTransactionManager(source);
            var pool = transactional(CustomerPoolService.class, new CustomerPoolService(poolMapper, customerMapper,
                    sql.getMapper(ChatSessionMapper.class), searchIndex, mock(PermissionService.class)), transactionManager);
            var worker = transactional(CustomerPoolLifecycleService.class,
                    new CustomerPoolLifecycleService(lifecycleMapper, searchIndex), transactionManager);
            var schedule = new ScheduleServiceImpl();
            ReflectionTestUtils.setField(schedule, "baseMapper", scheduleMapper);
            ReflectionTestUtils.setField(schedule, "dataPermissionService", access);
            var schedulerMapper = mock(CustomerPoolLifecycleMapper.class, delegatesTo(lifecycleMapper));
            var scheduler = new CustomerPoolLifecycleScheduler(sql.getMapper(CrmTenantMapper.class), schedulerMapper, worker);

            assertThat(asUser(OWNER_ID, () -> pool.claim(List.of(CUSTOMER_ID)))).isEqualTo(1);
            assertThat(jdbc.queryForObject("SELECT stage FROM crm_customer WHERE customer_id = ?", String.class, CUSTOMER_ID))
                    .isEqualTo("lead");
            assertThat(jdbc.queryForObject("SELECT owner_id FROM crm_customer WHERE customer_id = ?", Long.class, CUSTOMER_ID))
                    .isEqualTo(OWNER_ID);
            assertThat(jdbc.queryForObject("""
                    SELECT COUNT(*) FROM crm_chat_session s JOIN crm_chat_message m ON m.session_id = s.session_id
                    WHERE s.tenant_id = ? AND s.customer_id = ?
                    """, Long.class, TENANT_ID, CUSTOMER_ID)).isZero();
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM crm_follow_up WHERE customer_id = ?", Long.class, CUSTOMER_ID))
                    .isZero();

            LocalDateTime claimedAt = jdbc.queryForObject("SELECT claimed_at FROM crm_customer WHERE customer_id = ?",
                    LocalDateTime.class, CUSTOMER_ID);
            LocalDateTime dueAt = claimedAt.plusMonths(3);
            LocalDateTime reminderAt = dueAt.minusWeeks(1);
            runAt(scheduler, schedulerMapper, reminderAt.minusSeconds(1));
            assertThat(reminders(schedule, OWNER_ID)).isEmpty();

            runAt(scheduler, schedulerMapper, reminderAt);
            runAt(scheduler, schedulerMapper, reminderAt.plusMinutes(15));
            assertThat(reminders(schedule, OWNER_ID)).singleElement().satisfies(item -> {
                assertThat(item.getTitle()).isEqualTo("客户跟进提醒");
                assertThat(item.getCreateUserId()).isEqualTo(OWNER_ID);
                assertThat(item.getDescription()).contains(CUSTOMER_NAME);
            });
            assertThat(jdbc.queryForObject("SELECT start_time FROM crm_schedule WHERE customer_id = ?",
                    LocalDateTime.class, CUSTOMER_ID)).isEqualTo(reminderAt);
            assertThat(reminders(schedule, OTHER_USER_ID)).isEmpty();
            assertThat(poolRows(pool)).isEmpty();

            runAt(scheduler, schedulerMapper, dueAt.minusSeconds(1));
            assertThat(poolRows(pool)).isEmpty();
            runAt(scheduler, schedulerMapper, dueAt);
            runAt(scheduler, schedulerMapper, dueAt.plusMinutes(15));
            assertThat(poolRows(pool)).singleElement().satisfies(row -> {
                assertThat(row).containsEntry("customerId", String.valueOf(CUSTOMER_ID));
                assertThat(row).containsEntry("companyName", CUSTOMER_NAME);
            });
            assertThat(jdbc.queryForObject("SELECT owner_id FROM crm_customer WHERE customer_id = ?", Long.class, CUSTOMER_ID))
                    .isNull();
            assertThat(jdbc.queryForList("SELECT action FROM crm_customer_pool_log WHERE customer_id = ? ORDER BY id",
                    String.class, CUSTOMER_ID)).containsExactly("claim", "reminder", "auto_return");
            assertThat(reminders(schedule, OWNER_ID)).hasSize(1);
            System.out.printf("Customer %s: claimed %s, owner's reminder %s, returned %s%n",
                    CUSTOMER_ID, claimedAt, reminderAt, dueAt);

            var customers = new CustomerServiceImpl();
            ReflectionTestUtils.setField(customers, "baseMapper", customerMapper);
            ReflectionTestUtils.setField(customers, "customerPoolMapper", poolMapper);
            ReflectionTestUtils.setField(customers, "globalSearchIndexService", searchIndex);
            ReflectionTestUtils.setField(customers, "taskService", mock(ITaskService.class));
            var customerService = transactional(CustomerServiceImpl.class, customers, transactionManager);
            verifyStageLossReturnsImmediately(jdbc, pool, customerService);
            verifyProductInterests(jdbc, customerMapper, customerService);
            verifyCloseApproval(jdbc, sql, transactionManager, customerService);
        }
    }

    private void verifyCloseApproval(JdbcTemplate jdbc, SqlSessionTemplate sql,
                                     DataSourceTransactionManager transactions, CustomerServiceImpl customers) throws Exception {
        long customerId = 950008L;
        long cancelledCustomerId = 950009L;
        jdbc.update("""
                INSERT INTO crm_customer (customer_id, tenant_id, company_name, stage, owner_id, status)
                VALUES (?, 1, '合同审批测试客户', 'negotiation', ?, 1),
                       (?, 1, '审批撤销测试客户', 'lead', ?, 1)
                """, customerId, OWNER_ID, cancelledCustomerId, OWNER_ID);
        jdbc.update("INSERT INTO crm_tenant (tenant_id, tenant_code, name, owner_user_id) VALUES (2, 'contract-test', '审批隔离测试', 950010)");
        jdbc.update("""
                INSERT INTO manager_user (user_id, tenant_id, username, realname, password, status, create_time)
                VALUES (950010, 2, 'admin', '另一企业管理员', 'test-only', 1, CURRENT_TIMESTAMP)
                """);

        var tenantFiles = transactional(TenantFileService.class, new TenantFileService(sql.getMapper(TenantFileObjectMapper.class),
                sql.getMapper(CrmTenantMapper.class)), transactions);
        var localStorage = new LocalFileStorageService();
        ReflectionTestUtils.setField(localStorage, "uploadPath", uploads.toString());
        var storageProxy = new AspectJProxyFactory(localStorage);
        storageProxy.addAspect(new TenantFileAspect(tenantFiles));
        FileStorageService storage = storageProxy.getProxy();
        var approvals = transactional(CustomerCloseApprovalService.class, new CustomerCloseApprovalService(
                sql.getMapper(CustomerCloseApprovalMapper.class), sql.getMapper(CustomerMapper.class),
                sql.getMapper(ManageUserMapper.class), mock(ICustomerService.class), storage,
                tenantFiles, new TransactionTemplate(transactions)), transactions);

        assertThatThrownBy(() -> asUser(OWNER_ID, () -> {
            customers.updateStage(customerId, "closed");
            return null;
        })).isInstanceOf(BusinessException.class).hasMessageContaining("客户合同");
        assertThatThrownBy(() -> asUser(OWNER_ID, () -> approvals.submit(customerId, null)))
                .isInstanceOf(BusinessException.class).hasMessageContaining("请上传客户合同");
        byte[] bytes = "%PDF-1.7\n客户合同".getBytes(StandardCharsets.UTF_8);
        var contract = new MockMultipartFile("contract", "客户合同.pdf", "application/pdf", bytes);
        var request = asUser(OWNER_ID, () -> approvals.submit(customerId, contract));
        assertThat(request.status()).isEqualTo("pending");
        assertThat(asUser(OWNER_ID, () -> approvals.latest(customerId))).isEqualTo(request);
        assertThat(jdbc.queryForObject("SELECT stage FROM crm_customer WHERE customer_id = ?", String.class, customerId))
                .isEqualTo("negotiation");
        assertThatThrownBy(() -> asUser(OWNER_ID, () -> approvals.submit(customerId, contract)))
                .isInstanceOf(BusinessException.class).hasMessageContaining("已有待审批");
        assertThatThrownBy(() -> asUser(OWNER_ID, () -> approvals.review(request.approvalId(), true, null)))
                .isInstanceOf(BusinessException.class).hasMessageContaining("仅 admin");
        assertThatThrownBy(() -> asUser(OWNER_ID, () -> approvals.download(request.approvalId())))
                .isInstanceOf(BusinessException.class).hasMessageContaining("仅 admin");
        assertThat(asUser(2L, 950010L, "admin", () -> approvals.pending(1).getList())).isEmpty();
        assertThatThrownBy(() -> asUser(2L, 950010L, "admin", () -> approvals.review(request.approvalId(), true, null)))
                .isInstanceOf(BusinessException.class).hasMessageContaining("不存在");

        String key = jdbc.queryForObject("SELECT contract_key FROM crm_customer_close_approval WHERE approval_id = ?",
                String.class, request.approvalId());
        assertThatThrownBy(() -> asUser(OWNER_ID, () -> tenantFiles.readKey(key))).isInstanceOf(BusinessException.class);
        assertThat(asUser(1L, () -> approvals.pending(1).getList())).containsExactly(request);
        var savedFile = asUser(1L, () -> approvals.download(request.approvalId()));
        try (var input = savedFile.stream()) {
            assertThat(savedFile.filename()).isEqualTo("客户合同.pdf");
            assertThat(input.readAllBytes()).containsExactly(bytes);
        }
        assertThat(asUser(1L, () -> approvals.review(request.approvalId(), false, "请补齐签字页")).status()).isEqualTo("rejected");
        assertThat(jdbc.queryForObject("SELECT stage FROM crm_customer WHERE customer_id = ?", String.class, customerId))
                .isEqualTo("negotiation");
        var resubmitted = asUser(OWNER_ID, () -> approvals.submit(customerId, contract));
        assertThat(asUser(1L, () -> approvals.review(resubmitted.approvalId(), true, null)).status()).isEqualTo("approved");
        assertThat(jdbc.queryForObject("SELECT stage FROM crm_customer WHERE customer_id = ?", String.class, customerId))
                .isEqualTo("closed");

        var cancelled = asUser(OWNER_ID, () -> approvals.submit(cancelledCustomerId, contract));
        jdbc.update("UPDATE crm_customer SET owner_id = NULL, pool_status = 'public' WHERE customer_id = ?", cancelledCustomerId);
        assertThatThrownBy(() -> asUser(1L, () -> approvals.review(cancelled.approvalId(), true, null)))
                .isInstanceOf(BusinessException.class).hasMessageContaining("已失效");
        assertThat(asUser(1L, () -> approvals.pending(1).getList())).isEmpty();
    }

    private void verifyProductInterests(JdbcTemplate jdbc, CustomerMapper mapper, CustomerServiceImpl customers) {
        long id = 950005L;
        jdbc.update("""
                INSERT INTO crm_customer (customer_id, tenant_id, company_name, stage, owner_id, status)
                VALUES (?, ?, '产品意向测试客户', 'negotiation', ?, 1)
                """, id, TENANT_ID, OWNER_ID);
        assertThat(asUser(OWNER_ID, () -> mapper.getCustomerById(id).getProductInterests())).isEmpty();

        var choices = List.of("private_deployment", "agent_delivery");
        assertThat(asUser(OWNER_ID, () -> customers.updateProductInterests(id, choices)))
                .containsExactlyElementsOf(choices);
        assertThat(asUser(OWNER_ID, () -> mapper.getCustomerById(id).getProductInterests()))
                .containsExactlyElementsOf(choices);
        assertThatThrownBy(() -> asUser(OTHER_USER_ID, () -> customers.updateProductInterests(id, List.of())))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> asUser(OWNER_ID, () -> customers.updateProductInterests(id, List.of("unknown"))))
                .isInstanceOf(BusinessException.class);

        jdbc.update("UPDATE crm_customer SET stage = 'proposal' WHERE customer_id = ?", id);
        assertThatThrownBy(() -> asUser(OWNER_ID, () -> customers.updateProductInterests(id, List.of())))
                .isInstanceOf(BusinessException.class);
        assertThat(asUser(OWNER_ID, () -> mapper.getCustomerById(id).getProductInterests()))
                .containsExactlyElementsOf(choices);
        jdbc.update("UPDATE crm_customer SET stage = 'negotiation' WHERE customer_id = ?", id);
        asUser(OWNER_ID, () -> customers.updateProductInterests(id, List.of()));
        assertThat(asUser(OWNER_ID, () -> mapper.getCustomerById(id).getProductInterests())).isEmpty();
        System.out.printf("Customer %s: product interests persisted, protected by stage and owner, and cleared%n", id);
    }

    private void verifyStageLossReturnsImmediately(JdbcTemplate jdbc, CustomerPoolService pool, CustomerServiceImpl customers) {
        long lostId = 950004L;
        jdbc.update("""
                INSERT INTO crm_customer (customer_id, tenant_id, company_name, stage, owner_id,
                                          pool_status, status, imported_via_excel)
                VALUES (?, ?, '流失退回测试客户', 'negotiation', ?, 'assigned', 1, TRUE)
                """, lostId, TENANT_ID, OWNER_ID);
        assertThatThrownBy(() -> asUser(OTHER_USER_ID, () -> {
            customers.updateStage(lostId, "lost");
            return null;
        })).isInstanceOf(BusinessException.class);
        asUser(OWNER_ID, () -> {
            customers.updateStage(lostId, "lost");
            return null;
        });
        assertThat(jdbc.queryForObject("SELECT stage FROM crm_customer WHERE customer_id = ?", String.class, lostId))
                .isEqualTo("lost");
        assertThat(jdbc.queryForObject("SELECT owner_id FROM crm_customer WHERE customer_id = ?", Long.class, lostId))
                .isNull();
        assertThat(jdbc.queryForList("SELECT action FROM crm_customer_pool_log WHERE customer_id = ?", String.class, lostId))
                .containsExactly("lost_return");
        var query = new CustomerPoolQueryBO();
        query.setKeyword("流失退回测试客户");
        assertThat(asUser(OWNER_ID, () -> pool.query(query)).getRecords()).singleElement()
                .satisfies(row -> assertThat(row).containsEntry("customerId", String.valueOf(lostId)));
        assertThat(asUser(OTHER_USER_ID, () -> pool.claim(List.of(lostId)))).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT stage FROM crm_customer WHERE customer_id = ?", String.class, lostId))
                .isEqualTo("lead");
        System.out.printf("Customer %s: marking lost returned it immediately and reclaim reset stage to lead%n", lostId);
    }

    private void initialize(JdbcTemplate jdbc) throws Exception {
        jdbc.execute(Files.readString(Path.of("..", "database_init_all.sql")));
        for (String migration : List.of("V49__saas_tenant_isolation.sql", "V50__tenant_file_ownership_and_references.sql",
                "V51__customer_pool.sql", "V52__rename_qualified_customer_stage.sql", "V53__customer_pool_follow_up.sql",
                "V54__customer_product_interests.sql", "V55__customer_close_approval.sql")) {
            jdbc.execute(new ClassPathResource("db/migration/" + migration).getContentAsString(StandardCharsets.UTF_8));
        }
        jdbc.update("""
                INSERT INTO manager_user (user_id, tenant_id, username, realname, password, status, create_time)
                VALUES (?, ?, 'pool-test-owner', '测试负责人', 'test-only', 1, CURRENT_TIMESTAMP),
                       (?, ?, 'pool-test-other', '测试同事', 'test-only', 1, CURRENT_TIMESTAMP)
                """, OWNER_ID, TENANT_ID, OTHER_USER_ID, TENANT_ID);
        jdbc.update("""
                INSERT INTO crm_customer (customer_id, tenant_id, company_name, stage, pool_status, status)
                VALUES (?, ?, ?, 'qualified', 'public', 1)
                """, CUSTOMER_ID, TENANT_ID, CUSTOMER_NAME);
    }

    private void verifyExistingApprovalMigration(DataSource source, JdbcTemplate jdbc) {
        jdbc.update("""
                INSERT INTO crm_customer_close_approval (
                    approval_id, tenant_id, customer_id, company_name, applicant_id, applicant_name,
                    contract_key, contract_name, status, submitted_at
                )
                VALUES (950011, ?, ?, ?, ?, 'pool-test-owner', 'previous.pdf', 'previous.pdf', 'approved', CURRENT_TIMESTAMP)
                """, TENANT_ID, CUSTOMER_ID, CUSTOMER_NAME, OWNER_ID);
        jdbc.execute("DROP INDEX idx_customer_close_approval_queue");

        Flyway flyway = Flyway.configure().dataSource(source).locations("classpath:db/migration")
                .baselineVersion("54").baselineOnMigrate(true).target("55")
                .callbacks(new CustomerCloseApprovalMigrationCallback()).load();
        String tableOidSql = "SELECT 'crm_customer_close_approval'::regclass::oid::text";
        String existingTableOid = jdbc.queryForObject(tableOidSql, String.class);
        jdbc.execute("ALTER TABLE crm_customer_close_approval ADD COLUMN incompatible_test_field TEXT");
        assertThatThrownBy(flyway::migrate).isInstanceOf(FlywayException.class)
                .hasStackTraceContaining("已有成交审批表的结构与 V55 不一致");
        assertThat(jdbc.queryForObject(tableOidSql, String.class)).isEqualTo(existingTableOid);
        assertThat(jdbc.queryForObject("SELECT to_regnamespace('crm_v55_approval_adoption') IS NULL",
                Boolean.class)).isTrue();
        jdbc.execute("ALTER TABLE crm_customer_close_approval DROP COLUMN incompatible_test_field");

        assertThat(flyway.migrate().migrationsExecuted).isEqualTo(1);
        assertThat(jdbc.queryForObject(tableOidSql, String.class)).isEqualTo(existingTableOid);
        assertThat(jdbc.queryForObject("SELECT status FROM crm_customer_close_approval WHERE approval_id = 950011",
                String.class)).isEqualTo("approved");
        assertThat(jdbc.queryForObject("SELECT to_regclass('idx_customer_close_approval_queue') IS NOT NULL",
                Boolean.class)).isTrue();
        assertThat(jdbc.queryForObject("SELECT success FROM flyway_schema_history WHERE version = '55'",
                Boolean.class)).isTrue();
        assertThat(flyway.migrate().migrationsExecuted).isZero();
    }

    private SqlSessionTemplate sessionFactory(DataSource source, DataPermissionService access) throws Exception {
        var configuration = new MybatisConfiguration();
        configuration.setMapUnderscoreToCamelCase(true);
        for (Class<?> mapper : List.of(CustomerMapper.class, CustomerPoolMapper.class, ChatSessionMapper.class,
                CustomerPoolLifecycleMapper.class, CrmTenantMapper.class, ScheduleMapper.class, CustomerTagMapper.class,
                ContactMapper.class, TaskMapper.class, KnowledgeMapper.class, ManageUserMapper.class,
                GlobalSearchIndexMapper.class, CustomFieldMapper.class, CustomerCloseApprovalMapper.class,
                TenantFileObjectMapper.class)) {
            configuration.addMapper(mapper);
        }
        var permissions = new GlobalDataPermissionHandler();
        var beans = new StaticListableBeanFactory(Map.of("dataPermissionService", access));
        ReflectionTestUtils.setField(permissions, "dataPermissionServiceProvider", beans.getBeanProvider(DataPermissionService.class));
        var factory = new MybatisSqlSessionFactoryBean();
        factory.setDataSource(source);
        factory.setConfiguration(configuration);
        factory.setPlugins(new MybatisPlusConfig().mybatisPlusInterceptor(permissions));
        factory.setMapperLocations(new ClassPathResource("mapper/CustomerPoolLifecycleMapper.xml"),
                new ClassPathResource("mapper/ScheduleMapper.xml"), new ClassPathResource("mapper/GlobalSearchIndexMapper.xml"),
                new ClassPathResource("mapper/CustomerTagMapper.xml"), new ClassPathResource("mapper/CustomerMapper.xml"));
        return new SqlSessionTemplate(factory.getObject());
    }

    private GlobalSearchIndexServiceImpl searchIndex(SqlSessionTemplate sql) {
        var service = new GlobalSearchIndexServiceImpl();
        ReflectionTestUtils.setField(service, "baseMapper", sql.getMapper(GlobalSearchIndexMapper.class));
        ReflectionTestUtils.setField(service, "customerMapper", sql.getMapper(CustomerMapper.class));
        ReflectionTestUtils.setField(service, "customerTagMapper", sql.getMapper(CustomerTagMapper.class));
        ReflectionTestUtils.setField(service, "contactMapper", sql.getMapper(ContactMapper.class));
        ReflectionTestUtils.setField(service, "taskMapper", sql.getMapper(TaskMapper.class));
        ReflectionTestUtils.setField(service, "scheduleMapper", sql.getMapper(ScheduleMapper.class));
        ReflectionTestUtils.setField(service, "knowledgeMapper", sql.getMapper(KnowledgeMapper.class));
        ReflectionTestUtils.setField(service, "manageUserMapper", sql.getMapper(ManageUserMapper.class));
        var fields = new CustomFieldServiceImpl();
        ReflectionTestUtils.setField(fields, "baseMapper", sql.getMapper(CustomFieldMapper.class));
        ReflectionTestUtils.setField(service, "customFieldService", fields);
        return service;
    }

    private static <T> T transactional(Class<T> type, T target, DataSourceTransactionManager manager) {
        var proxy = new ProxyFactory(target);
        proxy.setProxyTargetClass(true);
        proxy.addAdvice(new TransactionInterceptor(manager, new AnnotationTransactionAttributeSource()));
        return type.cast(proxy.getProxy());
    }

    private static void runAt(CustomerPoolLifecycleScheduler scheduler, CustomerPoolLifecycleMapper clock,
                              LocalDateTime time) {
        doReturn(time).when(clock).currentTime();
        scheduler.run();
    }

    private static <T> T asUser(long userId, Supplier<T> action) {
        return asUser(TENANT_ID, userId, userId == 1L ? "admin" : "pool-test-owner", action);
    }

    private static <T> T asUser(long tenantId, long userId, String username, Supplier<T> action) {
        var login = new LoginUser();
        var user = new ManagerUser();
        user.setUserId(userId);
        user.setUsername(username);
        login.setUser(user);
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(login, null, List.of()));
        try (var scope = TenantContextHolder.use(tenantId, tenantId == TENANT_ID ? 1L : userId)) {
            return action.get();
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    private static List<ScheduleVO> reminders(ScheduleServiceImpl schedule, long userId) {
        return asUser(userId, () -> schedule.getMySchedules("all")).stream()
                .filter(item -> Long.valueOf(CUSTOMER_ID).equals(item.getCustomerId()))
                .toList();
    }

    private static List<Map<String, Object>> poolRows(CustomerPoolService pool) {
        var query = new CustomerPoolQueryBO();
        query.setKeyword(CUSTOMER_NAME);
        return asUser(OWNER_ID, () -> pool.query(query)).getRecords();
    }
}
