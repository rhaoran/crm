-- 悟空 AI CRM：V1–V48 合并升级脚本（含 V9_1，共 49 份源迁移）
-- 修订 r2：补齐缺失唯一键，并恢复 V2–V5 已登记但缺失的结构。
-- 生成日期：2026-12-08；目标：PostgreSQL 17 / public schema。
-- 来源：backend/src/main/resources/db/migration；原迁移文件保持不变。
--
-- 使用方法：
--   1. 备份目标库，并停止正在启动/运行的 CRM 后端，避免与 Flyway 并发升级。
--   2. 在 Navicat 等客户端选择已有基础表的 wk_ai_crm 数据库，UTF-8 整份执行本文件。
--   3. 成功提交后重新启动后端；无需另跑 V1–V48 或关闭 Flyway。
--   上次执行失败的查询会话，先单独执行 ROLLBACK;，再重新整份执行本文件。
--
-- 适用范围：已有 CRM 基础表（包括 manager_*）的库；兼容已经导入新版建表 SQL、
--            但 Flyway 迁移进度落后的情况。V1 是占位基线，本文件不用于全新空库初始化。
-- 执行行为：按数值版本顺序升级；跳过 Flyway 已成功执行且校验一致的版本；
--            未完成版本成功后登记原文件的 Flyway checksum，失败则整份事务回滚。
--            再次执行时不会重跑已完成迁移，也不会覆盖既有迁移 checksum。
-- 原迁移中的业务变更仍然保留：例如未执行过的 V3 会重置菜单授权，V28 会移除
-- crm_customer.contract_amount / revenue 旧列及其系统字段配置，V36–V38 会修正默认配置。
-- 已在隔离 PostgreSQL 17.2 验证：旧基础库升级、已有新版表且 Flyway 到 V5 的库升级、
-- 重复执行、Flyway 10.10.0 校验、checksum 异常拦截、空库拦截与 V48 故障整体回滚。
-- 修订验证还覆盖：manager_* 缺主键、当前库实际结构快照、V2–V5 结构与历史不一致。
--
-- 合并时的兼容处理（仅限本文件）：
--   manager_* 缺主键/唯一键时：先检查 NULL 和重复 ID，再补齐可用于 ON CONFLICT 的键。
--   已登记 V2–V5 但结构缺失时：恢复部门表/部门 ID 类型、data_scope、客户冗余字段和 token 字段；
--   不重新分配现有用户部门，不清空授权；V3 已登记且菜单表为空时只补默认菜单。
--   V2 部门种子、V8 日程菜单、V26 编辑菜单：同一 ID 已存在时保留现有记录。
--   V6 建表/建索引、V7 增加字段：增加 IF NOT EXISTS。
--   V9_1 当前只含注释；前置阶段在缺失时创建 update_timestamp()，供后续触发器使用。
-- 源迁移后续若有修改，须重新整理本文件；checksum 不一致时会主动中止。
-- 此文件位于 resources/sql，不能放入 db/migration 让 Flyway 自动扫描。

BEGIN;
SET LOCAL search_path TO public, pg_catalog;
SET LOCAL lock_timeout = '15s';
SET LOCAL statement_timeout = '15min';
SELECT pg_advisory_xact_lock(hashtext('wk_ai_crm_migrate_v1_to_v48'));

-- 先确认基础表齐全，避免对错误的数据库或空库执行增量迁移。
DO $wk_check_base$
DECLARE missing_tables TEXT;
BEGIN
    SELECT string_agg(name, ', ' ORDER BY name) INTO missing_tables
    FROM unnest(ARRAY['crm_ai_agent', 'crm_chat_attachment', 'crm_chat_message', 'crm_chat_session', 'crm_contact', 'crm_contact_tag', 'crm_custom_field', 'crm_customer', 'crm_customer_tag', 'crm_customer_team', 'crm_follow_up', 'crm_knowledge', 'crm_knowledge_tag', 'crm_operation_log', 'crm_system_config', 'crm_task', 'manager_menu', 'manager_role', 'manager_role_menu', 'manager_user', 'manager_user_role']) AS required(name)
    WHERE to_regclass(format('public.%I', name)) IS NULL;
    IF missing_tables IS NOT NULL THEN
        RAISE EXCEPTION '缺少 CRM 基础表：%。V1 只是基线占位，请先准备正确的基础库。', missing_tables;
    END IF;
END;
$wk_check_base$;

CREATE TABLE IF NOT EXISTS public.flyway_schema_history (
    installed_rank INTEGER NOT NULL PRIMARY KEY,
    version VARCHAR(50),
    description VARCHAR(200) NOT NULL,
    type VARCHAR(20) NOT NULL,
    script VARCHAR(1000) NOT NULL,
    checksum INTEGER,
    installed_by VARCHAR(100) NOT NULL,
    installed_on TIMESTAMP NOT NULL DEFAULT now(),
    execution_time INTEGER NOT NULL,
    success BOOLEAN NOT NULL
);
CREATE INDEX IF NOT EXISTS flyway_schema_history_s_idx ON public.flyway_schema_history (success);
LOCK TABLE public.flyway_schema_history IN EXCLUSIVE MODE;

CREATE TEMP TABLE _wk_v1_v48_manifest (
    execution_order INTEGER PRIMARY KEY,
    version TEXT NOT NULL UNIQUE,
    description TEXT NOT NULL,
    script TEXT NOT NULL,
    checksum INTEGER NOT NULL,
    sql_payload TEXT
) ON COMMIT DROP;

-- 每个段落保留源文件名，便于定位执行失败的版本。
INSERT INTO pg_temp._wk_v1_v48_manifest
    (execution_order, version, description, script, checksum, sql_payload)
VALUES
-- ===== V1__baseline.sql =====
(1, '1', 'baseline', 'V1__baseline.sql', 828068469, NULL),

-- ===== V2__create_manager_dept.sql =====
(2, '2', 'create manager dept', 'V2__create_manager_dept.sql', 427607217, $wk_source_v2$
-- 部门表
CREATE TABLE IF NOT EXISTS manager_dept (
    dept_id    BIGINT NOT NULL,
    dept_name  VARCHAR(100) NOT NULL,
    parent_id  BIGINT DEFAULT 0,
    sort_order INTEGER DEFAULT 0,
    create_time TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (dept_id)
);

CREATE INDEX IF NOT EXISTS idx_dept_parent_id ON manager_dept (parent_id);

COMMENT ON TABLE manager_dept IS '部门表';
COMMENT ON COLUMN manager_dept.dept_id IS '部门ID';
COMMENT ON COLUMN manager_dept.dept_name IS '部门名称';
COMMENT ON COLUMN manager_dept.parent_id IS '上级部门ID，0为根部门';
COMMENT ON COLUMN manager_dept.sort_order IS '排序号';
COMMENT ON COLUMN manager_dept.create_time IS '创建时间';

INSERT INTO "manager_dept" ("dept_id", "dept_name", "parent_id", "sort_order", "create_time") VALUES (2027208167634780162, '总经办', 0, 0, '2026-02-27 10:24:25.521') ON CONFLICT (dept_id) DO NOTHING;

-- 修改 manager_user.dept_id 为 BIGINT，与 manager_dept.dept_id 类型一致
ALTER TABLE manager_user ALTER COLUMN dept_id TYPE BIGINT;

-- 将所有用户默认分配到总经办
UPDATE "manager_user" SET "dept_id" = 2027208167634780162;
$wk_source_v2$),

-- ===== V3__role_permission_menu.sql =====
(3, '3', 'role permission menu', 'V3__role_permission_menu.sql', -192393247, $wk_source_v3$
-- 1. manager_role_menu 加 data_scope 列（存储数据范围 1-5）
ALTER TABLE manager_role_menu ADD COLUMN IF NOT EXISTS data_scope INTEGER;

-- 2. 清空旧数据
DELETE FROM manager_role_menu;
DELETE FROM manager_menu;

-- 3. 按系统功能插入完整菜单数据
--    模块: type=3, parentId=0
--    操作: type=5, parentId=模块ID

-- ========== 客户管理 (1000) ==========
INSERT INTO manager_menu (menu_id, parent_id, realm, realm_name, type) VALUES (1000, 0, 'customer', '客户管理', 3);
INSERT INTO manager_menu (menu_id, parent_id, realm, realm_name, type) VALUES (1001, 1000, 'customer:create', '新建', 5);
INSERT INTO manager_menu (menu_id, parent_id, realm, realm_name, type) VALUES (1002, 1000, 'customer:view', '查看', 5);
INSERT INTO manager_menu (menu_id, parent_id, realm, realm_name, type) VALUES (1003, 1000, 'customer:edit', '编辑', 5);
INSERT INTO manager_menu (menu_id, parent_id, realm, realm_name, type) VALUES (1004, 1000, 'customer:delete', '删除', 5);
INSERT INTO manager_menu (menu_id, parent_id, realm, realm_name, type) VALUES (1005, 1000, 'customer:change_stage', '变更阶段', 5);
INSERT INTO manager_menu (menu_id, parent_id, realm, realm_name, type) VALUES (1006, 1000, 'customer:transfer', '转移', 5);
INSERT INTO manager_menu (menu_id, parent_id, realm, realm_name, type) VALUES (1007, 1000, 'customer:import', '导入', 5);
INSERT INTO manager_menu (menu_id, parent_id, realm, realm_name, type) VALUES (1008, 1000, 'customer:export', '导出', 5);

-- ========== 联系人管理 (1100) ==========
INSERT INTO manager_menu (menu_id, parent_id, realm, realm_name, type) VALUES (1100, 0, 'contact', '联系人管理', 3);
INSERT INTO manager_menu (menu_id, parent_id, realm, realm_name, type) VALUES (1101, 1100, 'contact:create', '新建', 5);
INSERT INTO manager_menu (menu_id, parent_id, realm, realm_name, type) VALUES (1102, 1100, 'contact:view', '查看', 5);
INSERT INTO manager_menu (menu_id, parent_id, realm, realm_name, type) VALUES (1103, 1100, 'contact:edit', '编辑', 5);
INSERT INTO manager_menu (menu_id, parent_id, realm, realm_name, type) VALUES (1104, 1100, 'contact:delete', '删除', 5);
INSERT INTO manager_menu (menu_id, parent_id, realm, realm_name, type) VALUES (1105, 1100, 'contact:set_primary', '设为主要联系人', 5);

-- ========== 任务管理 (1200) ==========
INSERT INTO manager_menu (menu_id, parent_id, realm, realm_name, type) VALUES (1200, 0, 'task', '任务管理', 3);
INSERT INTO manager_menu (menu_id, parent_id, realm, realm_name, type) VALUES (1201, 1200, 'task:create', '新建', 5);
INSERT INTO manager_menu (menu_id, parent_id, realm, realm_name, type) VALUES (1202, 1200, 'task:view', '查看', 5);
INSERT INTO manager_menu (menu_id, parent_id, realm, realm_name, type) VALUES (1203, 1200, 'task:edit', '编辑', 5);
INSERT INTO manager_menu (menu_id, parent_id, realm, realm_name, type) VALUES (1204, 1200, 'task:delete', '删除', 5);
INSERT INTO manager_menu (menu_id, parent_id, realm, realm_name, type) VALUES (1205, 1200, 'task:update_status', '变更状态', 5);

-- ========== 跟进记录 (1300) ==========
INSERT INTO manager_menu (menu_id, parent_id, realm, realm_name, type) VALUES (1300, 0, 'followup', '跟进记录', 3);
INSERT INTO manager_menu (menu_id, parent_id, realm, realm_name, type) VALUES (1301, 1300, 'followup:create', '新建', 5);
INSERT INTO manager_menu (menu_id, parent_id, realm, realm_name, type) VALUES (1302, 1300, 'followup:view', '查看', 5);
INSERT INTO manager_menu (menu_id, parent_id, realm, realm_name, type) VALUES (1303, 1300, 'followup:delete', '删除', 5);

-- ========== 知识库 (1400) ==========
INSERT INTO manager_menu (menu_id, parent_id, realm, realm_name, type) VALUES (1400, 0, 'knowledge', '知识库', 3);
INSERT INTO manager_menu (menu_id, parent_id, realm, realm_name, type) VALUES (1401, 1400, 'knowledge:upload', '上传', 5);
INSERT INTO manager_menu (menu_id, parent_id, realm, realm_name, type) VALUES (1402, 1400, 'knowledge:view', '查看', 5);
INSERT INTO manager_menu (menu_id, parent_id, realm, realm_name, type) VALUES (1403, 1400, 'knowledge:delete', '删除', 5);
INSERT INTO manager_menu (menu_id, parent_id, realm, realm_name, type) VALUES (1404, 1400, 'knowledge:download', '下载', 5);

-- ========== AI 对话 (1500) ==========
INSERT INTO manager_menu (menu_id, parent_id, realm, realm_name, type) VALUES (1500, 0, 'chat', 'AI 对话', 3);
INSERT INTO manager_menu (menu_id, parent_id, realm, realm_name, type) VALUES (1501, 1500, 'chat:session', '会话管理', 5);
INSERT INTO manager_menu (menu_id, parent_id, realm, realm_name, type) VALUES (1502, 1500, 'chat:send', '发送消息', 5);

-- ========== AI Agent (1600) ==========
INSERT INTO manager_menu (menu_id, parent_id, realm, realm_name, type) VALUES (1600, 0, 'agent', 'AI Agent', 3);
INSERT INTO manager_menu (menu_id, parent_id, realm, realm_name, type) VALUES (1601, 1600, 'agent:create', '新建', 5);
INSERT INTO manager_menu (menu_id, parent_id, realm, realm_name, type) VALUES (1602, 1600, 'agent:edit', '编辑', 5);
INSERT INTO manager_menu (menu_id, parent_id, realm, realm_name, type) VALUES (1603, 1600, 'agent:delete', '删除', 5);

-- ========== 用户管理 (1700) ==========
INSERT INTO manager_menu (menu_id, parent_id, realm, realm_name, type) VALUES (1700, 0, 'user', '用户管理', 3);
INSERT INTO manager_menu (menu_id, parent_id, realm, realm_name, type) VALUES (1701, 1700, 'user:create', '新建', 5);
INSERT INTO manager_menu (menu_id, parent_id, realm, realm_name, type) VALUES (1702, 1700, 'user:edit', '编辑', 5);
INSERT INTO manager_menu (menu_id, parent_id, realm, realm_name, type) VALUES (1703, 1700, 'user:delete', '删除', 5);
INSERT INTO manager_menu (menu_id, parent_id, realm, realm_name, type) VALUES (1704, 1700, 'user:status', '启用/禁用', 5);

-- ========== 部门管理 (1800) ==========
INSERT INTO manager_menu (menu_id, parent_id, realm, realm_name, type) VALUES (1800, 0, 'dept', '部门管理', 3);
INSERT INTO manager_menu (menu_id, parent_id, realm, realm_name, type) VALUES (1801, 1800, 'dept:create', '新建', 5);
INSERT INTO manager_menu (menu_id, parent_id, realm, realm_name, type) VALUES (1802, 1800, 'dept:edit', '编辑', 5);
INSERT INTO manager_menu (menu_id, parent_id, realm, realm_name, type) VALUES (1803, 1800, 'dept:delete', '删除', 5);

-- ========== 角色管理 (1900) ==========
INSERT INTO manager_menu (menu_id, parent_id, realm, realm_name, type) VALUES (1900, 0, 'role', '角色管理', 3);
INSERT INTO manager_menu (menu_id, parent_id, realm, realm_name, type) VALUES (1901, 1900, 'role:create', '新建', 5);
INSERT INTO manager_menu (menu_id, parent_id, realm, realm_name, type) VALUES (1902, 1900, 'role:edit', '编辑', 5);
INSERT INTO manager_menu (menu_id, parent_id, realm, realm_name, type) VALUES (1903, 1900, 'role:delete', '删除', 5);
INSERT INTO manager_menu (menu_id, parent_id, realm, realm_name, type) VALUES (1904, 1900, 'role:permission', '分配权限', 5);
INSERT INTO manager_menu (menu_id, parent_id, realm, realm_name, type) VALUES (1905, 1900, 'role:user', '分配用户', 5);

-- ========== 系统配置 (2000) ==========
INSERT INTO manager_menu (menu_id, parent_id, realm, realm_name, type) VALUES (2000, 0, 'config', '系统配置', 3);
INSERT INTO manager_menu (menu_id, parent_id, realm, realm_name, type) VALUES (2001, 2000, 'config:ai', 'AI 配置', 5);
INSERT INTO manager_menu (menu_id, parent_id, realm, realm_name, type) VALUES (2002, 2000, 'config:storage', '存储配置', 5);
INSERT INTO manager_menu (menu_id, parent_id, realm, realm_name, type) VALUES (2003, 2000, 'config:knowledge', '知识库配置', 5);

-- ========== 自定义字段 (2100) ==========
INSERT INTO manager_menu (menu_id, parent_id, realm, realm_name, type) VALUES (2100, 0, 'customField', '自定义字段', 3);
INSERT INTO manager_menu (menu_id, parent_id, realm, realm_name, type) VALUES (2101, 2100, 'customField:create', '新建', 5);
INSERT INTO manager_menu (menu_id, parent_id, realm, realm_name, type) VALUES (2102, 2100, 'customField:edit', '编辑', 5);
INSERT INTO manager_menu (menu_id, parent_id, realm, realm_name, type) VALUES (2103, 2100, 'customField:delete', '删除', 5);
$wk_source_v3$),

-- ===== V4__customer_denormalize.sql =====
(4, '4', 'customer denormalize', 'V4__customer_denormalize.sql', 1502311944, $wk_source_v4$
-- ============================================
-- V4: 客户表冗余字段 (主联系人信息、联系人数、标签)
-- 优化列表查询性能，消除N+1子查询
-- ============================================

-- 1. 添加冗余字段
ALTER TABLE crm_customer ADD COLUMN IF NOT EXISTS primary_contact_name VARCHAR(100);
ALTER TABLE crm_customer ADD COLUMN IF NOT EXISTS primary_contact_phone VARCHAR(50);
ALTER TABLE crm_customer ADD COLUMN IF NOT EXISTS primary_contact_position VARCHAR(100);
ALTER TABLE crm_customer ADD COLUMN IF NOT EXISTS contact_count INTEGER DEFAULT 0;
ALTER TABLE crm_customer ADD COLUMN IF NOT EXISTS tag_names TEXT DEFAULT '';

COMMENT ON COLUMN crm_customer.primary_contact_name IS '主联系人姓名(冗余)';
COMMENT ON COLUMN crm_customer.primary_contact_phone IS '主联系人电话(冗余)';
COMMENT ON COLUMN crm_customer.primary_contact_position IS '主联系人职位(冗余)';
COMMENT ON COLUMN crm_customer.contact_count IS '联系人数量(冗余)';
COMMENT ON COLUMN crm_customer.tag_names IS '标签名称逗号分隔(冗余)';

-- 2. 从现有数据回填
UPDATE crm_customer c SET
    primary_contact_name = sub.name,
    primary_contact_phone = sub.phone,
    primary_contact_position = sub.position
FROM (
    SELECT DISTINCT ON (customer_id) customer_id, name, phone, position
    FROM crm_contact
    WHERE is_primary = 1 AND status = 1
    ORDER BY customer_id, create_time DESC
) sub
WHERE c.customer_id = sub.customer_id;

UPDATE crm_customer c SET
    contact_count = sub.cnt
FROM (
    SELECT customer_id, COUNT(*) AS cnt
    FROM crm_contact
    WHERE status = 1
    GROUP BY customer_id
) sub
WHERE c.customer_id = sub.customer_id;

UPDATE crm_customer c SET
    tag_names = sub.names
FROM (
    SELECT customer_id, STRING_AGG(tag_name, ',' ORDER BY create_time) AS names
    FROM crm_customer_tag
    GROUP BY customer_id
) sub
WHERE c.customer_id = sub.customer_id;
$wk_source_v4$),

-- ===== V5__token_usage_tracking.sql =====
(5, '5', 'token usage tracking', 'V5__token_usage_tracking.sql', 866435122, $wk_source_v5$
-- ============================================
-- V5: AI Token 用量追踪
-- 添加 prompt/completion tokens 细粒度字段
-- 添加索引优化统计查询
-- ============================================

-- 1. 添加细粒度 token 字段
ALTER TABLE crm_chat_message ADD COLUMN IF NOT EXISTS prompt_tokens INT DEFAULT 0;
ALTER TABLE crm_chat_message ADD COLUMN IF NOT EXISTS completion_tokens INT DEFAULT 0;

COMMENT ON COLUMN crm_chat_message.prompt_tokens IS '输入token数';
COMMENT ON COLUMN crm_chat_message.completion_tokens IS '输出token数';

-- 2. 添加索引优化统计查询
CREATE INDEX IF NOT EXISTS idx_chat_message_role ON crm_chat_message (role);
CREATE INDEX IF NOT EXISTS idx_chat_session_user_create ON crm_chat_session (user_id, create_time);
$wk_source_v5$),

-- ===== V6__create_schedule.sql =====
(6, '6', 'create schedule', 'V6__create_schedule.sql', 130447237, $wk_source_v6$
-- 日程安排表
CREATE TABLE IF NOT EXISTS crm_schedule (
    schedule_id    BIGINT PRIMARY KEY,
    title          VARCHAR(255) NOT NULL,
    description    TEXT,
    start_time     TIMESTAMP NOT NULL,
    end_time       TIMESTAMP,
    type           VARCHAR(20) DEFAULT 'meeting',
    customer_id    BIGINT,
    contact_id     BIGINT,
    location       VARCHAR(255),
    create_user_id BIGINT,
    create_time    TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    update_time    TIMESTAMP DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_schedule_start ON crm_schedule(start_time);
CREATE INDEX IF NOT EXISTS idx_schedule_customer ON crm_schedule(customer_id);
CREATE INDEX IF NOT EXISTS idx_schedule_user ON crm_schedule(create_user_id);
$wk_source_v6$),

-- ===== V7__task_type_participants.sql =====
(7, '7', 'task type participants', 'V7__task_type_participants.sql', 1282806668, $wk_source_v7$
-- Add task_type and participant_names columns to crm_task
ALTER TABLE crm_task ADD COLUMN IF NOT EXISTS task_type VARCHAR(50);
ALTER TABLE crm_task ADD COLUMN IF NOT EXISTS participant_names TEXT;
$wk_source_v7$),

-- ===== V8__add_schedule_menu.sql =====
(8, '8', 'add schedule menu', 'V8__add_schedule_menu.sql', 380871694, $wk_source_v8$
-- 补充日程安排模块的菜单数据（V6 创建了 crm_schedule 表但遗漏了菜单项）
-- 使用 2200 段，避免与现有菜单 ID 冲突

-- ========== 日程安排 (2200) ==========
INSERT INTO manager_menu (menu_id, parent_id, realm, realm_name, type) VALUES (2200, 0, 'schedule', '日程安排', 3) ON CONFLICT (menu_id) DO NOTHING;
INSERT INTO manager_menu (menu_id, parent_id, realm, realm_name, type) VALUES (2201, 2200, 'schedule:create', '新建', 5) ON CONFLICT (menu_id) DO NOTHING;
INSERT INTO manager_menu (menu_id, parent_id, realm, realm_name, type) VALUES (2202, 2200, 'schedule:view', '查看', 5) ON CONFLICT (menu_id) DO NOTHING;
INSERT INTO manager_menu (menu_id, parent_id, realm, realm_name, type) VALUES (2203, 2200, 'schedule:edit', '编辑', 5) ON CONFLICT (menu_id) DO NOTHING;
INSERT INTO manager_menu (menu_id, parent_id, realm, realm_name, type) VALUES (2204, 2200, 'schedule:delete', '删除', 5) ON CONFLICT (menu_id) DO NOTHING;
$wk_source_v8$),

-- ===== V9__backend_access_error_log.sql =====
(9, '9', 'backend access error log', 'V9__backend_access_error_log.sql', 1423947551, $wk_source_v9$
CREATE TABLE IF NOT EXISTS crm_access_log (
    log_id BIGINT NOT NULL,
    user_id BIGINT,
    username VARCHAR(100),
    method VARCHAR(16) NOT NULL,
    request_uri VARCHAR(500) NOT NULL,
    query_string TEXT,
    request_headers TEXT,
    request_body TEXT,
    response_body TEXT,
    status_code INTEGER,
    business_code INTEGER,
    success BOOLEAN NOT NULL DEFAULT FALSE,
    ip_address VARCHAR(64),
    user_agent VARCHAR(500),
    trace_id VARCHAR(64) NOT NULL,
    cost_ms BIGINT,
    request_truncated BOOLEAN NOT NULL DEFAULT FALSE,
    response_truncated BOOLEAN NOT NULL DEFAULT FALSE,
    result_response BOOLEAN NOT NULL DEFAULT FALSE,
    create_time TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (log_id)
);

CREATE TABLE IF NOT EXISTS crm_error_log (
    error_id BIGINT NOT NULL,
    access_log_id BIGINT NOT NULL,
    user_id BIGINT,
    trace_id VARCHAR(64) NOT NULL,
    exception_name VARCHAR(500),
    error_message TEXT,
    stack_trace TEXT,
    create_time TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (error_id)
);

CREATE INDEX IF NOT EXISTS idx_access_log_create_time ON crm_access_log (create_time);
CREATE INDEX IF NOT EXISTS idx_access_log_trace_id ON crm_access_log (trace_id);
CREATE INDEX IF NOT EXISTS idx_access_log_user_time ON crm_access_log (user_id, create_time);

CREATE INDEX IF NOT EXISTS idx_error_log_create_time ON crm_error_log (create_time);
CREATE INDEX IF NOT EXISTS idx_error_log_trace_id ON crm_error_log (trace_id);
CREATE INDEX IF NOT EXISTS idx_error_log_user_time ON crm_error_log (user_id, create_time);
CREATE INDEX IF NOT EXISTS idx_error_log_access_log_id ON crm_error_log (access_log_id);

COMMENT ON TABLE crm_access_log IS 'Backend HTTP access log';
COMMENT ON TABLE crm_error_log IS 'Backend system exception log';
COMMENT ON COLUMN crm_access_log.request_body IS 'Sanitized request body, truncated at the application limit';
COMMENT ON COLUMN crm_access_log.response_body IS 'Sanitized Result response summary only';
COMMENT ON COLUMN crm_access_log.result_response IS 'Whether response_body came from unified Result JSON';
COMMENT ON COLUMN crm_error_log.access_log_id IS 'Related crm_access_log.log_id';
$wk_source_v9$),

-- ===== V9_1__create_update_timestamp_function.sql =====
(10, '9.1', 'create update timestamp function', 'V9_1__create_update_timestamp_function.sql', -1873060958, NULL),

-- ===== V10__create_relation.sql =====
(11, '10', 'create relation', 'V10__create_relation.sql', 1651264854, $wk_source_v10$
CREATE TABLE IF NOT EXISTS crm_relation (
    relation_id BIGINT NOT NULL,
    name VARCHAR(100) NOT NULL,
    avatar VARCHAR(500),
    phone VARCHAR(50),
    wechat VARCHAR(100),
    email VARCHAR(100),
    relation_type VARCHAR(50) DEFAULT 'other',
    company VARCHAR(255),
    customer_id BIGINT,
    remark TEXT,
    source VARCHAR(50) NOT NULL DEFAULT 'manual',
    source_customer_id BIGINT,
    source_contact_id BIGINT,
    status SMALLINT DEFAULT 1,
    create_user_id BIGINT,
    update_user_id BIGINT,
    create_time TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    update_time TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (relation_id)
);

CREATE INDEX IF NOT EXISTS idx_relation_owner
    ON crm_relation (create_user_id, status);

CREATE INDEX IF NOT EXISTS idx_relation_customer_id
    ON crm_relation (customer_id);

CREATE INDEX IF NOT EXISTS idx_relation_source_contact
    ON crm_relation (source_contact_id, create_user_id);

CREATE INDEX IF NOT EXISTS idx_relation_name
    ON crm_relation (name);

DROP TRIGGER IF EXISTS trg_relation_update_time ON crm_relation;
CREATE TRIGGER trg_relation_update_time
    BEFORE UPDATE ON crm_relation
    FOR EACH ROW EXECUTE FUNCTION update_timestamp();

COMMENT ON TABLE crm_relation IS 'External relation records';
COMMENT ON COLUMN crm_relation.customer_id IS 'Linked customer ID';
$wk_source_v10$),

-- ===== V11__create_product.sql =====
(12, '11', 'create product', 'V11__create_product.sql', 379528719, $wk_source_v11$
CREATE TABLE IF NOT EXISTS crm_product_category (
    category_id BIGINT NOT NULL,
    parent_id BIGINT NOT NULL DEFAULT 0,
    category_name VARCHAR(100) NOT NULL,
    category_path VARCHAR(500) NOT NULL,
    level SMALLINT NOT NULL DEFAULT 1,
    sort_order INTEGER NOT NULL DEFAULT 0,
    status SMALLINT NOT NULL DEFAULT 1,
    del_flag SMALLINT NOT NULL DEFAULT 0,
    create_user_id BIGINT,
    update_user_id BIGINT,
    create_time TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    update_time TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (category_id)
);

CREATE INDEX IF NOT EXISTS idx_product_category_parent
    ON crm_product_category (parent_id, sort_order, category_id)
    WHERE del_flag = 0;

CREATE UNIQUE INDEX IF NOT EXISTS uk_product_category_parent_name
    ON crm_product_category (parent_id, category_name)
    WHERE del_flag = 0;

DROP TRIGGER IF EXISTS trg_product_category_update_time ON crm_product_category;
CREATE TRIGGER trg_product_category_update_time
    BEFORE UPDATE ON crm_product_category
    FOR EACH ROW EXECUTE FUNCTION update_timestamp();

CREATE TABLE IF NOT EXISTS crm_product (
    product_id BIGINT NOT NULL,
    product_name VARCHAR(255) NOT NULL,
    product_code VARCHAR(100),
    main_image VARCHAR(500),
    category_id BIGINT,
    product_type VARCHAR(50) NOT NULL DEFAULT 'goods',
    unit VARCHAR(50),
    standard_price NUMERIC(18, 2),
    cost_price NUMERIC(18, 2),
    owner_id BIGINT NOT NULL,
    status VARCHAR(20) NOT NULL DEFAULT 'active',
    description TEXT,
    del_flag SMALLINT NOT NULL DEFAULT 0,
    create_user_id BIGINT,
    update_user_id BIGINT,
    create_time TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    update_time TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (product_id)
);

CREATE UNIQUE INDEX IF NOT EXISTS uk_product_code
    ON crm_product (product_code)
    WHERE del_flag = 0 AND product_code IS NOT NULL AND product_code <> '';

CREATE INDEX IF NOT EXISTS idx_product_owner
    ON crm_product (owner_id, status, update_time DESC)
    WHERE del_flag = 0;

CREATE INDEX IF NOT EXISTS idx_product_category
    ON crm_product (category_id)
    WHERE del_flag = 0;

CREATE INDEX IF NOT EXISTS idx_product_status
    ON crm_product (status)
    WHERE del_flag = 0;

DROP TRIGGER IF EXISTS trg_product_update_time ON crm_product;
CREATE TRIGGER trg_product_update_time
    BEFORE UPDATE ON crm_product
    FOR EACH ROW EXECUTE FUNCTION update_timestamp();

INSERT INTO crm_product_category (
    category_id,
    parent_id,
    category_name,
    category_path,
    level,
    sort_order,
    status,
    del_flag,
    create_user_id,
    update_user_id,
    create_time,
    update_time
) VALUES (
    1,
    0,
    '未分类',
    '未分类',
    1,
    0,
    1,
    0,
    1,
    1,
    CURRENT_TIMESTAMP,
    CURRENT_TIMESTAMP
) ON CONFLICT (category_id) DO NOTHING;

COMMENT ON TABLE crm_product IS 'Product catalog';
COMMENT ON TABLE crm_product_category IS 'Product categories';
COMMENT ON COLUMN crm_product.status IS 'active=enabled, inactive=disabled';
$wk_source_v11$),

-- ===== V12__create_project.sql =====
(13, '12', 'create project', 'V12__create_project.sql', -1656488941, $wk_source_v12$
CREATE TABLE IF NOT EXISTS crm_project (
    project_id BIGINT NOT NULL,
    name VARCHAR(255) NOT NULL,
    description TEXT,
    status VARCHAR(32) NOT NULL DEFAULT 'NOT_STARTED',
    owner_id BIGINT,
    customer_id BIGINT,
    customer_name VARCHAR(255),
    start_date TIMESTAMP,
    due_date TIMESTAMP,
    create_user_id BIGINT,
    update_user_id BIGINT,
    create_time TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (project_id)
);

CREATE INDEX IF NOT EXISTS idx_crm_project_update_time ON crm_project(update_time DESC);
CREATE INDEX IF NOT EXISTS idx_crm_project_owner_id ON crm_project(owner_id);
CREATE INDEX IF NOT EXISTS idx_crm_project_customer_id ON crm_project(customer_id);
CREATE INDEX IF NOT EXISTS idx_crm_project_status ON crm_project(status);

DROP TRIGGER IF EXISTS trg_project_update_time ON crm_project;
CREATE TRIGGER trg_project_update_time
    BEFORE UPDATE ON crm_project
    FOR EACH ROW EXECUTE FUNCTION update_timestamp();

CREATE TABLE IF NOT EXISTS crm_project_lane (
    lane_id BIGINT NOT NULL,
    project_id BIGINT NOT NULL,
    name VARCHAR(100) NOT NULL,
    code VARCHAR(64),
    sort_order INTEGER NOT NULL DEFAULT 0,
    system_flag BOOLEAN NOT NULL DEFAULT FALSE,
    create_user_id BIGINT,
    update_user_id BIGINT,
    create_time TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (lane_id)
);

CREATE INDEX IF NOT EXISTS idx_crm_project_lane_project_order
    ON crm_project_lane(project_id, sort_order);

DROP TRIGGER IF EXISTS trg_project_lane_update_time ON crm_project_lane;
CREATE TRIGGER trg_project_lane_update_time
    BEFORE UPDATE ON crm_project_lane
    FOR EACH ROW EXECUTE FUNCTION update_timestamp();

CREATE TABLE IF NOT EXISTS crm_project_task (
    task_id BIGINT NOT NULL,
    project_id BIGINT NOT NULL,
    lane_id BIGINT,
    title VARCHAR(255) NOT NULL,
    description TEXT,
    status VARCHAR(32) NOT NULL DEFAULT 'TODO',
    due_date TIMESTAMP,
    owner_id BIGINT,
    owner_name VARCHAR(100),
    priority VARCHAR(32) NOT NULL DEFAULT 'MEDIUM',
    customer_id BIGINT,
    customer_name VARCHAR(255),
    generated_by_ai BOOLEAN NOT NULL DEFAULT FALSE,
    ai_source_text TEXT,
    create_user_id BIGINT,
    update_user_id BIGINT,
    create_time TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (task_id)
);

CREATE INDEX IF NOT EXISTS idx_crm_project_task_project_lane
    ON crm_project_task(project_id, lane_id);
CREATE INDEX IF NOT EXISTS idx_crm_project_task_owner
    ON crm_project_task(owner_id);
CREATE INDEX IF NOT EXISTS idx_crm_project_task_due_date
    ON crm_project_task(due_date);

DROP TRIGGER IF EXISTS trg_project_task_update_time ON crm_project_task;
CREATE TRIGGER trg_project_task_update_time
    BEFORE UPDATE ON crm_project_task
    FOR EACH ROW EXECUTE FUNCTION update_timestamp();

COMMENT ON TABLE crm_project IS 'Project board';
COMMENT ON TABLE crm_project_lane IS 'Project board lanes';
COMMENT ON TABLE crm_project_task IS 'Project board tasks';
$wk_source_v12$),

-- ===== V13__create_mail.sql =====
(14, '13', 'create mail', 'V13__create_mail.sql', 695919807, $wk_source_v13$
CREATE TABLE IF NOT EXISTS crm_mail_account (
    account_id BIGINT NOT NULL,
    user_id BIGINT NOT NULL,
    provider VARCHAR(32) NOT NULL,
    auth_type VARCHAR(32) NOT NULL,
    email_address VARCHAR(255) NOT NULL,
    display_name VARCHAR(255),
    imap_host VARCHAR(255),
    imap_port INTEGER,
    imap_ssl BOOLEAN DEFAULT TRUE,
    smtp_host VARCHAR(255),
    smtp_port INTEGER,
    smtp_ssl BOOLEAN DEFAULT TRUE,
    username VARCHAR(255),
    credential_json TEXT,
    folders VARCHAR(500),
    sync_days INTEGER DEFAULT 90,
    sync_limit INTEGER DEFAULT 500,
    body_sync_mode VARCHAR(32) DEFAULT 'summary',
    attachment_sync_mode VARCHAR(32) DEFAULT 'metadata',
    max_auto_attachment_size BIGINT DEFAULT 10485760,
    retention_days INTEGER DEFAULT 180,
    extract_actions BOOLEAN DEFAULT TRUE,
    enabled BOOLEAN DEFAULT TRUE,
    is_default BOOLEAN DEFAULT FALSE,
    connection_status VARCHAR(32) DEFAULT 'connected',
    last_used_time TIMESTAMP(3),
    last_sync_time TIMESTAMP(3),
    last_sync_status VARCHAR(32),
    last_sync_error TEXT,
    create_time TIMESTAMP(3) DEFAULT CURRENT_TIMESTAMP,
    update_time TIMESTAMP(3) DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (account_id)
);

CREATE UNIQUE INDEX IF NOT EXISTS uk_mail_account_user_email
    ON crm_mail_account (user_id, lower(email_address));
CREATE INDEX IF NOT EXISTS idx_mail_account_user ON crm_mail_account (user_id);
CREATE INDEX IF NOT EXISTS idx_mail_account_sync ON crm_mail_account (enabled, last_sync_time);

DROP TRIGGER IF EXISTS trg_mail_account_update_time ON crm_mail_account;
CREATE TRIGGER trg_mail_account_update_time
    BEFORE UPDATE ON crm_mail_account
    FOR EACH ROW EXECUTE FUNCTION update_timestamp();

CREATE TABLE IF NOT EXISTS crm_mail_message (
    message_id BIGINT NOT NULL,
    account_id BIGINT NOT NULL,
    user_id BIGINT NOT NULL,
    provider VARCHAR(32) NOT NULL,
    provider_message_id VARCHAR(500) NOT NULL,
    internet_message_id VARCHAR(500),
    thread_id VARCHAR(500),
    folder VARCHAR(128),
    direction VARCHAR(16),
    subject VARCHAR(500),
    from_name VARCHAR(255),
    from_address VARCHAR(255),
    to_addresses TEXT,
    cc_addresses TEXT,
    bcc_addresses TEXT,
    sent_time TIMESTAMP(3),
    received_time TIMESTAMP(3),
    body_sync_mode VARCHAR(32) DEFAULT 'summary',
    body_sync_status VARCHAR(32) DEFAULT 'summary',
    summary TEXT,
    keywords VARCHAR(1000),
    intent VARCHAR(255),
    action_items_json TEXT,
    reply_deadline_time TIMESTAMP(3),
    extraction_status VARCHAR(32),
    extraction_error TEXT,
    body_text TEXT,
    body_html TEXT,
    raw_file_path VARCHAR(500),
    raw_file_size BIGINT DEFAULT 0,
    has_attachments BOOLEAN DEFAULT FALSE,
    read_status VARCHAR(16) DEFAULT 'unread',
    starred BOOLEAN DEFAULT FALSE,
    deleted BOOLEAN DEFAULT FALSE,
    customer_id BIGINT,
    contact_id BIGINT,
    knowledge_id BIGINT,
    sync_status VARCHAR(32),
    sync_error TEXT,
    create_time TIMESTAMP(3) DEFAULT CURRENT_TIMESTAMP,
    update_time TIMESTAMP(3) DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (message_id)
);

CREATE UNIQUE INDEX IF NOT EXISTS uk_mail_message_provider_id
    ON crm_mail_message (account_id, provider_message_id);
CREATE INDEX IF NOT EXISTS idx_mail_message_customer ON crm_mail_message (customer_id, received_time DESC);
CREATE INDEX IF NOT EXISTS idx_mail_message_user_time ON crm_mail_message (user_id, received_time DESC);
CREATE INDEX IF NOT EXISTS idx_mail_message_account_dir ON crm_mail_message (account_id, direction, received_time DESC);
CREATE INDEX IF NOT EXISTS idx_mail_message_subject ON crm_mail_message (subject);
CREATE INDEX IF NOT EXISTS idx_mail_message_from ON crm_mail_message (lower(from_address));
CREATE INDEX IF NOT EXISTS idx_mail_message_thread ON crm_mail_message (account_id, thread_id);

DROP TRIGGER IF EXISTS trg_mail_message_update_time ON crm_mail_message;
CREATE TRIGGER trg_mail_message_update_time
    BEFORE UPDATE ON crm_mail_message
    FOR EACH ROW EXECUTE FUNCTION update_timestamp();

CREATE TABLE IF NOT EXISTS crm_mail_attachment (
    attachment_id BIGINT NOT NULL,
    message_id BIGINT NOT NULL,
    provider_attachment_id VARCHAR(500),
    file_name VARCHAR(500),
    content_type VARCHAR(255),
    file_size BIGINT DEFAULT 0,
    file_path VARCHAR(500),
    content_text TEXT,
    knowledge_id BIGINT,
    download_status VARCHAR(32) DEFAULT 'metadata',
    scan_status VARCHAR(32) DEFAULT 'pending',
    sync_mode VARCHAR(32) DEFAULT 'metadata',
    download_error TEXT,
    create_time TIMESTAMP(3) DEFAULT CURRENT_TIMESTAMP,
    update_time TIMESTAMP(3) DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (attachment_id)
);

CREATE INDEX IF NOT EXISTS idx_mail_attachment_message ON crm_mail_attachment (message_id);

DROP TRIGGER IF EXISTS trg_mail_attachment_update_time ON crm_mail_attachment;
CREATE TRIGGER trg_mail_attachment_update_time
    BEFORE UPDATE ON crm_mail_attachment
    FOR EACH ROW EXECUTE FUNCTION update_timestamp();

CREATE TABLE IF NOT EXISTS crm_mail_sync_log (
    log_id BIGINT NOT NULL,
    account_id BIGINT NOT NULL,
    user_id BIGINT NOT NULL,
    sync_type VARCHAR(32) NOT NULL,
    status VARCHAR(32) NOT NULL,
    fetched_count INTEGER DEFAULT 0,
    saved_count INTEGER DEFAULT 0,
    skipped_count INTEGER DEFAULT 0,
    failed_count INTEGER DEFAULT 0,
    started_at TIMESTAMP(3) DEFAULT CURRENT_TIMESTAMP,
    finished_at TIMESTAMP(3),
    error_message TEXT,
    create_time TIMESTAMP(3) DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (log_id)
);

CREATE INDEX IF NOT EXISTS idx_mail_sync_log_account_time
    ON crm_mail_sync_log (account_id, started_at DESC);

CREATE TABLE IF NOT EXISTS crm_mail_draft (
    draft_id BIGINT NOT NULL,
    user_id BIGINT NOT NULL,
    account_id BIGINT,
    customer_id BIGINT,
    contact_id BIGINT,
    source_message_id BIGINT,
    to_addresses TEXT NOT NULL,
    cc_addresses TEXT,
    bcc_addresses TEXT,
    subject VARCHAR(500) NOT NULL,
    body_text TEXT NOT NULL,
    attachment_refs TEXT,
    status VARCHAR(32) DEFAULT 'draft',
    risk_status VARCHAR(32) DEFAULT 'pending_review',
    risk_reasons TEXT,
    create_time TIMESTAMP(3) DEFAULT CURRENT_TIMESTAMP,
    update_time TIMESTAMP(3) DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (draft_id)
);

CREATE INDEX IF NOT EXISTS idx_mail_draft_customer ON crm_mail_draft (customer_id, create_time DESC);
CREATE INDEX IF NOT EXISTS idx_mail_draft_user ON crm_mail_draft (user_id, create_time DESC);

DROP TRIGGER IF EXISTS trg_mail_draft_update_time ON crm_mail_draft;
CREATE TRIGGER trg_mail_draft_update_time
    BEFORE UPDATE ON crm_mail_draft
    FOR EACH ROW EXECUTE FUNCTION update_timestamp();

CREATE TABLE IF NOT EXISTS crm_mail_template (
    template_id BIGINT NOT NULL,
    user_id BIGINT NOT NULL,
    name VARCHAR(255) NOT NULL,
    category VARCHAR(64),
    subject VARCHAR(500) NOT NULL,
    body_text TEXT NOT NULL,
    variables VARCHAR(1000),
    is_common BOOLEAN DEFAULT FALSE,
    create_time TIMESTAMP(3) DEFAULT CURRENT_TIMESTAMP,
    update_time TIMESTAMP(3) DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (template_id)
);

CREATE INDEX IF NOT EXISTS idx_mail_template_user ON crm_mail_template (user_id, update_time DESC);
CREATE INDEX IF NOT EXISTS idx_mail_template_category ON crm_mail_template (user_id, category);

DROP TRIGGER IF EXISTS trg_mail_template_update_time ON crm_mail_template;
CREATE TRIGGER trg_mail_template_update_time
    BEFORE UPDATE ON crm_mail_template
    FOR EACH ROW EXECUTE FUNCTION update_timestamp();

CREATE TABLE IF NOT EXISTS crm_mail_sync_cursor (
    cursor_id BIGINT NOT NULL,
    account_id BIGINT NOT NULL,
    folder VARCHAR(128) NOT NULL,
    cursor_type VARCHAR(32) NOT NULL,
    cursor_value TEXT,
    last_uid BIGINT,
    last_history_id VARCHAR(128),
    delta_link TEXT,
    create_time TIMESTAMP(3) DEFAULT CURRENT_TIMESTAMP,
    update_time TIMESTAMP(3) DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (cursor_id)
);

CREATE UNIQUE INDEX IF NOT EXISTS uk_mail_sync_cursor_account_folder
    ON crm_mail_sync_cursor (account_id, folder);

DROP TRIGGER IF EXISTS trg_mail_sync_cursor_update_time ON crm_mail_sync_cursor;
CREATE TRIGGER trg_mail_sync_cursor_update_time
    BEFORE UPDATE ON crm_mail_sync_cursor
    FOR EACH ROW EXECUTE FUNCTION update_timestamp();

INSERT INTO manager_menu (menu_id, parent_id, realm, realm_name, type)
VALUES
    (2300, 0, 'mail', '邮件', 3),
    (2301, 2300, 'mail:view', '查看', 5),
    (2302, 2300, 'mail:manage', '管理邮箱', 5),
    (2303, 2300, 'mail:sync', '同步', 5),
    (2304, 2300, 'mail:delete', '删除', 5)
ON CONFLICT (menu_id) DO NOTHING;

INSERT INTO manager_role_menu (id, role_id, menu_id, data_scope, create_time)
SELECT 2300000000000 + m.menu_id,
       r.role_id,
       m.menu_id,
       5,
       CURRENT_TIMESTAMP
FROM manager_role r
JOIN manager_menu m ON m.menu_id IN (2300, 2301, 2302, 2303, 2304)
WHERE r.realm = 'super_admin'
  AND NOT EXISTS (
      SELECT 1
      FROM manager_role_menu rm
      WHERE rm.role_id = r.role_id
        AND rm.menu_id = m.menu_id
  );
$wk_source_v13$),

-- ===== V14__create_external_auth.sql =====
(15, '14', 'create external auth', 'V14__create_external_auth.sql', 338838580, $wk_source_v14$
CREATE TABLE IF NOT EXISTS crm_external_auth_identity (
    id BIGINT PRIMARY KEY,
    provider VARCHAR(32) NOT NULL,
    subject VARCHAR(255) NOT NULL,
    user_id BIGINT NOT NULL,
    email VARCHAR(255),
    email_verified BOOLEAN NOT NULL DEFAULT FALSE,
    display_name VARCHAR(100),
    avatar_url VARCHAR(500),
    raw_profile TEXT,
    status INTEGER NOT NULL DEFAULT 1,
    bind_time TIMESTAMP,
    last_login_time TIMESTAMP,
    create_time TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    update_time TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uk_external_auth_provider_subject UNIQUE (provider, subject),
    CONSTRAINT uk_external_auth_provider_user UNIQUE (provider, user_id)
);

CREATE INDEX IF NOT EXISTS idx_external_auth_user_id ON crm_external_auth_identity (user_id);

DROP TRIGGER IF EXISTS trg_external_auth_identity_update_time ON crm_external_auth_identity;
CREATE TRIGGER trg_external_auth_identity_update_time
    BEFORE UPDATE ON crm_external_auth_identity
    FOR EACH ROW EXECUTE FUNCTION update_timestamp();
$wk_source_v14$),

-- ===== V15__followup_attachments.sql =====
(16, '15', 'followup attachments', 'V15__followup_attachments.sql', 404104886, $wk_source_v15$
ALTER TABLE crm_follow_up
    ADD COLUMN IF NOT EXISTS summary VARCHAR(500),
    ADD COLUMN IF NOT EXISTS scene_type VARCHAR(100),
    ADD COLUMN IF NOT EXISTS ai_generated SMALLINT DEFAULT 0;

CREATE TABLE IF NOT EXISTS crm_follow_up_attachment (
    attachment_id BIGINT PRIMARY KEY,
    follow_up_id BIGINT NOT NULL,
    file_name VARCHAR(255) NOT NULL,
    file_path VARCHAR(500) NOT NULL,
    file_size BIGINT,
    mime_type VARCHAR(255),
    sort INT DEFAULT 0,
    analysis_status VARCHAR(30) DEFAULT 'idle',
    analysis_content TEXT,
    analysis_time TIMESTAMP,
    create_time TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    update_time TIMESTAMP DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_follow_up_attachment_follow_up_id
    ON crm_follow_up_attachment (follow_up_id, sort, attachment_id);

DROP TRIGGER IF EXISTS trg_follow_up_attachment_update_time ON crm_follow_up_attachment;

CREATE TRIGGER trg_follow_up_attachment_update_time
    BEFORE UPDATE ON crm_follow_up_attachment
    FOR EACH ROW EXECUTE FUNCTION update_timestamp();
$wk_source_v15$),

-- ===== V16__customer_logo.sql =====
(17, '16', 'customer logo', 'V16__customer_logo.sql', -1853402563, $wk_source_v16$
ALTER TABLE crm_customer
    ADD COLUMN IF NOT EXISTS logo VARCHAR(500);

COMMENT ON COLUMN crm_customer.logo IS 'Customer logo path';
$wk_source_v16$),

-- ===== V17__chat_session_pin.sql =====
(18, '17', 'chat session pin', 'V17__chat_session_pin.sql', -1913249846, $wk_source_v17$
ALTER TABLE crm_chat_session
    ADD COLUMN IF NOT EXISTS app_code VARCHAR(50) NOT NULL DEFAULT 'general';

ALTER TABLE crm_chat_session
    ADD COLUMN IF NOT EXISTS pinned BOOLEAN NOT NULL DEFAULT FALSE;

ALTER TABLE crm_chat_session
    ADD COLUMN IF NOT EXISTS pinned_time TIMESTAMP NULL;

CREATE INDEX IF NOT EXISTS idx_chat_session_app_code
    ON crm_chat_session (app_code);

CREATE INDEX IF NOT EXISTS idx_chat_session_user_pin
    ON crm_chat_session (user_id, pinned DESC, pinned_time DESC, update_time DESC);

CREATE OR REPLACE FUNCTION update_chat_session_timestamp()
RETURNS TRIGGER AS $$
BEGIN
    IF to_jsonb(NEW) - 'pinned' - 'pinned_time' - 'update_time'
       IS NOT DISTINCT FROM to_jsonb(OLD) - 'pinned' - 'pinned_time' - 'update_time' THEN
        NEW.update_time = OLD.update_time;
    ELSE
        NEW.update_time = CURRENT_TIMESTAMP;
    END IF;
    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

DROP TRIGGER IF EXISTS trg_chat_session_update_time ON crm_chat_session;

CREATE TRIGGER trg_chat_session_update_time
    BEFORE UPDATE ON crm_chat_session
    FOR EACH ROW EXECUTE FUNCTION update_chat_session_timestamp();
$wk_source_v17$),

-- ===== V18__custom_field_unique.sql =====
(19, '18', 'custom field unique', 'V18__custom_field_unique.sql', -834672831, $wk_source_v18$
ALTER TABLE crm_custom_field
    ADD COLUMN IF NOT EXISTS is_unique SMALLINT DEFAULT 0;

UPDATE crm_custom_field
SET is_unique = 0
WHERE is_unique IS NULL;

COMMENT ON COLUMN crm_custom_field.is_unique IS 'Unique field flag: 0 no, 1 yes';
$wk_source_v18$),

-- ===== V19__knowledge_ai_analysis_cache.sql =====
(20, '19', 'knowledge ai analysis cache', 'V19__knowledge_ai_analysis_cache.sql', 803628855, $wk_source_v19$
ALTER TABLE crm_knowledge
    ADD COLUMN IF NOT EXISTS ai_analysis_snapshot TEXT;

ALTER TABLE crm_knowledge
    ADD COLUMN IF NOT EXISTS ai_analysis_time TIMESTAMP(3);

COMMENT ON COLUMN crm_knowledge.ai_analysis_snapshot IS 'AI analysis result snapshot';
COMMENT ON COLUMN crm_knowledge.ai_analysis_time IS 'AI analysis completion time';
$wk_source_v19$),

-- ===== V20__project_task_attachments.sql =====
(21, '20', 'project task attachments', 'V20__project_task_attachments.sql', 439368380, $wk_source_v20$
CREATE TABLE IF NOT EXISTS crm_project_task_attachment (
    attachment_id BIGINT NOT NULL,
    project_id BIGINT NOT NULL,
    task_id BIGINT NOT NULL,
    name VARCHAR(255) NOT NULL,
    file_url TEXT,
    file_path TEXT,
    file_size BIGINT,
    mime_type VARCHAR(255),
    create_user_id BIGINT,
    create_user_name VARCHAR(100),
    create_time TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (attachment_id)
);

CREATE INDEX IF NOT EXISTS idx_crm_project_task_attachment_project
    ON crm_project_task_attachment(project_id, create_time DESC);

CREATE INDEX IF NOT EXISTS idx_crm_project_task_attachment_task
    ON crm_project_task_attachment(task_id, create_time DESC);

COMMENT ON TABLE crm_project_task_attachment IS 'Project task attachments';
COMMENT ON COLUMN crm_project_task_attachment.file_path IS 'Stored file path';
COMMENT ON COLUMN crm_project_task_attachment.file_size IS 'File size in bytes';
COMMENT ON COLUMN crm_project_task_attachment.mime_type IS 'File MIME type';
$wk_source_v20$),

-- ===== V21__manager_user_preferences.sql =====
(22, '21', 'manager user preferences', 'V21__manager_user_preferences.sql', 152477376, $wk_source_v21$
ALTER TABLE manager_user
    ADD COLUMN IF NOT EXISTS employee_status VARCHAR(32);

UPDATE manager_user
SET employee_status = CASE
    WHEN status = 0 THEN 'disabled'
    WHEN status = 2 THEN 'resigned'
    ELSE 'active'
END
WHERE employee_status IS NULL OR employee_status = '';

ALTER TABLE manager_user
    ALTER COLUMN employee_status SET DEFAULT 'active';

ALTER TABLE manager_user
    ALTER COLUMN employee_status SET NOT NULL;

ALTER TABLE manager_user
    ADD COLUMN IF NOT EXISTS ui_preferences TEXT;

COMMENT ON COLUMN manager_user.employee_status IS 'Employee status: active, resigned, disabled';
COMMENT ON COLUMN manager_user.ui_preferences IS 'User UI preferences JSON';
$wk_source_v21$),

-- ===== V22__customer_level_compatibility.sql =====
(23, '22', 'customer level compatibility', 'V22__customer_level_compatibility.sql', -1835782765, $wk_source_v22$
ALTER TABLE crm_customer
    ALTER COLUMN level TYPE VARCHAR(10);

ALTER TABLE crm_customer
    ALTER COLUMN level DROP DEFAULT;

CREATE INDEX IF NOT EXISTS idx_customer_update_time
    ON crm_customer (update_time DESC, create_time DESC);

COMMENT ON COLUMN crm_customer.level IS 'Customer level';
$wk_source_v22$),

-- ===== V23__project_attachment_schedule.sql =====
(24, '23', 'project attachment schedule', 'V23__project_attachment_schedule.sql', 314701295, $wk_source_v23$
CREATE TABLE IF NOT EXISTS crm_project_attachment (
    attachment_id BIGINT NOT NULL,
    project_id BIGINT NOT NULL,
    name VARCHAR(255) NOT NULL,
    file_url TEXT,
    create_user_id BIGINT,
    create_user_name VARCHAR(100),
    create_time TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (attachment_id)
);

CREATE INDEX IF NOT EXISTS idx_crm_project_attachment_project_time
    ON crm_project_attachment(project_id, create_time DESC);

CREATE TABLE IF NOT EXISTS crm_project_schedule (
    schedule_id BIGINT NOT NULL,
    project_id BIGINT NOT NULL,
    title VARCHAR(255) NOT NULL,
    schedule_time TIMESTAMP,
    create_user_id BIGINT,
    create_user_name VARCHAR(100),
    create_time TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (schedule_id)
);

CREATE INDEX IF NOT EXISTS idx_crm_project_schedule_project_time
    ON crm_project_schedule(project_id, COALESCE(schedule_time, create_time) DESC);

COMMENT ON TABLE crm_project_attachment IS 'Project attachments';
COMMENT ON TABLE crm_project_schedule IS 'Project schedules';
$wk_source_v23$),

-- ===== V24__chat_session_object_context.sql =====
(25, '24', 'chat session object context', 'V24__chat_session_object_context.sql', 1441410619, $wk_source_v24$
ALTER TABLE crm_chat_session
    ADD COLUMN IF NOT EXISTS employee_id BIGINT,
    ADD COLUMN IF NOT EXISTS relation_id BIGINT,
    ADD COLUMN IF NOT EXISTS product_id BIGINT,
    ADD COLUMN IF NOT EXISTS project_id BIGINT,
    ADD COLUMN IF NOT EXISTS project_task_id BIGINT;

CREATE INDEX IF NOT EXISTS idx_chat_session_employee_id
    ON crm_chat_session (employee_id);

CREATE INDEX IF NOT EXISTS idx_chat_session_relation_id
    ON crm_chat_session (relation_id);

CREATE INDEX IF NOT EXISTS idx_chat_session_product_id
    ON crm_chat_session (product_id);

CREATE INDEX IF NOT EXISTS idx_chat_session_project_id
    ON crm_chat_session (project_id);

CREATE INDEX IF NOT EXISTS idx_chat_session_project_task_id
    ON crm_chat_session (project_task_id);

COMMENT ON COLUMN crm_chat_session.employee_id IS 'Employee object chat context';
COMMENT ON COLUMN crm_chat_session.relation_id IS 'Relation object chat context';
COMMENT ON COLUMN crm_chat_session.product_id IS 'Product object chat context';
COMMENT ON COLUMN crm_chat_session.project_id IS 'Project object chat context';
COMMENT ON COLUMN crm_chat_session.project_task_id IS 'Project task object chat context';
$wk_source_v24$),

-- ===== V25__schedule_relation_participants.sql =====
(26, '25', 'schedule relation participants', 'V25__schedule_relation_participants.sql', -660778062, $wk_source_v25$
ALTER TABLE crm_schedule
    ADD COLUMN IF NOT EXISTS relation_id BIGINT,
    ADD COLUMN IF NOT EXISTS participant_user_ids TEXT;

CREATE INDEX IF NOT EXISTS idx_schedule_relation
    ON crm_schedule(relation_id);

COMMENT ON COLUMN crm_schedule.relation_id IS 'Related relation ID';
COMMENT ON COLUMN crm_schedule.participant_user_ids IS 'Comma-separated participant user IDs';
$wk_source_v25$),

-- ===== V26__followup_relation_edit.sql =====
(27, '26', 'followup relation edit', 'V26__followup_relation_edit.sql', -1382466166, $wk_source_v26$
ALTER TABLE crm_follow_up
    ALTER COLUMN customer_id DROP NOT NULL,
    ADD COLUMN IF NOT EXISTS relation_id BIGINT;

CREATE INDEX IF NOT EXISTS idx_follow_up_relation_id
    ON crm_follow_up (relation_id);

INSERT INTO manager_menu (menu_id, parent_id, realm, realm_name, type)
SELECT 1304, 1300, 'followup:edit', '编辑', 5
WHERE NOT EXISTS (
    SELECT 1 FROM manager_menu WHERE realm = 'followup:edit'
) ON CONFLICT (menu_id) DO NOTHING;
$wk_source_v26$),

-- ===== V27__product_import_settings.sql =====
(28, '27', 'product import settings', 'V27__product_import_settings.sql', 2060043554, $wk_source_v27$
INSERT INTO crm_system_config (config_id, config_key, config_value, config_type, description, create_time)
SELECT 108, 'product.code.required', 'true', 'product', 'Whether product code is required', CURRENT_TIMESTAMP
WHERE NOT EXISTS (
    SELECT 1 FROM crm_system_config WHERE config_key = 'product.code.required'
)
AND NOT EXISTS (
    SELECT 1 FROM crm_system_config WHERE config_id = 108
);
$wk_source_v27$),

-- ===== V28__customer_remove_contract_revenue.sql =====
(29, '28', 'customer remove contract revenue', 'V28__customer_remove_contract_revenue.sql', -1805305082, $wk_source_v28$
DO $$
BEGIN
    IF EXISTS (
        SELECT 1
        FROM information_schema.tables
        WHERE table_schema = 'public'
          AND table_name = 'crm_custom_field'
    ) AND EXISTS (
        SELECT 1
        FROM information_schema.columns
        WHERE table_schema = 'public'
          AND table_name = 'crm_custom_field'
          AND column_name = 'field_source'
    ) THEN
        IF EXISTS (
            SELECT 1
            FROM information_schema.tables
            WHERE table_schema = 'public'
              AND table_name = 'crm_custom_field_sort'
        ) THEN
            DELETE FROM crm_custom_field_sort
            WHERE field_id IN (
                SELECT field_id
                FROM crm_custom_field
                WHERE entity_type = 'customer'
                  AND field_source = 'system'
                  AND field_name IN ('contractAmount', 'revenue')
            );
        END IF;

        UPDATE crm_custom_field
        SET field_label = '预计成交金额',
            placeholder = '请输入预计成交金额',
            update_time = NOW()
        WHERE entity_type = 'customer'
          AND field_source = 'system'
          AND field_name = 'quotation';

        DELETE FROM crm_custom_field
        WHERE entity_type = 'customer'
          AND field_source = 'system'
          AND field_name IN ('contractAmount', 'revenue');
    END IF;
END $$;

ALTER TABLE crm_customer DROP COLUMN IF EXISTS contract_amount;
ALTER TABLE crm_customer DROP COLUMN IF EXISTS revenue;
$wk_source_v28$),

-- ===== V29__task_value_priority.sql =====
(30, '29', 'task value priority', 'V29__task_value_priority.sql', 508185074, $wk_source_v29$
ALTER TABLE crm_task ADD COLUMN IF NOT EXISTS value_priority_score INTEGER;
ALTER TABLE crm_task ADD COLUMN IF NOT EXISTS value_priority_tier VARCHAR(20);
ALTER TABLE crm_task ADD COLUMN IF NOT EXISTS value_priority_reason TEXT;
ALTER TABLE crm_task ADD COLUMN IF NOT EXISTS high_value BOOLEAN DEFAULT FALSE;
$wk_source_v29$),

-- ===== V30__followup_other_type_comment.sql =====
(31, '30', 'followup other type comment', 'V30__followup_other_type_comment.sql', -969193790, $wk_source_v30$
COMMENT ON COLUMN crm_follow_up.type IS '类型: call, meeting, email, visit, other';
$wk_source_v30$),

-- ===== V31__normalize_legacy_super_admin_role.sql =====
(32, '31', 'normalize legacy super admin role', 'V31__normalize_legacy_super_admin_role.sql', -254458149, $wk_source_v31$
-- Normalize legacy imported super administrator roles for single-user installs.
WITH legacy_super_admin AS (
    SELECT role_id
    FROM (
        SELECT r.role_id,
               ROW_NUMBER() OVER (
                   ORDER BY
                       CASE WHEN r.realm LIKE 'wk\_role\_%' ESCAPE '\' THEN 0 ELSE 1 END,
                       r.role_id
               ) AS rn
        FROM manager_role r
        WHERE r.role_name IN ('超级管理员', 'super admin')
          AND (r.realm LIKE 'wk\_role\_%' ESCAPE '\' OR r.realm IS NULL)
          AND r.realm IS DISTINCT FROM 'super_admin'
          AND NOT EXISTS (
              SELECT 1
              FROM manager_role existing
              WHERE existing.realm = 'super_admin'
          )
    ) candidates
    WHERE rn = 1
)
UPDATE manager_role r
SET realm = 'super_admin'
FROM legacy_super_admin legacy
WHERE r.role_id = legacy.role_id;
$wk_source_v31$),

-- ===== V32__project_detail_collaboration.sql =====
(33, '32', 'project detail collaboration', 'V32__project_detail_collaboration.sql', -1322501362, $wk_source_v32$
ALTER TABLE crm_project_task
    ADD COLUMN IF NOT EXISTS participant_user_ids TEXT,
    ADD COLUMN IF NOT EXISTS participant_names TEXT,
    ADD COLUMN IF NOT EXISTS source VARCHAR(32),
    ADD COLUMN IF NOT EXISTS has_schedule BOOLEAN NOT NULL DEFAULT FALSE;

UPDATE crm_project_task
SET source = CASE WHEN generated_by_ai THEN 'ai' ELSE 'manual' END
WHERE source IS NULL;

CREATE TABLE IF NOT EXISTS crm_project_member (
    member_id BIGINT NOT NULL,
    project_id BIGINT NOT NULL,
    user_id BIGINT NOT NULL,
    member_name VARCHAR(100) NOT NULL,
    account VARCHAR(100),
    role VARCHAR(32) NOT NULL,
    dept_name VARCHAR(100),
    joined_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    last_action_time TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    status VARCHAR(32) NOT NULL DEFAULT 'ACTIVE',
    permissions TEXT,
    remark TEXT,
    create_user_id BIGINT,
    update_user_id BIGINT,
    create_time TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (member_id)
);

CREATE UNIQUE INDEX IF NOT EXISTS uk_crm_project_member_user
    ON crm_project_member(project_id, user_id);
CREATE INDEX IF NOT EXISTS idx_crm_project_member_user_status
    ON crm_project_member(user_id, status);

DROP TRIGGER IF EXISTS trg_project_member_update_time ON crm_project_member;
CREATE TRIGGER trg_project_member_update_time
    BEFORE UPDATE ON crm_project_member
    FOR EACH ROW EXECUTE FUNCTION update_timestamp();

CREATE TABLE IF NOT EXISTS crm_project_member_log (
    log_id BIGINT NOT NULL,
    project_id BIGINT NOT NULL,
    operator_id BIGINT,
    operator_name VARCHAR(100),
    action_type VARCHAR(32) NOT NULL,
    target_user_id BIGINT,
    target_user_name VARCHAR(100),
    before_summary TEXT,
    after_summary TEXT,
    create_time TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (log_id)
);

CREATE INDEX IF NOT EXISTS idx_crm_project_member_log_project_time
    ON crm_project_member_log(project_id, create_time DESC);

CREATE TABLE IF NOT EXISTS crm_project_chat_message (
    message_id BIGINT NOT NULL,
    project_id BIGINT NOT NULL,
    role VARCHAR(20) NOT NULL,
    content TEXT NOT NULL,
    create_user_id BIGINT,
    create_user_name VARCHAR(100),
    create_time TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (message_id)
);

CREATE INDEX IF NOT EXISTS idx_crm_project_chat_project_time
    ON crm_project_chat_message(project_id, create_time);

CREATE TABLE IF NOT EXISTS crm_project_task_chat_message (
    message_id BIGINT NOT NULL,
    project_id BIGINT NOT NULL,
    task_id BIGINT NOT NULL,
    role VARCHAR(20) NOT NULL,
    content TEXT NOT NULL,
    create_user_id BIGINT,
    create_user_name VARCHAR(100),
    create_time TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (message_id)
);

CREATE INDEX IF NOT EXISTS idx_crm_project_task_chat_task_time
    ON crm_project_task_chat_message(task_id, create_time);

CREATE TABLE IF NOT EXISTS crm_project_task_note (
    note_id BIGINT NOT NULL,
    project_id BIGINT NOT NULL,
    task_id BIGINT NOT NULL,
    content TEXT NOT NULL,
    create_user_id BIGINT,
    create_user_name VARCHAR(100),
    create_time TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (note_id)
);

CREATE INDEX IF NOT EXISTS idx_crm_project_task_note_task_time
    ON crm_project_task_note(task_id, create_time DESC);

CREATE TABLE IF NOT EXISTS crm_project_task_schedule (
    schedule_id BIGINT NOT NULL,
    project_id BIGINT NOT NULL,
    task_id BIGINT NOT NULL,
    title VARCHAR(255) NOT NULL,
    schedule_time TIMESTAMP,
    create_user_id BIGINT,
    create_user_name VARCHAR(100),
    create_time TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (schedule_id)
);

CREATE INDEX IF NOT EXISTS idx_crm_project_task_schedule_task_time
    ON crm_project_task_schedule(task_id, schedule_time);
$wk_source_v32$),

-- ===== V33__product_address_book_menu.sql =====
(34, '33', 'product address book menu', 'V33__product_address_book_menu.sql', 282387829, $wk_source_v33$
INSERT INTO manager_menu (menu_id, parent_id, realm, realm_name, type)
VALUES
    (2400, 0, 'product', '产品管理', 3),
    (2401, 2400, 'product:create', '新建', 5),
    (2402, 2400, 'product:view', '查看', 5),
    (2403, 2400, 'product:edit', '编辑', 5),
    (2404, 2400, 'product:delete', '删除', 5),
    (2405, 2400, 'product:update_status', '变更状态', 5),
    (2406, 2400, 'product:transfer', '转移', 5),
    (2407, 2400, 'product:import', '导入', 5),
    (2408, 2400, 'product:export', '导出', 5),
    (2409, 2400, 'product:settings', '产品设置', 5),
    (2410, 2400, 'product:category_manage', '分类管理', 5),
    (2500, 0, 'addressBook', '通讯录', 3),
    (2501, 2500, 'addressBook:list', '查看', 5)
ON CONFLICT (menu_id) DO NOTHING;

INSERT INTO manager_role_menu (id, role_id, menu_id, data_scope, create_time)
SELECT 2400000000000 + m.menu_id,
       r.role_id,
       m.menu_id,
       5,
       CURRENT_TIMESTAMP
FROM manager_role r
JOIN manager_menu m ON m.menu_id IN (
    2400, 2401, 2402, 2403, 2404, 2405, 2406, 2407, 2408, 2409, 2410,
    2500, 2501
)
WHERE r.realm = 'super_admin'
  AND NOT EXISTS (
      SELECT 1
      FROM manager_role_menu rm
      WHERE rm.role_id = r.role_id
        AND rm.menu_id = m.menu_id
  );
$wk_source_v33$),

-- ===== V34__global_search_index.sql =====
(35, '34', 'global search index', 'V34__global_search_index.sql', 945450558, $wk_source_v34$
-- Global search index for the single-node edition.

ALTER TABLE crm_schedule ADD COLUMN IF NOT EXISTS participant_user_ids TEXT;

CREATE OR REPLACE FUNCTION update_timestamp()
RETURNS TRIGGER AS $$
BEGIN
    NEW.update_time = CURRENT_TIMESTAMP;
    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

CREATE TABLE IF NOT EXISTS crm_global_search_index (
    search_id BIGSERIAL PRIMARY KEY,
    entity_type VARCHAR(30) NOT NULL,
    entity_id BIGINT NOT NULL,
    title VARCHAR(255) NOT NULL,
    subtitle VARCHAR(255),
    summary TEXT,
    search_text TEXT NOT NULL DEFAULT '',
    customer_id BIGINT,
    customer_name VARCHAR(255),
    owner_user_id BIGINT,
    customer_owner_id BIGINT,
    assigned_user_id BIGINT,
    upload_user_id BIGINT,
    create_user_id BIGINT,
    participant_user_ids TEXT,
    route_path VARCHAR(500),
    sort_time TIMESTAMP,
    create_time TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    update_time TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uk_global_search_entity UNIQUE (entity_type, entity_id)
);

CREATE INDEX IF NOT EXISTS idx_global_search_entity_type ON crm_global_search_index (entity_type);
CREATE INDEX IF NOT EXISTS idx_global_search_customer_id ON crm_global_search_index (customer_id);
CREATE INDEX IF NOT EXISTS idx_global_search_owner_user_id ON crm_global_search_index (owner_user_id);
CREATE INDEX IF NOT EXISTS idx_global_search_customer_owner_id ON crm_global_search_index (customer_owner_id);
CREATE INDEX IF NOT EXISTS idx_global_search_assigned_user_id ON crm_global_search_index (assigned_user_id);
CREATE INDEX IF NOT EXISTS idx_global_search_upload_user_id ON crm_global_search_index (upload_user_id);
CREATE INDEX IF NOT EXISTS idx_global_search_create_user_id ON crm_global_search_index (create_user_id);
CREATE INDEX IF NOT EXISTS idx_global_search_sort_time ON crm_global_search_index (sort_time DESC);

CREATE EXTENSION IF NOT EXISTS pg_trgm;
CREATE INDEX IF NOT EXISTS idx_global_search_search_text_trgm
    ON crm_global_search_index USING GIN (search_text gin_trgm_ops);

DROP TRIGGER IF EXISTS trg_global_search_index_update_time ON crm_global_search_index;
CREATE TRIGGER trg_global_search_index_update_time
    BEFORE UPDATE ON crm_global_search_index
    FOR EACH ROW EXECUTE FUNCTION update_timestamp();

INSERT INTO crm_global_search_index (
    entity_type, entity_id, title, subtitle, summary, search_text,
    customer_id, customer_name, owner_user_id, customer_owner_id, create_user_id,
    route_path, sort_time
)
SELECT
    'customer',
    c.customer_id,
    c.company_name,
    CASE WHEN COALESCE(c.industry, '') <> '' THEN '客户 - ' || c.industry ELSE '客户' END,
    LEFT(COALESCE(c.remark, ''), 200),
    LOWER(TRIM(REGEXP_REPLACE(CONCAT_WS(' ',
        c.company_name, c.industry, c.source, c.address, c.website, c.remark,
        c.primary_contact_name, c.primary_contact_phone, c.primary_contact_position,
        c.tag_names, c.level, c.stage
    ), '[[:space:],;，；]+', ' ', 'g'))),
    c.customer_id,
    c.company_name,
    c.owner_id,
    c.owner_id,
    c.create_user_id,
    '/customer/' || c.customer_id,
    COALESCE(c.update_time, c.create_time)
FROM crm_customer c
WHERE COALESCE(c.status, 1) = 1
ON CONFLICT (entity_type, entity_id) DO NOTHING;

INSERT INTO crm_global_search_index (
    entity_type, entity_id, title, subtitle, summary, search_text,
    customer_id, customer_name, customer_owner_id, create_user_id,
    route_path, sort_time
)
SELECT
    'contact',
    ct.contact_id,
    ct.name,
    CASE WHEN COALESCE(c.company_name, '') <> '' THEN '联系人 - ' || c.company_name ELSE '联系人' END,
    LEFT(COALESCE(ct.notes, ''), 200),
    LOWER(TRIM(REGEXP_REPLACE(CONCAT_WS(' ',
        ct.name, ct.position, ct.phone, ct.email, ct.wechat, ct.notes, c.company_name
    ), '[[:space:],;，；]+', ' ', 'g'))),
    ct.customer_id,
    c.company_name,
    c.owner_id,
    ct.create_user_id,
    '/customer/' || ct.customer_id || '?openContactId=' || ct.contact_id,
    COALESCE(ct.update_time, ct.create_time)
FROM crm_contact ct
LEFT JOIN crm_customer c ON c.customer_id = ct.customer_id
WHERE COALESCE(ct.status, 1) = 1
ON CONFLICT (entity_type, entity_id) DO NOTHING;

INSERT INTO crm_global_search_index (
    entity_type, entity_id, title, subtitle, summary, search_text,
    customer_id, customer_name, customer_owner_id, assigned_user_id, create_user_id,
    route_path, sort_time
)
SELECT
    'task',
    t.task_id,
    t.title,
    CASE
        WHEN COALESCE(c.company_name, '') <> '' THEN '任务 - ' || c.company_name
        WHEN COALESCE(assignee.realname, '') <> '' THEN '任务 - ' || assignee.realname
        ELSE '任务'
    END,
    LEFT(COALESCE(t.description, ''), 200),
    LOWER(TRIM(REGEXP_REPLACE(CONCAT_WS(' ',
        t.title, t.description, t.task_type, t.participant_names,
        c.company_name, assignee.realname, creator.realname, t.priority, t.status
    ), '[[:space:],;，；]+', ' ', 'g'))),
    t.customer_id,
    c.company_name,
    c.owner_id,
    t.assigned_to,
    t.create_user_id,
    '/task?openTaskId=' || t.task_id,
    COALESCE(t.update_time, t.create_time)
FROM crm_task t
LEFT JOIN crm_customer c ON c.customer_id = t.customer_id
LEFT JOIN manager_user assignee ON assignee.user_id = t.assigned_to
LEFT JOIN manager_user creator ON creator.user_id = t.create_user_id
ON CONFLICT (entity_type, entity_id) DO NOTHING;

INSERT INTO crm_global_search_index (
    entity_type, entity_id, title, subtitle, summary, search_text,
    customer_id, customer_name, customer_owner_id, create_user_id, participant_user_ids,
    route_path, sort_time
)
SELECT
    'schedule',
    s.schedule_id,
    s.title,
    CASE WHEN COALESCE(c.company_name, '') <> '' THEN '日程 - ' || c.company_name ELSE '日程' END,
    LEFT(COALESCE(s.description, ''), 200),
    LOWER(TRIM(REGEXP_REPLACE(CONCAT_WS(' ',
        s.title, s.description, s.location, s.type, c.company_name, ct.name
    ), '[[:space:],;，；]+', ' ', 'g'))),
    s.customer_id,
    c.company_name,
    c.owner_id,
    s.create_user_id,
    s.participant_user_ids,
    '/calendar?openScheduleId=' || s.schedule_id,
    COALESCE(s.update_time, s.start_time, s.create_time)
FROM crm_schedule s
LEFT JOIN crm_customer c ON c.customer_id = s.customer_id
LEFT JOIN crm_contact ct ON ct.contact_id = s.contact_id
ON CONFLICT (entity_type, entity_id) DO NOTHING;

INSERT INTO crm_global_search_index (
    entity_type, entity_id, title, subtitle, summary, search_text,
    customer_id, customer_name, customer_owner_id, upload_user_id,
    route_path, sort_time
)
SELECT
    'knowledge',
    k.knowledge_id,
    k.name,
    CASE WHEN COALESCE(c.company_name, '') <> '' THEN '知识库 - ' || c.company_name ELSE '知识库' END,
    LEFT(COALESCE(k.summary, ''), 200),
    LOWER(TRIM(REGEXP_REPLACE(CONCAT_WS(' ',
        k.name, k.type, c.company_name, k.summary, LEFT(COALESCE(k.content_text, ''), 10000)
    ), '[[:space:],;，；]+', ' ', 'g'))),
    k.customer_id,
    c.company_name,
    c.owner_id,
    k.upload_user_id,
    '/knowledge?openKnowledgeId=' || k.knowledge_id,
    COALESCE(k.update_time, k.create_time)
FROM crm_knowledge k
LEFT JOIN crm_customer c ON c.customer_id = k.customer_id
WHERE COALESCE(k.status, 1) <> 2
ON CONFLICT (entity_type, entity_id) DO NOTHING;

INSERT INTO crm_global_search_index (
    entity_type, entity_id, title, subtitle, summary, search_text,
    owner_user_id, route_path, sort_time
)
SELECT
    'product',
    p.product_id,
    p.product_name,
    CASE WHEN COALESCE(p.product_code, '') <> '' THEN '产品 - ' || p.product_code ELSE '产品' END,
    LEFT(COALESCE(p.description, ''), 200),
    LOWER(TRIM(REGEXP_REPLACE(CONCAT_WS(' ',
        p.product_name, p.product_code, p.product_type, p.unit, p.description
    ), '[[:space:],;，；]+', ' ', 'g'))),
    p.owner_id,
    '/product?openProductId=' || p.product_id,
    COALESCE(p.update_time, p.create_time)
FROM crm_product p
WHERE COALESCE(p.del_flag, 0) = 0
ON CONFLICT (entity_type, entity_id) DO NOTHING;

INSERT INTO crm_global_search_index (
    entity_type, entity_id, title, subtitle, summary, search_text,
    customer_id, customer_name, owner_user_id, create_user_id,
    route_path, sort_time
)
SELECT
    'relation',
    r.relation_id,
    r.name,
    CASE WHEN COALESCE(c.company_name, '') <> '' THEN '关系 - ' || c.company_name ELSE '关系' END,
    LEFT(COALESCE(r.remark, ''), 200),
    LOWER(TRIM(REGEXP_REPLACE(CONCAT_WS(' ',
        r.name, r.phone, r.wechat, r.email, r.relation_type, r.source, c.company_name, r.remark
    ), '[[:space:],;，；]+', ' ', 'g'))),
    r.customer_id,
    c.company_name,
    r.create_user_id,
    r.create_user_id,
    '/relation?openRelationId=' || r.relation_id,
    COALESCE(r.update_time, r.create_time)
FROM crm_relation r
LEFT JOIN crm_customer c ON c.customer_id = r.customer_id
WHERE COALESCE(r.status, 1) = 1
ON CONFLICT (entity_type, entity_id) DO NOTHING;
$wk_source_v34$),

-- ===== V35__single_search_relation_fields.sql =====
(36, '35', 'single search relation fields', 'V35__single_search_relation_fields.sql', 394950811, $wk_source_v35$
ALTER TABLE crm_customer
    ADD COLUMN IF NOT EXISTS ai_status_detection TEXT,
    ADD COLUMN IF NOT EXISTS ai_insight TEXT,
    ADD COLUMN IF NOT EXISTS ai_parse_snapshot TEXT,
    ADD COLUMN IF NOT EXISTS ai_analysis_status VARCHAR(32),
    ADD COLUMN IF NOT EXISTS ai_analysis_requested_at TIMESTAMP(3),
    ADD COLUMN IF NOT EXISTS search_text TEXT;

ALTER TABLE crm_task
    ADD COLUMN IF NOT EXISTS relation_id BIGINT,
    ADD COLUMN IF NOT EXISTS project_id BIGINT,
    ADD COLUMN IF NOT EXISTS lane_id BIGINT,
    ADD COLUMN IF NOT EXISTS source_follow_up_id BIGINT;

CREATE INDEX IF NOT EXISTS idx_task_relation_id
    ON crm_task(relation_id);

CREATE INDEX IF NOT EXISTS idx_task_project_id
    ON crm_task(project_id);

CREATE INDEX IF NOT EXISTS idx_task_lane_id
    ON crm_task(lane_id);

ALTER TABLE crm_knowledge
    ADD COLUMN IF NOT EXISTS employee_id BIGINT,
    ADD COLUMN IF NOT EXISTS relation_id BIGINT;

CREATE INDEX IF NOT EXISTS idx_knowledge_employee_id
    ON crm_knowledge(employee_id);

CREATE INDEX IF NOT EXISTS idx_knowledge_relation_id
    ON crm_knowledge(relation_id);
$wk_source_v35$),

-- ===== V36__single_default_admin_and_ai_config.sql =====
(37, '36', 'single default admin and ai config', 'V36__single_default_admin_and_ai_config.sql', 1124883783, $wk_source_v36$
-- Ensure single-node installs have a durable built-in super administrator role.
WITH admin_role AS (
    SELECT mur.role_id
    FROM manager_user_role mur
    JOIN manager_role r ON r.role_id = mur.role_id
    WHERE mur.user_id = 1
    ORDER BY
        CASE WHEN r.realm = 'super_admin' THEN 0 ELSE 1 END,
        mur.create_time NULLS LAST,
        mur.id
    LIMIT 1
),
promoted_role AS (
    UPDATE manager_role r
    SET role_name = '超级管理员',
        realm = 'super_admin',
        description = COALESCE(NULLIF(r.description, ''), '系统内置超级管理员'),
        data_type = 5,
        update_time = CURRENT_TIMESTAMP
    WHERE r.role_id = (SELECT role_id FROM admin_role)
      AND NOT EXISTS (
          SELECT 1
          FROM manager_role existing
          WHERE existing.realm = 'super_admin'
            AND existing.role_id <> r.role_id
      )
    RETURNING r.role_id
),
existing_role AS (
    SELECT role_id
    FROM manager_role
    WHERE realm = 'super_admin'
    LIMIT 1
),
created_role AS (
    INSERT INTO manager_role (role_id, role_name, realm, description, data_type, create_user_id, create_time)
    SELECT 1000000000000000001,
           '超级管理员',
           'super_admin',
           '系统内置超级管理员',
           5,
           1,
           CURRENT_TIMESTAMP
    WHERE NOT EXISTS (SELECT 1 FROM existing_role)
      AND NOT EXISTS (SELECT 1 FROM promoted_role)
      AND NOT EXISTS (SELECT 1 FROM manager_role WHERE role_id = 1000000000000000001)
    RETURNING role_id
),
super_role AS (
    SELECT role_id FROM promoted_role
    UNION
    SELECT role_id FROM existing_role
    UNION
    SELECT role_id FROM created_role
    LIMIT 1
),
admin_binding AS (
    INSERT INTO manager_user_role (id, user_id, role_id, create_user_id, create_time)
    SELECT 1000000000000000002,
           1,
           sr.role_id,
           1,
           CURRENT_TIMESTAMP
    FROM super_role sr
    WHERE EXISTS (SELECT 1 FROM manager_user WHERE user_id = 1)
      AND NOT EXISTS (
          SELECT 1
          FROM manager_user_role mur
          WHERE mur.user_id = 1
            AND mur.role_id = sr.role_id
      )
    ON CONFLICT (id) DO NOTHING
    RETURNING id
)
INSERT INTO manager_role_menu (id, role_id, menu_id, data_scope, create_user_id, create_time)
SELECT sr.role_id + m.menu_id,
       sr.role_id,
       m.menu_id,
       5,
       1,
       CURRENT_TIMESTAMP
FROM super_role sr
JOIN manager_menu m ON TRUE
WHERE NOT EXISTS (
    SELECT 1
    FROM manager_role_menu rm
    WHERE rm.role_id = sr.role_id
      AND rm.menu_id = m.menu_id
)
ON CONFLICT (id) DO NOTHING;

-- Keep the bundled seed data aligned with self-managed AI key semantics.
UPDATE crm_system_config
SET config_value = '',
    update_time = CURRENT_TIMESTAMP
WHERE config_key = 'ai_api_key'
  AND COALESCE(config_value, '') IN ('sk-sss', 'sk-test', 'test');

UPDATE crm_system_config
SET config_value = 'https://dashscope.aliyuncs.com/compatible-mode',
    update_time = CURRENT_TIMESTAMP
WHERE config_key = 'ai_api_url'
  AND COALESCE(config_value, '') IN ('', 'https://dashscope.aliyuncs.com/compatible-mode/');

UPDATE crm_system_config
SET config_value = 'qwen3.6-plus',
    update_time = CURRENT_TIMESTAMP
WHERE config_key = 'ai_model'
  AND COALESCE(config_value, '') IN ('', 'qwen-max');

WITH seed_config(config_id, config_key, config_value, config_type, description) AS (
    VALUES
        (2017413716023709698::BIGINT, 'ai_provider', 'dashscope', 'ai', 'AI provider'),
        (101::BIGINT, 'weknora_enabled', 'false', 'weknora', 'WeKnora enabled'),
        (102::BIGINT, 'weknora_base_url', '', 'weknora', 'WeKnora API base URL'),
        (103::BIGINT, 'weknora_api_key', '', 'weknora', 'WeKnora API key'),
        (104::BIGINT, 'weknora_knowledge_base_id', '', 'weknora', 'Default WeKnora knowledge base ID'),
        (105::BIGINT, 'weknora_match_count', '5', 'weknora', 'WeKnora max match count'),
        (106::BIGINT, 'weknora_vector_threshold', '0.5', 'weknora', 'WeKnora vector threshold'),
        (107::BIGINT, 'weknora_auto_rag_enabled', 'true', 'weknora', 'WeKnora auto RAG enabled')
)
INSERT INTO crm_system_config (config_id, config_key, config_value, config_type, description, create_time)
SELECT sc.config_id,
       sc.config_key,
       sc.config_value,
       sc.config_type,
       sc.description,
       CURRENT_TIMESTAMP
FROM seed_config sc
WHERE NOT EXISTS (
    SELECT 1
    FROM crm_system_config existing
    WHERE existing.config_key = sc.config_key
)
  AND NOT EXISTS (
      SELECT 1
      FROM crm_system_config existing
      WHERE existing.config_id = sc.config_id
  );
$wk_source_v36$),

-- ===== V37__single_default_fields_and_permissions.sql =====
(38, '37', 'single default fields and permissions', 'V37__single_default_fields_and_permissions.sql', -1818532702, $wk_source_v37$
CREATE TABLE IF NOT EXISTS crm_custom_field (
    field_id BIGINT NOT NULL,
    entity_type VARCHAR(50) NOT NULL,
    field_name VARCHAR(100) NOT NULL,
    field_label VARCHAR(100) NOT NULL,
    field_type VARCHAR(50) NOT NULL,
    field_source VARCHAR(20) NOT NULL DEFAULT 'custom',
    column_name VARCHAR(100) NOT NULL,
    column_type VARCHAR(100) NOT NULL,
    default_value VARCHAR(500) DEFAULT NULL,
    placeholder VARCHAR(200) DEFAULT NULL,
    is_required SMALLINT DEFAULT 0,
    is_searchable SMALLINT DEFAULT 0,
    is_show_in_list SMALLINT DEFAULT 1,
    is_unique SMALLINT DEFAULT 0,
    options TEXT DEFAULT NULL,
    validation_rules TEXT DEFAULT NULL,
    sort_order INT DEFAULT 0,
    status SMALLINT DEFAULT 1,
    create_user_id BIGINT DEFAULT NULL,
    create_time TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    update_time TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (field_id),
    UNIQUE (entity_type, field_name),
    UNIQUE (entity_type, column_name)
);

CREATE TABLE IF NOT EXISTS crm_custom_field_pool (
    pool_id BIGINT NOT NULL,
    entity_type VARCHAR(50) NOT NULL,
    column_name VARCHAR(100) NOT NULL,
    column_type VARCHAR(100) NOT NULL,
    field_type VARCHAR(50) NOT NULL,
    column_created BOOLEAN NOT NULL DEFAULT FALSE,
    create_time TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (pool_id),
    UNIQUE (entity_type, column_name)
);

CREATE TABLE IF NOT EXISTS crm_custom_field_sort (
    sort_id BIGINT NOT NULL,
    user_id BIGINT NOT NULL,
    entity_type VARCHAR(50) NOT NULL,
    field_id BIGINT NOT NULL,
    sort_order INT DEFAULT 0,
    is_hidden SMALLINT DEFAULT 0,
    create_time TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    update_time TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (sort_id),
    UNIQUE (user_id, entity_type, field_id)
);

ALTER TABLE crm_custom_field
    ADD COLUMN IF NOT EXISTS field_source VARCHAR(20) NOT NULL DEFAULT 'custom';

ALTER TABLE crm_custom_field
    ADD COLUMN IF NOT EXISTS is_unique SMALLINT DEFAULT 0;

UPDATE crm_custom_field
SET field_source = 'custom'
WHERE field_source IS NULL OR field_source = '';

CREATE INDEX IF NOT EXISTS idx_custom_field_entity_type ON crm_custom_field (entity_type);
CREATE INDEX IF NOT EXISTS idx_custom_field_status ON crm_custom_field (status);
CREATE INDEX IF NOT EXISTS idx_custom_field_source ON crm_custom_field (field_source);
CREATE INDEX IF NOT EXISTS idx_custom_field_pool_entity_type ON crm_custom_field_pool (entity_type, field_type);
CREATE INDEX IF NOT EXISTS idx_custom_field_sort_user_entity ON crm_custom_field_sort (user_id, entity_type);

DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_trigger WHERE tgname = 'trg_custom_field_update_time') THEN
        CREATE TRIGGER trg_custom_field_update_time
            BEFORE UPDATE ON crm_custom_field
            FOR EACH ROW EXECUTE FUNCTION update_timestamp();
    END IF;
END $$;

DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_trigger WHERE tgname = 'trg_custom_field_sort_update_time') THEN
        CREATE TRIGGER trg_custom_field_sort_update_time
            BEFORE UPDATE ON crm_custom_field_sort
            FOR EACH ROW EXECUTE FUNCTION update_timestamp();
    END IF;
END $$;

WITH system_fields (
    field_id, entity_type, field_name, field_label, field_type, column_name, column_type,
    default_value, placeholder, is_required, is_searchable, is_show_in_list, is_unique,
    options, validation_rules, sort_order
) AS (
    VALUES
        (370000000000001::BIGINT, 'customer', 'companyName', '公司名称', 'text', 'company_name', 'VARCHAR(255)', NULL, '请输入公司名称', 1, 1, 1, 0, NULL, NULL, 10),
        (370000000000002::BIGINT, 'customer', 'industry', '所属行业', 'text', 'industry', 'VARCHAR(100)', NULL, '请输入所属行业', 0, 1, 1, 0, NULL, NULL, 20),
        (370000000000003::BIGINT, 'customer', 'stage', '商机阶段', 'select', 'stage', 'VARCHAR(50)', 'lead', '请选择商机阶段', 0, 1, 1, 0, '[{"value":"lead","label":"线索"},{"value":"qualified","label":"资格审核"},{"value":"proposal","label":"方案报价"},{"value":"negotiation","label":"谈判中"},{"value":"closed","label":"已成交"},{"value":"lost","label":"已流失"}]', NULL, 30),
        (370000000000004::BIGINT, 'customer', 'level', '客户级别', 'select', 'level', 'VARCHAR(10)', NULL, '请选择客户级别', 0, 1, 1, 0, '[{"value":"A","label":"A 级客户"},{"value":"B","label":"B 级客户"},{"value":"C","label":"C 级客户"}]', NULL, 40),
        (370000000000005::BIGINT, 'customer', 'source', '客户来源', 'text', 'source', 'VARCHAR(100)', NULL, '请输入客户来源', 0, 1, 1, 0, NULL, NULL, 50),
        (370000000000006::BIGINT, 'customer', 'website', '公司网站', 'text', 'website', 'VARCHAR(255)', NULL, '请输入公司网站', 0, 1, 1, 0, NULL, NULL, 60),
        (370000000000007::BIGINT, 'customer', 'quotation', '预计成交金额', 'number', 'quotation', 'DECIMAL(15,2)', NULL, '请输入预计成交金额', 0, 1, 1, 0, NULL, '{"min":0}', 70),
        (370000000000008::BIGINT, 'customer', 'address', '客户地址', 'textarea', 'address', 'VARCHAR(500)', NULL, '请输入客户地址', 0, 1, 1, 0, NULL, NULL, 80),
        (370000000000009::BIGINT, 'customer', 'nextFollowTime', '下次跟进时间', 'datetime', 'next_follow_time', 'TIMESTAMP', NULL, '请选择下次跟进时间', 0, 1, 1, 0, NULL, NULL, 90),
        (370000000000010::BIGINT, 'customer', 'remark', '备注', 'textarea', 'remark', 'TEXT', NULL, '请输入备注', 0, 1, 1, 0, NULL, NULL, 100),
        (370000000000011::BIGINT, 'customer', 'primaryContactName', '主要联系人', 'text', 'primary_contact_name', 'VARCHAR(100)', NULL, NULL, 0, 1, 1, 0, NULL, NULL, 110),
        (370000000000012::BIGINT, 'customer', 'primaryContactPhone', '联系电话', 'text', 'primary_contact_phone', 'VARCHAR(50)', NULL, NULL, 0, 1, 1, 0, NULL, NULL, 120),
        (370000000000101::BIGINT, 'contact', 'name', '姓名', 'text', 'name', 'VARCHAR(100)', NULL, '请输入姓名', 1, 1, 1, 0, NULL, NULL, 10),
        (370000000000102::BIGINT, 'contact', 'position', '职位', 'text', 'position', 'VARCHAR(100)', NULL, '请输入职位', 0, 1, 1, 0, NULL, NULL, 20),
        (370000000000103::BIGINT, 'contact', 'phone', '电话', 'text', 'phone', 'VARCHAR(50)', NULL, '请输入电话', 0, 1, 1, 0, NULL, NULL, 30),
        (370000000000104::BIGINT, 'contact', 'email', '邮箱', 'text', 'email', 'VARCHAR(100)', NULL, '请输入邮箱', 0, 1, 1, 0, NULL, NULL, 40),
        (370000000000105::BIGINT, 'contact', 'wechat', '微信', 'text', 'wechat', 'VARCHAR(100)', NULL, '请输入微信号', 0, 1, 1, 0, NULL, NULL, 50),
        (370000000000106::BIGINT, 'contact', 'notes', '备注', 'textarea', 'notes', 'TEXT', NULL, '请输入备注', 0, 1, 1, 0, NULL, NULL, 60),
        (370000000000107::BIGINT, 'contact', 'isPrimary', '主要联系人', 'checkbox', 'is_primary', 'SMALLINT', '0', NULL, 0, 1, 1, 0, NULL, NULL, 70),
        (370000000000201::BIGINT, 'relation', 'name', '关系人', 'text', 'name', 'VARCHAR(100)', NULL, '请输入关系人姓名', 1, 1, 1, 0, NULL, NULL, 10),
        (370000000000202::BIGINT, 'relation', 'relationType', '关系类型', 'select', 'relation_type', 'VARCHAR(50)', 'other', '请选择关系类型', 0, 1, 1, 0, '[{"value":"decision_maker","label":"决策人"},{"value":"influencer","label":"影响人"},{"value":"partner","label":"合作伙伴"},{"value":"customer_contact","label":"客户联系人"},{"value":"other","label":"其他"}]', NULL, 20),
        (370000000000203::BIGINT, 'relation', 'phone', '电话', 'text', 'phone', 'VARCHAR(50)', NULL, '请输入电话', 0, 1, 1, 0, NULL, NULL, 30),
        (370000000000204::BIGINT, 'relation', 'email', '邮箱', 'text', 'email', 'VARCHAR(100)', NULL, '请输入邮箱', 0, 1, 1, 0, NULL, NULL, 40),
        (370000000000205::BIGINT, 'relation', 'wechat', '微信', 'text', 'wechat', 'VARCHAR(100)', NULL, '请输入微信号', 0, 1, 1, 0, NULL, NULL, 50),
        (370000000000206::BIGINT, 'relation', 'company', '所属公司', 'text', 'company', 'VARCHAR(255)', NULL, '请输入所属公司', 0, 1, 1, 0, NULL, NULL, 60),
        (370000000000207::BIGINT, 'relation', 'source', '来源', 'select', 'source', 'VARCHAR(50)', 'manual', '请选择来源', 0, 1, 1, 0, '[{"value":"manual","label":"手动创建"},{"value":"customer_contact","label":"客户联系人"},{"value":"other","label":"其他"}]', NULL, 70),
        (370000000000208::BIGINT, 'relation', 'remark', '备注', 'textarea', 'remark', 'TEXT', NULL, '请输入备注', 0, 1, 1, 0, NULL, NULL, 80),
        (370000000000301::BIGINT, 'product', 'productName', '产品名称', 'text', 'product_name', 'VARCHAR(255)', NULL, '请输入产品名称', 1, 1, 1, 0, NULL, NULL, 10),
        (370000000000302::BIGINT, 'product', 'productCode', '产品编码', 'text', 'product_code', 'VARCHAR(100)', NULL, '请输入产品编码', 0, 1, 1, 1, NULL, NULL, 20),
        (370000000000303::BIGINT, 'product', 'productType', '产品类型', 'select', 'product_type', 'VARCHAR(50)', 'goods', '请选择产品类型', 1, 1, 1, 0, '[{"value":"goods","label":"实物产品"},{"value":"service","label":"服务产品"}]', NULL, 30),
        (370000000000304::BIGINT, 'product', 'unit', '单位', 'select', 'unit', 'VARCHAR(50)', NULL, '请选择单位', 0, 1, 1, 0, '[{"value":"piece","label":"件"},{"value":"set","label":"套"},{"value":"box","label":"盒"}]', NULL, 40),
        (370000000000305::BIGINT, 'product', 'standardPrice', '标准价格', 'number', 'standard_price', 'NUMERIC(18,2)', NULL, '请输入标准价格', 0, 1, 1, 0, NULL, '{"min":0}', 50),
        (370000000000306::BIGINT, 'product', 'costPrice', '成本价格', 'number', 'cost_price', 'NUMERIC(18,2)', NULL, '请输入成本价格', 0, 1, 1, 0, NULL, '{"min":0}', 60),
        (370000000000307::BIGINT, 'product', 'status', '产品状态', 'select', 'status', 'VARCHAR(20)', 'active', '请选择产品状态', 1, 1, 1, 0, '[{"value":"active","label":"启用"},{"value":"inactive","label":"停用"}]', NULL, 70),
        (370000000000308::BIGINT, 'product', 'description', '产品描述', 'textarea', 'description', 'TEXT', NULL, '请输入产品描述', 0, 1, 1, 0, NULL, NULL, 80)
)
INSERT INTO crm_custom_field (
    field_id, entity_type, field_name, field_label, field_type, field_source, column_name, column_type,
    default_value, placeholder, is_required, is_searchable, is_show_in_list, is_unique,
    options, validation_rules, sort_order, status, create_user_id, create_time, update_time
)
SELECT field_id, entity_type, field_name, field_label, field_type, 'system', column_name, column_type,
       default_value, placeholder, is_required, is_searchable, is_show_in_list, is_unique,
       options, validation_rules, sort_order, 1, 1, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP
FROM system_fields sf
WHERE NOT EXISTS (
    SELECT 1
    FROM crm_custom_field existing
    WHERE existing.entity_type = sf.entity_type
      AND existing.field_name = sf.field_name
)
  AND NOT EXISTS (
      SELECT 1
      FROM crm_custom_field existing
      WHERE existing.field_id = sf.field_id
  );

WITH system_fields (
    entity_type, field_name, field_label, field_type, column_name, column_type,
    default_value, placeholder, is_required, is_searchable, is_show_in_list, is_unique,
    options, validation_rules, sort_order
) AS (
    VALUES
        ('customer', 'companyName', '公司名称', 'text', 'company_name', 'VARCHAR(255)', NULL, '请输入公司名称', 1, 1, 1, 0, NULL, NULL, 10),
        ('customer', 'industry', '所属行业', 'text', 'industry', 'VARCHAR(100)', NULL, '请输入所属行业', 0, 1, 1, 0, NULL, NULL, 20),
        ('customer', 'stage', '商机阶段', 'select', 'stage', 'VARCHAR(50)', 'lead', '请选择商机阶段', 0, 1, 1, 0, '[{"value":"lead","label":"线索"},{"value":"qualified","label":"资格审核"},{"value":"proposal","label":"方案报价"},{"value":"negotiation","label":"谈判中"},{"value":"closed","label":"已成交"},{"value":"lost","label":"已流失"}]', NULL, 30),
        ('customer', 'level', '客户级别', 'select', 'level', 'VARCHAR(10)', NULL, '请选择客户级别', 0, 1, 1, 0, '[{"value":"A","label":"A 级客户"},{"value":"B","label":"B 级客户"},{"value":"C","label":"C 级客户"}]', NULL, 40),
        ('customer', 'source', '客户来源', 'text', 'source', 'VARCHAR(100)', NULL, '请输入客户来源', 0, 1, 1, 0, NULL, NULL, 50),
        ('customer', 'website', '公司网站', 'text', 'website', 'VARCHAR(255)', NULL, '请输入公司网站', 0, 1, 1, 0, NULL, NULL, 60),
        ('customer', 'quotation', '预计成交金额', 'number', 'quotation', 'DECIMAL(15,2)', NULL, '请输入预计成交金额', 0, 1, 1, 0, NULL, '{"min":0}', 70),
        ('customer', 'address', '客户地址', 'textarea', 'address', 'VARCHAR(500)', NULL, '请输入客户地址', 0, 1, 1, 0, NULL, NULL, 80),
        ('customer', 'nextFollowTime', '下次跟进时间', 'datetime', 'next_follow_time', 'TIMESTAMP', NULL, '请选择下次跟进时间', 0, 1, 1, 0, NULL, NULL, 90),
        ('customer', 'remark', '备注', 'textarea', 'remark', 'TEXT', NULL, '请输入备注', 0, 1, 1, 0, NULL, NULL, 100),
        ('customer', 'primaryContactName', '主要联系人', 'text', 'primary_contact_name', 'VARCHAR(100)', NULL, NULL, 0, 1, 1, 0, NULL, NULL, 110),
        ('customer', 'primaryContactPhone', '联系电话', 'text', 'primary_contact_phone', 'VARCHAR(50)', NULL, NULL, 0, 1, 1, 0, NULL, NULL, 120),
        ('contact', 'name', '姓名', 'text', 'name', 'VARCHAR(100)', NULL, '请输入姓名', 1, 1, 1, 0, NULL, NULL, 10),
        ('contact', 'position', '职位', 'text', 'position', 'VARCHAR(100)', NULL, '请输入职位', 0, 1, 1, 0, NULL, NULL, 20),
        ('contact', 'phone', '电话', 'text', 'phone', 'VARCHAR(50)', NULL, '请输入电话', 0, 1, 1, 0, NULL, NULL, 30),
        ('contact', 'email', '邮箱', 'text', 'email', 'VARCHAR(100)', NULL, '请输入邮箱', 0, 1, 1, 0, NULL, NULL, 40),
        ('contact', 'wechat', '微信', 'text', 'wechat', 'VARCHAR(100)', NULL, '请输入微信号', 0, 1, 1, 0, NULL, NULL, 50),
        ('contact', 'notes', '备注', 'textarea', 'notes', 'TEXT', NULL, '请输入备注', 0, 1, 1, 0, NULL, NULL, 60),
        ('contact', 'isPrimary', '主要联系人', 'checkbox', 'is_primary', 'SMALLINT', '0', NULL, 0, 1, 1, 0, NULL, NULL, 70),
        ('relation', 'name', '关系人', 'text', 'name', 'VARCHAR(100)', NULL, '请输入关系人姓名', 1, 1, 1, 0, NULL, NULL, 10),
        ('relation', 'relationType', '关系类型', 'select', 'relation_type', 'VARCHAR(50)', 'other', '请选择关系类型', 0, 1, 1, 0, '[{"value":"decision_maker","label":"决策人"},{"value":"influencer","label":"影响人"},{"value":"partner","label":"合作伙伴"},{"value":"customer_contact","label":"客户联系人"},{"value":"other","label":"其他"}]', NULL, 20),
        ('relation', 'phone', '电话', 'text', 'phone', 'VARCHAR(50)', NULL, '请输入电话', 0, 1, 1, 0, NULL, NULL, 30),
        ('relation', 'email', '邮箱', 'text', 'email', 'VARCHAR(100)', NULL, '请输入邮箱', 0, 1, 1, 0, NULL, NULL, 40),
        ('relation', 'wechat', '微信', 'text', 'wechat', 'VARCHAR(100)', NULL, '请输入微信号', 0, 1, 1, 0, NULL, NULL, 50),
        ('relation', 'company', '所属公司', 'text', 'company', 'VARCHAR(255)', NULL, '请输入所属公司', 0, 1, 1, 0, NULL, NULL, 60),
        ('relation', 'source', '来源', 'select', 'source', 'VARCHAR(50)', 'manual', '请选择来源', 0, 1, 1, 0, '[{"value":"manual","label":"手动创建"},{"value":"customer_contact","label":"客户联系人"},{"value":"other","label":"其他"}]', NULL, 70),
        ('relation', 'remark', '备注', 'textarea', 'remark', 'TEXT', NULL, '请输入备注', 0, 1, 1, 0, NULL, NULL, 80),
        ('product', 'productName', '产品名称', 'text', 'product_name', 'VARCHAR(255)', NULL, '请输入产品名称', 1, 1, 1, 0, NULL, NULL, 10),
        ('product', 'productCode', '产品编码', 'text', 'product_code', 'VARCHAR(100)', NULL, '请输入产品编码', 0, 1, 1, 1, NULL, NULL, 20),
        ('product', 'productType', '产品类型', 'select', 'product_type', 'VARCHAR(50)', 'goods', '请选择产品类型', 1, 1, 1, 0, '[{"value":"goods","label":"实物产品"},{"value":"service","label":"服务产品"}]', NULL, 30),
        ('product', 'unit', '单位', 'select', 'unit', 'VARCHAR(50)', NULL, '请选择单位', 0, 1, 1, 0, '[{"value":"piece","label":"件"},{"value":"set","label":"套"},{"value":"box","label":"盒"}]', NULL, 40),
        ('product', 'standardPrice', '标准价格', 'number', 'standard_price', 'NUMERIC(18,2)', NULL, '请输入标准价格', 0, 1, 1, 0, NULL, '{"min":0}', 50),
        ('product', 'costPrice', '成本价格', 'number', 'cost_price', 'NUMERIC(18,2)', NULL, '请输入成本价格', 0, 1, 1, 0, NULL, '{"min":0}', 60),
        ('product', 'status', '产品状态', 'select', 'status', 'VARCHAR(20)', 'active', '请选择产品状态', 1, 1, 1, 0, '[{"value":"active","label":"启用"},{"value":"inactive","label":"停用"}]', NULL, 70),
        ('product', 'description', '产品描述', 'textarea', 'description', 'TEXT', NULL, '请输入产品描述', 0, 1, 1, 0, NULL, NULL, 80)
)
UPDATE crm_custom_field cf
SET field_source = 'system',
    field_label = sf.field_label,
    field_type = sf.field_type,
    column_name = sf.column_name,
    column_type = sf.column_type,
    default_value = sf.default_value,
    placeholder = sf.placeholder,
    is_required = sf.is_required,
    is_searchable = sf.is_searchable,
    is_show_in_list = sf.is_show_in_list,
    is_unique = sf.is_unique,
    options = sf.options,
    validation_rules = sf.validation_rules,
    sort_order = sf.sort_order,
    status = 1,
    update_time = CURRENT_TIMESTAMP
FROM system_fields sf
WHERE cf.entity_type = sf.entity_type
  AND cf.field_name = sf.field_name
  AND (
      cf.field_source IS DISTINCT FROM 'system'
      OR cf.column_name IS DISTINCT FROM sf.column_name
      OR cf.column_type IS DISTINCT FROM sf.column_type
  );

INSERT INTO manager_menu (menu_id, parent_id, realm, realm_name, type)
VALUES (2502, 2500, 'addressBook:detail', '详情', 5)
ON CONFLICT (menu_id) DO NOTHING;

INSERT INTO manager_role_menu (id, role_id, menu_id, data_scope, create_user_id, create_time)
SELECT r.role_id + 2502,
       r.role_id,
       2502,
       5,
       1,
       CURRENT_TIMESTAMP
FROM manager_role r
WHERE r.realm = 'super_admin'
  AND NOT EXISTS (
      SELECT 1
      FROM manager_role_menu rm
      WHERE rm.role_id = r.role_id
        AND rm.menu_id = 2502
  )
ON CONFLICT (id) DO NOTHING;
$wk_source_v37$),

-- ===== V38__single_weknora_runtime_defaults.sql =====
(39, '38', 'single weknora runtime defaults', 'V38__single_weknora_runtime_defaults.sql', 1309238031, $wk_source_v38$
-- WEKNORA runtime defaults for single-node deployments.
-- Earlier single-node seeds wrote weknora_enabled=false into crm_system_config.
-- Because database config has priority, that disabled RAG even when deployment
-- configuration provided a valid WEKNORA service, API key, and knowledge base.
UPDATE crm_system_config enabled_cfg
SET config_value = '',
    update_time = CURRENT_TIMESTAMP
WHERE enabled_cfg.config_key = 'weknora_enabled'
  AND LOWER(TRIM(COALESCE(enabled_cfg.config_value, ''))) = 'false'
  AND NOT EXISTS (
      SELECT 1
      FROM crm_system_config configured
      WHERE configured.config_key IN ('weknora_base_url', 'weknora_api_key', 'weknora_knowledge_base_id')
        AND COALESCE(TRIM(configured.config_value), '') <> ''
  );

WITH seed_config(config_id, config_key, config_value, config_type, description) AS (
    VALUES
        (101::BIGINT, 'weknora_enabled', '', 'weknora', 'WeKnora enabled; blank follows runtime WEKNORA configuration'),
        (102::BIGINT, 'weknora_base_url', '', 'weknora', 'WeKnora API base URL'),
        (103::BIGINT, 'weknora_api_key', '', 'weknora', 'WeKnora API key'),
        (104::BIGINT, 'weknora_knowledge_base_id', '', 'weknora', 'Default WeKnora knowledge base ID'),
        (105::BIGINT, 'weknora_match_count', '5', 'weknora', 'WeKnora max match count'),
        (106::BIGINT, 'weknora_vector_threshold', '0.5', 'weknora', 'WeKnora vector threshold'),
        (107::BIGINT, 'weknora_auto_rag_enabled', 'true', 'weknora', 'WeKnora auto RAG enabled')
)
INSERT INTO crm_system_config (config_id, config_key, config_value, config_type, description, create_time)
SELECT sc.config_id,
       sc.config_key,
       sc.config_value,
       sc.config_type,
       sc.description,
       CURRENT_TIMESTAMP
FROM seed_config sc
WHERE NOT EXISTS (
    SELECT 1
    FROM crm_system_config existing
    WHERE existing.config_key = sc.config_key
)
  AND NOT EXISTS (
      SELECT 1
      FROM crm_system_config existing
      WHERE existing.config_id = sc.config_id
  );
$wk_source_v38$),

-- ===== V39__drop_knowledge_content_btree_index.sql =====
(40, '39', 'drop knowledge content btree index', 'V39__drop_knowledge_content_btree_index.sql', -2042051963, $wk_source_v39$
DROP INDEX IF EXISTS ft_content;
$wk_source_v39$),

-- ===== V40__create_im_tables.sql =====
(41, '40', 'create im tables', 'V40__create_im_tables.sql', 1499989715, $wk_source_v40$
-- ============================================
-- V40: Instant Messaging Phase 1 — direct-message tables + permission
-- Single-tenant: no tenant_id; scoping is by conversation membership.
-- ============================================

CREATE TABLE IF NOT EXISTS crm_im_conversation (
    id              BIGINT PRIMARY KEY,
    type            VARCHAR(20)  NOT NULL DEFAULT 'direct',
    member_key      VARCHAR(64),
    last_message_id BIGINT,
    create_time     TIMESTAMP(6),
    update_time     TIMESTAMP(6)
);
COMMENT ON TABLE crm_im_conversation IS 'IM 会话';
COMMENT ON COLUMN crm_im_conversation.type IS '会话类型: direct';
COMMENT ON COLUMN crm_im_conversation.member_key IS '私聊去重键: 两个用户ID升序拼接 minId_maxId';
-- Unique direct conversation per user pair
CREATE UNIQUE INDEX IF NOT EXISTS uk_im_conversation_member_key
    ON crm_im_conversation (member_key) WHERE member_key IS NOT NULL;

CREATE TABLE IF NOT EXISTS crm_im_conversation_member (
    id                   BIGINT PRIMARY KEY,
    conversation_id      BIGINT NOT NULL,
    user_id              BIGINT NOT NULL,
    last_read_message_id BIGINT NOT NULL DEFAULT 0,
    create_time          TIMESTAMP(6),
    update_time          TIMESTAMP(6)
);
COMMENT ON TABLE crm_im_conversation_member IS 'IM 会话成员';
CREATE UNIQUE INDEX IF NOT EXISTS uk_im_member_conv_user
    ON crm_im_conversation_member (conversation_id, user_id);
CREATE INDEX IF NOT EXISTS idx_im_member_user ON crm_im_conversation_member (user_id);

CREATE TABLE IF NOT EXISTS crm_im_message (
    id              BIGINT PRIMARY KEY,
    conversation_id BIGINT NOT NULL,
    sender_id       BIGINT NOT NULL,
    content_type    VARCHAR(20) NOT NULL DEFAULT 'text',
    content         TEXT,
    attachment_name VARCHAR(255),
    attachment_path VARCHAR(500),
    attachment_size BIGINT,
    attachment_mime VARCHAR(100),
    status          VARCHAR(20) NOT NULL DEFAULT 'normal',
    create_time     TIMESTAMP(6),
    update_time     TIMESTAMP(6)
);
COMMENT ON TABLE crm_im_message IS 'IM 消息';
COMMENT ON COLUMN crm_im_message.content_type IS 'text/image/file';
COMMENT ON COLUMN crm_im_message.status IS 'normal/recalled';
CREATE INDEX IF NOT EXISTS idx_im_message_conv ON crm_im_message (conversation_id, id);

-- Permission menu for IM, granted to all existing roles (removable in role mgmt).
INSERT INTO manager_menu (menu_id, parent_id, realm, realm_name, type)
SELECT 9001, 0, 'im', '即时通讯', 3
WHERE NOT EXISTS (SELECT 1 FROM manager_menu WHERE menu_id = 9001);

INSERT INTO manager_role_menu (id, role_id, menu_id, data_scope, create_time)
SELECT (9001000000000 + r.role_id), r.role_id, 9001, 5, now()
FROM manager_role r
WHERE NOT EXISTS (
    SELECT 1 FROM manager_role_menu rm WHERE rm.role_id = r.role_id AND rm.menu_id = 9001
)
ON CONFLICT (id) DO NOTHING;
$wk_source_v40$),

-- ===== V41__fix_im_menu_type.sql =====
(42, '41', 'fix im menu type', 'V41__fix_im_menu_type.sql', -860892592, $wk_source_v41$
-- ============================================
-- V41: Fix IM permission menu type.
-- V40 created the `im` permission with type=3 (菜单), but @RequirePermission
-- checks function-permission rows (type=5, 功能), like user:create / addressBook:list.
-- Correct the type so the `im` permission is actually recognized.
-- ============================================

UPDATE manager_menu SET type = 5 WHERE menu_id = 9001 AND realm = 'im';
$wk_source_v41$),

-- ===== V42__im_channels.sql =====
(43, '42', 'im channels', 'V42__im_channels.sql', 853808566, $wk_source_v42$
-- ============================================
-- V42: IM group channels. Extends crm_im_conversation (type now direct|channel).
-- ============================================
ALTER TABLE crm_im_conversation ADD COLUMN IF NOT EXISTS name VARCHAR(100);
ALTER TABLE crm_im_conversation ADD COLUMN IF NOT EXISTS description VARCHAR(500);
ALTER TABLE crm_im_conversation ADD COLUMN IF NOT EXISTS visibility VARCHAR(16);
ALTER TABLE crm_im_conversation ADD COLUMN IF NOT EXISTS owner_id BIGINT;

COMMENT ON COLUMN crm_im_conversation.name IS '频道名称（direct 为空）';
COMMENT ON COLUMN crm_im_conversation.visibility IS 'public/private（direct 为空）';
COMMENT ON COLUMN crm_im_conversation.owner_id IS '频道创建者用户ID';

CREATE INDEX IF NOT EXISTS idx_im_conv_channel ON crm_im_conversation (type, visibility);
$wk_source_v42$),

-- ===== V43__im_phase3.sql =====
(44, '43', 'im phase3', 'V43__im_phase3.sql', -1565423081, $wk_source_v43$
-- ============================================
-- V43: IM Phase 3 — reactions, @mentions, threads
-- ============================================
CREATE TABLE IF NOT EXISTS crm_im_message_reaction (
    id              BIGINT PRIMARY KEY,
    message_id      BIGINT NOT NULL,
    conversation_id BIGINT NOT NULL,
    user_id         BIGINT NOT NULL,
    emoji           VARCHAR(32) NOT NULL,
    create_time     TIMESTAMP DEFAULT CURRENT_TIMESTAMP
);
CREATE UNIQUE INDEX IF NOT EXISTS uk_im_reaction ON crm_im_message_reaction (message_id, user_id, emoji);
CREATE INDEX IF NOT EXISTS idx_im_reaction_msg ON crm_im_message_reaction (message_id);

ALTER TABLE crm_im_message ADD COLUMN IF NOT EXISTS parent_id BIGINT;
ALTER TABLE crm_im_message ADD COLUMN IF NOT EXISTS reply_count INT DEFAULT 0;
ALTER TABLE crm_im_message ADD COLUMN IF NOT EXISTS last_reply_time TIMESTAMP;
ALTER TABLE crm_im_message ADD COLUMN IF NOT EXISTS mentioned_user_ids VARCHAR(500);
ALTER TABLE crm_im_message ADD COLUMN IF NOT EXISTS mention_all BOOLEAN DEFAULT false;

COMMENT ON COLUMN crm_im_message.parent_id IS '话题根消息ID（普通/根消息为空）';
COMMENT ON COLUMN crm_im_message.reply_count IS '根消息的话题回复数';
COMMENT ON COLUMN crm_im_message.mentioned_user_ids IS '@提及的用户ID(csv)';

CREATE INDEX IF NOT EXISTS idx_im_msg_conv_parent ON crm_im_message (conversation_id, parent_id);
$wk_source_v43$),

-- ===== V44__create_candidate_hr.sql =====
(45, '44', 'create candidate hr', 'V44__create_candidate_hr.sql', -1911482318, $wk_source_v44$
CREATE TABLE IF NOT EXISTS crm_candidate (
    candidate_id BIGINT NOT NULL,
    name VARCHAR(100) NOT NULL,
    phone VARCHAR(50) DEFAULT NULL,
    email VARCHAR(100) DEFAULT NULL,
    wechat VARCHAR(100) DEFAULT NULL,
    current_company VARCHAR(255) DEFAULT NULL,
    current_position VARCHAR(100) DEFAULT NULL,
    applied_position VARCHAR(150) DEFAULT NULL,
    stage VARCHAR(50) NOT NULL DEFAULT 'new',
    source VARCHAR(100) DEFAULT NULL,
    education VARCHAR(100) DEFAULT NULL,
    school VARCHAR(150) DEFAULT NULL,
    major VARCHAR(150) DEFAULT NULL,
    work_years NUMERIC(5,1) DEFAULT NULL,
    expected_city VARCHAR(100) DEFAULT NULL,
    expected_salary VARCHAR(100) DEFAULT NULL,
    skill_tags TEXT DEFAULT NULL,
    resume_summary TEXT DEFAULT NULL,
    ai_evaluation TEXT DEFAULT NULL,
    ai_parse_snapshot TEXT DEFAULT NULL,
    conflict_snapshot TEXT DEFAULT NULL,
    owner_id BIGINT DEFAULT NULL,
    remark TEXT DEFAULT NULL,
    last_contact_time TIMESTAMP DEFAULT NULL,
    next_step_time TIMESTAMP DEFAULT NULL,
    status SMALLINT NOT NULL DEFAULT 1,
    create_user_id BIGINT DEFAULT NULL,
    update_user_id BIGINT DEFAULT NULL,
    create_time TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    update_time TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (candidate_id)
);

CREATE INDEX IF NOT EXISTS idx_candidate_name ON crm_candidate (name);
CREATE INDEX IF NOT EXISTS idx_candidate_phone ON crm_candidate (phone);
CREATE INDEX IF NOT EXISTS idx_candidate_email ON crm_candidate (email);
CREATE INDEX IF NOT EXISTS idx_candidate_stage ON crm_candidate (stage);
CREATE INDEX IF NOT EXISTS idx_candidate_owner ON crm_candidate (owner_id);
CREATE INDEX IF NOT EXISTS idx_candidate_status ON crm_candidate (status);

DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_trigger WHERE tgname = 'trg_candidate_update_time') THEN
        CREATE TRIGGER trg_candidate_update_time
            BEFORE UPDATE ON crm_candidate
            FOR EACH ROW EXECUTE FUNCTION update_timestamp();
    END IF;
END $$;

ALTER TABLE crm_chat_session
    ADD COLUMN IF NOT EXISTS candidate_id BIGINT;

ALTER TABLE crm_schedule
    ADD COLUMN IF NOT EXISTS candidate_id BIGINT;

ALTER TABLE crm_task
    ADD COLUMN IF NOT EXISTS candidate_id BIGINT;

ALTER TABLE crm_knowledge
    ADD COLUMN IF NOT EXISTS candidate_id BIGINT;

CREATE INDEX IF NOT EXISTS idx_chat_session_candidate ON crm_chat_session (candidate_id);
CREATE INDEX IF NOT EXISTS idx_schedule_candidate ON crm_schedule (candidate_id);
CREATE INDEX IF NOT EXISTS idx_task_candidate ON crm_task (candidate_id);
CREATE INDEX IF NOT EXISTS idx_knowledge_candidate ON crm_knowledge (candidate_id);

INSERT INTO manager_menu (menu_id, parent_id, realm, realm_name, type)
VALUES
    (2600, 0, 'candidate', '人力', 3),
    (2601, 2600, 'candidate:create', '新建候选人', 5),
    (2602, 2600, 'candidate:view', '查看候选人', 5),
    (2603, 2600, 'candidate:edit', '编辑候选人', 5),
    (2604, 2600, 'candidate:delete', '删除候选人', 5),
    (2605, 2600, 'candidate:import', '导入候选人', 5),
    (2606, 2600, 'candidate:export', '导出候选人', 5),
    (2607, 2600, 'candidate:change_stage', '变更阶段', 5)
ON CONFLICT (menu_id) DO NOTHING;

INSERT INTO manager_role_menu (id, role_id, menu_id, data_scope, create_time)
SELECT 2600000000000 + m.menu_id,
       r.role_id,
       m.menu_id,
       5,
       CURRENT_TIMESTAMP
FROM manager_role r
JOIN manager_menu m ON m.menu_id IN (2600, 2601, 2602, 2603, 2604, 2605, 2606, 2607)
WHERE r.realm = 'super_admin'
  AND NOT EXISTS (
      SELECT 1
      FROM manager_role_menu rm
      WHERE rm.role_id = r.role_id
        AND rm.menu_id = m.menu_id
  );

WITH candidate_fields (
    field_id, entity_type, field_name, field_label, field_type, column_name, column_type,
    default_value, placeholder, is_required, is_searchable, is_show_in_list, is_unique,
    options, validation_rules, sort_order
) AS (
    VALUES
        (370000000000401::BIGINT, 'candidate', 'name', '姓名', 'text', 'name', 'VARCHAR(100)', NULL, '请输入候选人姓名', 1, 1, 1, 0, NULL, NULL, 10),
        (370000000000402::BIGINT, 'candidate', 'phone', '手机号', 'text', 'phone', 'VARCHAR(50)', NULL, '请输入手机号', 0, 1, 1, 1, NULL, NULL, 20),
        (370000000000403::BIGINT, 'candidate', 'email', '邮箱', 'text', 'email', 'VARCHAR(100)', NULL, '请输入邮箱', 0, 1, 1, 1, NULL, NULL, 30),
        (370000000000404::BIGINT, 'candidate', 'appliedPosition', '应聘岗位', 'text', 'applied_position', 'VARCHAR(150)', NULL, '请输入应聘岗位', 0, 1, 1, 0, NULL, NULL, 40),
        (370000000000405::BIGINT, 'candidate', 'stage', '候选人阶段', 'select', 'stage', 'VARCHAR(50)', 'new', '请选择候选人阶段', 0, 1, 1, 0, '[{"value":"new","label":"新候选人"},{"value":"screening","label":"初筛"},{"value":"interviewing","label":"面试中"},{"value":"offer","label":"Offer"},{"value":"hired","label":"已入职"},{"value":"rejected","label":"已淘汰"}]', NULL, 50),
        (370000000000406::BIGINT, 'candidate', 'currentCompany', '当前公司', 'text', 'current_company', 'VARCHAR(255)', NULL, '请输入当前公司', 0, 1, 1, 0, NULL, NULL, 60),
        (370000000000407::BIGINT, 'candidate', 'currentPosition', '当前职位', 'text', 'current_position', 'VARCHAR(100)', NULL, '请输入当前职位', 0, 1, 1, 0, NULL, NULL, 70),
        (370000000000408::BIGINT, 'candidate', 'education', '学历', 'text', 'education', 'VARCHAR(100)', NULL, '请输入学历', 0, 1, 1, 0, NULL, NULL, 80),
        (370000000000409::BIGINT, 'candidate', 'school', '学校', 'text', 'school', 'VARCHAR(150)', NULL, '请输入学校', 0, 1, 1, 0, NULL, NULL, 90),
        (370000000000410::BIGINT, 'candidate', 'major', '专业', 'text', 'major', 'VARCHAR(150)', NULL, '请输入专业', 0, 1, 0, 0, NULL, NULL, 100),
        (370000000000411::BIGINT, 'candidate', 'workYears', '工作年限', 'number', 'work_years', 'NUMERIC(5,1)', NULL, '请输入工作年限', 0, 1, 1, 0, NULL, '{"min":0}', 110),
        (370000000000412::BIGINT, 'candidate', 'expectedCity', '期望城市', 'text', 'expected_city', 'VARCHAR(100)', NULL, '请输入期望城市', 0, 1, 1, 0, NULL, NULL, 120),
        (370000000000413::BIGINT, 'candidate', 'expectedSalary', '期望薪资', 'text', 'expected_salary', 'VARCHAR(100)', NULL, '请输入期望薪资', 0, 1, 1, 0, NULL, NULL, 130),
        (370000000000414::BIGINT, 'candidate', 'skillTags', '技能标签', 'textarea', 'skill_tags', 'TEXT', NULL, '请输入技能标签', 0, 1, 1, 0, NULL, NULL, 140),
        (370000000000415::BIGINT, 'candidate', 'resumeSummary', '简历摘要', 'textarea', 'resume_summary', 'TEXT', NULL, NULL, 0, 1, 0, 0, NULL, NULL, 150),
        (370000000000416::BIGINT, 'candidate', 'aiEvaluation', 'AI评估', 'textarea', 'ai_evaluation', 'TEXT', NULL, NULL, 0, 1, 0, 0, NULL, NULL, 160),
        (370000000000417::BIGINT, 'candidate', 'ownerId', '负责人', 'number', 'owner_id', 'BIGINT', NULL, NULL, 0, 1, 1, 0, NULL, NULL, 170),
        (370000000000418::BIGINT, 'candidate', 'source', '来源', 'text', 'source', 'VARCHAR(100)', NULL, '请输入来源', 0, 1, 1, 0, NULL, NULL, 180),
        (370000000000419::BIGINT, 'candidate', 'nextStepTime', '下一步时间', 'datetime', 'next_step_time', 'TIMESTAMP', NULL, '请选择下一步时间', 0, 1, 1, 0, NULL, NULL, 190),
        (370000000000420::BIGINT, 'candidate', 'remark', '备注', 'textarea', 'remark', 'TEXT', NULL, '请输入备注', 0, 1, 0, 0, NULL, NULL, 200)
)
INSERT INTO crm_custom_field (
    field_id, entity_type, field_name, field_label, field_type, field_source, column_name, column_type,
    default_value, placeholder, is_required, is_searchable, is_show_in_list, is_unique,
    options, validation_rules, sort_order, status, create_user_id, create_time, update_time
)
SELECT field_id, entity_type, field_name, field_label, field_type, 'system', column_name, column_type,
       default_value, placeholder, is_required, is_searchable, is_show_in_list, is_unique,
       options, validation_rules, sort_order, 1, 1, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP
FROM candidate_fields cf
WHERE NOT EXISTS (
    SELECT 1
    FROM crm_custom_field existing
    WHERE existing.entity_type = cf.entity_type
      AND existing.field_name = cf.field_name
)
  AND NOT EXISTS (
      SELECT 1
      FROM crm_custom_field existing
      WHERE existing.field_id = cf.field_id
  );
$wk_source_v44$),

-- ===== V45__candidate_stage_defaults.sql =====
(46, '45', 'candidate stage defaults', 'V45__candidate_stage_defaults.sql', -1837609374, $wk_source_v45$
UPDATE crm_custom_field
SET options = '[{"value":"new","label":"新候选人"},{"value":"screening","label":"初筛"},{"value":"interview_scheduled","label":"安排面试"},{"value":"interview_passed","label":"面试通过"},{"value":"offer","label":"Offer"},{"value":"hired","label":"已入职"},{"value":"rejected","label":"已淘汰"}]',
    update_time = CURRENT_TIMESTAMP
WHERE entity_type = 'candidate'
  AND field_name = 'stage'
  AND (
      options IS NULL
      OR options NOT LIKE '%interview_scheduled%'
      OR options NOT LIKE '%interview_passed%'
  );
$wk_source_v45$),

-- ===== V46__candidate_recruitment_fields.sql =====
(47, '46', 'candidate recruitment fields', 'V46__candidate_recruitment_fields.sql', -444076384, $wk_source_v46$
ALTER TABLE crm_candidate
    ADD COLUMN IF NOT EXISTS job_requirements TEXT DEFAULT NULL;

INSERT INTO crm_custom_field (
    field_id, entity_type, field_name, field_label, field_type, field_source, column_name, column_type,
    default_value, placeholder, is_required, is_searchable, is_show_in_list, is_unique,
    options, validation_rules, sort_order, status, create_user_id, create_time, update_time
)
SELECT
    370000000000421::BIGINT,
    'candidate',
    'jobRequirements',
    '岗位要求',
    'textarea',
    'system',
    'job_requirements',
    'TEXT',
    NULL,
    '请输入岗位职责、任职要求或招聘偏好',
    0,
    1,
    0,
    0,
    NULL,
    NULL,
    55,
    1,
    1,
    CURRENT_TIMESTAMP,
    CURRENT_TIMESTAMP
WHERE NOT EXISTS (
    SELECT 1 FROM crm_custom_field
    WHERE entity_type = 'candidate'
      AND field_name = 'jobRequirements'
);

UPDATE crm_custom_field
SET field_label = '岗位要求',
    field_type = 'textarea',
    field_source = 'system',
    column_name = 'job_requirements',
    column_type = 'TEXT',
    placeholder = '请输入岗位职责、任职要求或招聘偏好',
    is_searchable = 1,
    sort_order = 55,
    status = 1,
    update_time = CURRENT_TIMESTAMP
WHERE entity_type = 'candidate'
  AND field_name = 'jobRequirements';
$wk_source_v46$),

-- ===== V47__recruitment_job_module.sql =====
(48, '47', 'recruitment job module', 'V47__recruitment_job_module.sql', -488000102, $wk_source_v47$
CREATE TABLE IF NOT EXISTS crm_recruitment_job (
    recruitment_job_id BIGINT PRIMARY KEY,
    job_name VARCHAR(150) NOT NULL,
    department VARCHAR(100),
    headcount INTEGER,
    work_years NUMERIC(6, 1),
    education VARCHAR(100),
    city VARCHAR(100),
    salary_range VARCHAR(100),
    skill_tags VARCHAR(500),
    responsibilities TEXT,
    requirements TEXT,
    status VARCHAR(30) NOT NULL DEFAULT 'open',
    owner_id BIGINT,
    remark TEXT,
    del_flag INTEGER NOT NULL DEFAULT 0,
    create_user_id BIGINT,
    update_user_id BIGINT,
    create_time TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    update_time TIMESTAMP DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_crm_recruitment_job_status
    ON crm_recruitment_job(status, del_flag);

CREATE INDEX IF NOT EXISTS idx_crm_recruitment_job_owner
    ON crm_recruitment_job(owner_id);

ALTER TABLE crm_candidate
    ADD COLUMN IF NOT EXISTS recruitment_job_id BIGINT;

CREATE INDEX IF NOT EXISTS idx_crm_candidate_recruitment_job
    ON crm_candidate(recruitment_job_id);

INSERT INTO crm_recruitment_job (
    recruitment_job_id, job_name, department, headcount, work_years, education, city,
    salary_range, skill_tags, responsibilities, requirements, status, del_flag,
    create_user_id, update_user_id, create_time, update_time
) VALUES
(
    380000000000001, 'Java开发工程师', '研发部', 2, 3, '本科及以上', '上海',
    '20k-35k', 'Java, Spring Boot, PostgreSQL, Redis',
    '负责核心业务系统后端开发、接口设计、性能优化和线上问题排查。',
    '熟悉 Java 和 Spring Boot，有数据库建模经验，具备良好的问题定位和沟通能力。',
    'open', 0, 1, 1, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP
),
(
    380000000000002, '产品经理', '产品部', 1, 3, '本科及以上', '上海',
    '18k-30k', '需求分析, 原型设计, CRM, AI产品',
    '负责 CRM 与 AI 助手相关产品规划、需求拆解、验收和跨团队推进。',
    '具备 B 端产品经验，能沉淀业务流程并推动研发、设计、运营协作落地。',
    'open', 0, 1, 1, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP
)
ON CONFLICT (recruitment_job_id) DO NOTHING;
$wk_source_v47$),

-- ===== V48__candidate_avatar.sql =====
(49, '48', 'candidate avatar', 'V48__candidate_avatar.sql', -1455894106, $wk_source_v48$
ALTER TABLE crm_candidate
    ADD COLUMN IF NOT EXISTS avatar VARCHAR(500) DEFAULT NULL;

WITH candidate_avatar_field (
    field_id, entity_type, field_name, field_label, field_type, column_name, column_type,
    default_value, placeholder, is_required, is_searchable, is_show_in_list, is_unique,
    options, validation_rules, sort_order
) AS (
    VALUES
        (370000000000422::BIGINT, 'candidate', 'avatar', '头像', 'image', 'avatar', 'VARCHAR(500)', NULL, NULL, 0, 0, 0, 0, NULL, NULL, 15)
)
INSERT INTO crm_custom_field (
    field_id, entity_type, field_name, field_label, field_type, field_source, column_name, column_type,
    default_value, placeholder, is_required, is_searchable, is_show_in_list, is_unique,
    options, validation_rules, sort_order, status, create_user_id, create_time, update_time
)
SELECT field_id, entity_type, field_name, field_label, field_type, 'system', column_name, column_type,
       default_value, placeholder, is_required, is_searchable, is_show_in_list, is_unique,
       options, validation_rules, sort_order, 1, 1, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP
FROM candidate_avatar_field cf
WHERE NOT EXISTS (
    SELECT 1
    FROM crm_custom_field existing
    WHERE existing.entity_type = cf.entity_type
      AND existing.field_name = cf.field_name
)
  AND NOT EXISTS (
      SELECT 1
      FROM crm_custom_field existing
      WHERE existing.field_id = cf.field_id
  );
$wk_source_v48$);

-- 检查已有迁移记录；不伪造或覆盖历史 checksum。
DO $wk_check_history$
DECLARE problem TEXT;
BEGIN
    SELECT string_agg(COALESCE(version, '<repeatable>'), ', ') INTO problem
    FROM public.flyway_schema_history WHERE NOT success;
    IF problem IS NOT NULL THEN
        RAISE EXCEPTION '发现失败的 Flyway 记录：%。请先检查失败原因，本脚本不会删除历史记录。', problem;
    END IF;

    SELECT string_agg(version, ', ') INTO problem
    FROM (SELECT version FROM public.flyway_schema_history WHERE version IS NOT NULL
          GROUP BY version HAVING count(*) > 1) AS duplicates;
    IF problem IS NOT NULL THEN RAISE EXCEPTION 'Flyway 存在重复版本：%', problem; END IF;

    SELECT string_agg(h.version, ', ') INTO problem
    FROM public.flyway_schema_history h
    LEFT JOIN pg_temp._wk_v1_v48_manifest m ON m.version = h.version
    WHERE h.version IS NOT NULL AND m.version IS NULL;
    IF problem IS NOT NULL THEN
        RAISE EXCEPTION '数据库包含此文件范围以外的迁移版本：%。请使用与目标库匹配的迁移集。', problem;
    END IF;

    SELECT string_agg('V' || h.version, ', ' ORDER BY m.execution_order) INTO problem
    FROM public.flyway_schema_history h
    JOIN pg_temp._wk_v1_v48_manifest m ON m.version = h.version
    WHERE NOT (h.version = '1' AND h.type = 'BASELINE')
      AND (h.type <> 'SQL' OR h.checksum IS DISTINCT FROM m.checksum
           OR h.script IS DISTINCT FROM m.script);
    IF problem IS NOT NULL THEN
        RAISE EXCEPTION '已有迁移与源文件不一致：%。为避免后端 Flyway 校验失败，已中止；请核对原文件。', problem;
    END IF;
END;
$wk_check_history$;

-- 当前 V9_1 没有函数定义；只在依赖函数缺失时补齐，避免 V10 等触发器创建失败。
DO $wk_ensure_timestamp$
BEGIN
    IF to_regprocedure('public.update_timestamp()') IS NULL THEN
        EXECUTE $wk_timestamp_definition$
            CREATE FUNCTION public.update_timestamp()
            RETURNS TRIGGER AS $wk_timestamp_body$
            BEGIN
                NEW.update_time = CURRENT_TIMESTAMP;
                RETURN NEW;
            END;
            $wk_timestamp_body$ LANGUAGE plpgsql;
        $wk_timestamp_definition$;
    END IF;
END;
$wk_ensure_timestamp$;


-- 有些库重新导入了基础建表 SQL，但保留了 V2–V5 历史记录。只恢复实际缺失的结构。
DO $wk_restore_completed_structure$
BEGIN
    IF EXISTS (SELECT 1 FROM public.flyway_schema_history WHERE version = '2' AND success)
       AND to_regclass('public.manager_dept') IS NULL THEN
        RAISE NOTICE '恢复已登记 V2 缺失的 manager_dept，不重新分配现有用户部门';
        EXECUTE $wk_restore_v2_source$
-- 部门表
CREATE TABLE IF NOT EXISTS manager_dept (
    dept_id    BIGINT NOT NULL,
    dept_name  VARCHAR(100) NOT NULL,
    parent_id  BIGINT DEFAULT 0,
    sort_order INTEGER DEFAULT 0,
    create_time TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (dept_id)
);

CREATE INDEX IF NOT EXISTS idx_dept_parent_id ON manager_dept (parent_id);

COMMENT ON TABLE manager_dept IS '部门表';
COMMENT ON COLUMN manager_dept.dept_id IS '部门ID';
COMMENT ON COLUMN manager_dept.dept_name IS '部门名称';
COMMENT ON COLUMN manager_dept.parent_id IS '上级部门ID，0为根部门';
COMMENT ON COLUMN manager_dept.sort_order IS '排序号';
COMMENT ON COLUMN manager_dept.create_time IS '创建时间';

INSERT INTO "manager_dept" ("dept_id", "dept_name", "parent_id", "sort_order", "create_time") VALUES (2027208167634780162, '总经办', 0, 0, '2026-02-27 10:24:25.521') ON CONFLICT (dept_id) DO NOTHING;

-- 修改 manager_user.dept_id 为 BIGINT，与 manager_dept.dept_id 类型一致
        $wk_restore_v2_source$;
    END IF;
    IF EXISTS (SELECT 1 FROM public.flyway_schema_history WHERE version = '2' AND success)
       AND EXISTS (SELECT 1 FROM pg_attribute a WHERE a.attrelid = 'public.manager_user'::regclass
                   AND a.attname = 'dept_id' AND a.atttypid <> 'bigint'::regtype AND NOT a.attisdropped) THEN
        ALTER TABLE public.manager_user ALTER COLUMN dept_id TYPE BIGINT USING dept_id::BIGINT;
    END IF;
    IF EXISTS (SELECT 1 FROM public.flyway_schema_history WHERE version = '3' AND success) THEN
        ALTER TABLE public.manager_role_menu ADD COLUMN IF NOT EXISTS data_scope INTEGER;
    END IF;
    IF EXISTS (SELECT 1 FROM public.flyway_schema_history WHERE version = '4' AND success)
       AND EXISTS (SELECT 1 FROM unnest(ARRAY['primary_contact_name', 'primary_contact_phone',
                                            'primary_contact_position', 'contact_count', 'tag_names']) AS required(name)
                   WHERE NOT EXISTS (SELECT 1 FROM information_schema.columns c
                                     WHERE c.table_schema = 'public' AND c.table_name = 'crm_customer'
                                       AND c.column_name = required.name)) THEN
        RAISE NOTICE '恢复已登记 V4 缺失的客户冗余字段，并按联系人/标签回填';
        EXECUTE $wk_restore_v4_source$
-- ============================================
-- V4: 客户表冗余字段 (主联系人信息、联系人数、标签)
-- 优化列表查询性能，消除N+1子查询
-- ============================================

-- 1. 添加冗余字段
ALTER TABLE crm_customer ADD COLUMN IF NOT EXISTS primary_contact_name VARCHAR(100);
ALTER TABLE crm_customer ADD COLUMN IF NOT EXISTS primary_contact_phone VARCHAR(50);
ALTER TABLE crm_customer ADD COLUMN IF NOT EXISTS primary_contact_position VARCHAR(100);
ALTER TABLE crm_customer ADD COLUMN IF NOT EXISTS contact_count INTEGER DEFAULT 0;
ALTER TABLE crm_customer ADD COLUMN IF NOT EXISTS tag_names TEXT DEFAULT '';

COMMENT ON COLUMN crm_customer.primary_contact_name IS '主联系人姓名(冗余)';
COMMENT ON COLUMN crm_customer.primary_contact_phone IS '主联系人电话(冗余)';
COMMENT ON COLUMN crm_customer.primary_contact_position IS '主联系人职位(冗余)';
COMMENT ON COLUMN crm_customer.contact_count IS '联系人数量(冗余)';
COMMENT ON COLUMN crm_customer.tag_names IS '标签名称逗号分隔(冗余)';

-- 2. 从现有数据回填
UPDATE crm_customer c SET
    primary_contact_name = sub.name,
    primary_contact_phone = sub.phone,
    primary_contact_position = sub.position
FROM (
    SELECT DISTINCT ON (customer_id) customer_id, name, phone, position
    FROM crm_contact
    WHERE is_primary = 1 AND status = 1
    ORDER BY customer_id, create_time DESC
) sub
WHERE c.customer_id = sub.customer_id;

UPDATE crm_customer c SET
    contact_count = sub.cnt
FROM (
    SELECT customer_id, COUNT(*) AS cnt
    FROM crm_contact
    WHERE status = 1
    GROUP BY customer_id
) sub
WHERE c.customer_id = sub.customer_id;

UPDATE crm_customer c SET
    tag_names = sub.names
FROM (
    SELECT customer_id, STRING_AGG(tag_name, ',' ORDER BY create_time) AS names
    FROM crm_customer_tag
    GROUP BY customer_id
) sub
WHERE c.customer_id = sub.customer_id;
        $wk_restore_v4_source$;
    END IF;
    IF EXISTS (SELECT 1 FROM public.flyway_schema_history WHERE version = '5' AND success)
       AND EXISTS (SELECT 1 FROM unnest(ARRAY['prompt_tokens', 'completion_tokens']) AS required(name)
                   WHERE NOT EXISTS (SELECT 1 FROM information_schema.columns c
                                     WHERE c.table_schema = 'public' AND c.table_name = 'crm_chat_message'
                                       AND c.column_name = required.name)) THEN
        RAISE NOTICE '恢复已登记 V5 缺失的 token 字段';
        EXECUTE $wk_restore_v5_source$
-- ============================================
-- V5: AI Token 用量追踪
-- 添加 prompt/completion tokens 细粒度字段
-- 添加索引优化统计查询
-- ============================================

-- 1. 添加细粒度 token 字段
ALTER TABLE crm_chat_message ADD COLUMN IF NOT EXISTS prompt_tokens INT DEFAULT 0;
ALTER TABLE crm_chat_message ADD COLUMN IF NOT EXISTS completion_tokens INT DEFAULT 0;

COMMENT ON COLUMN crm_chat_message.prompt_tokens IS '输入token数';
COMMENT ON COLUMN crm_chat_message.completion_tokens IS '输出token数';

-- 2. 添加索引优化统计查询
CREATE INDEX IF NOT EXISTS idx_chat_message_role ON crm_chat_message (role);
CREATE INDEX IF NOT EXISTS idx_chat_session_user_create ON crm_chat_session (user_id, create_time);
        $wk_restore_v5_source$;
    END IF;
END;
$wk_restore_completed_structure$;

-- ON CONFLICT (列名) 必须有有效且非延迟的唯一索引。
-- 仅在缺少可用唯一键且没有 NULL/重复 ID 时补键；不会删除或合并已有记录。
DO $wk_restore_manager_keys$
DECLARE
    key_spec RECORD;
    table_oid REGCLASS;
    key_attnum SMALLINT;
    null_count BIGINT;
    duplicate_count BIGINT;
BEGIN
    FOR key_spec IN SELECT * FROM (VALUES
        ('manager_menu', 'menu_id'),
        ('manager_role', 'role_id'),
        ('manager_role_menu', 'id'),
        ('manager_user', 'user_id'),
        ('manager_user_role', 'id'),
        ('manager_dept', 'dept_id')
    ) AS keys(table_name, column_name) LOOP
        table_oid := to_regclass(format('public.%I', key_spec.table_name));
        IF table_oid IS NULL THEN CONTINUE; END IF;
        SELECT a.attnum INTO key_attnum FROM pg_attribute a
        WHERE a.attrelid = table_oid AND a.attname = key_spec.column_name AND NOT a.attisdropped;
        IF key_attnum IS NULL THEN
            RAISE EXCEPTION '缺少标识列 %.%', key_spec.table_name, key_spec.column_name;
        END IF;
        IF EXISTS (SELECT 1 FROM pg_index i
                   WHERE i.indrelid = table_oid AND i.indisunique AND i.indisvalid AND i.indisready
                     AND i.indimmediate AND i.indpred IS NULL AND i.indexprs IS NULL
                     AND i.indnkeyatts = 1 AND i.indkey[0] = key_attnum) THEN
            CONTINUE;
        END IF;
        EXECUTE format('LOCK TABLE public.%I IN SHARE ROW EXCLUSIVE MODE', key_spec.table_name);
        EXECUTE format('SELECT count(*) FROM public.%I WHERE %I IS NULL',
                       key_spec.table_name, key_spec.column_name) INTO null_count;
        EXECUTE format('SELECT count(*) FROM (SELECT %I FROM public.%I WHERE %I IS NOT NULL GROUP BY %I HAVING count(*) > 1) AS duplicates',
                       key_spec.column_name, key_spec.table_name, key_spec.column_name, key_spec.column_name)
            INTO duplicate_count;
        IF null_count > 0 OR duplicate_count > 0 THEN
            RAISE EXCEPTION '无法为 %.% 补唯一键：NULL ID 数量=%，重复 ID 组数=%。请先核对数据，本脚本不会删除记录。',
                key_spec.table_name, key_spec.column_name, null_count, duplicate_count;
        END IF;
        IF EXISTS (SELECT 1 FROM pg_constraint WHERE conrelid = table_oid AND contype = 'p') THEN
            EXECUTE format('ALTER TABLE public.%I ADD UNIQUE (%I)', key_spec.table_name, key_spec.column_name);
        ELSE
            EXECUTE format('ALTER TABLE public.%I ADD PRIMARY KEY (%I)', key_spec.table_name, key_spec.column_name);
        END IF;
        RAISE NOTICE '已补齐 %.% 的唯一键', key_spec.table_name, key_spec.column_name;
    END LOOP;
END;
$wk_restore_manager_keys$;

-- 历史显示 V3 已执行，但整个菜单表为空时，仅恢复默认菜单种子，不重跑 DELETE。
-- 已完成 V48 的库再次运行时不补菜单，保留升级后用户自己的菜单调整。
DO $wk_restore_empty_menu$
BEGIN
    IF EXISTS (SELECT 1 FROM public.flyway_schema_history WHERE version = '3' AND success)
       AND NOT EXISTS (SELECT 1 FROM public.flyway_schema_history WHERE version = '48' AND success)
       AND NOT EXISTS (SELECT 1 FROM public.manager_menu) THEN
        RAISE NOTICE 'V3 已登记但菜单表为空，仅补回缺失的默认菜单';
        EXECUTE $wk_restore_menu_seed$
INSERT INTO manager_menu (menu_id, parent_id, realm, realm_name, type) VALUES (1000, 0, 'customer', '客户管理', 3) ON CONFLICT (menu_id) DO NOTHING;
INSERT INTO manager_menu (menu_id, parent_id, realm, realm_name, type) VALUES (1001, 1000, 'customer:create', '新建', 5) ON CONFLICT (menu_id) DO NOTHING;
INSERT INTO manager_menu (menu_id, parent_id, realm, realm_name, type) VALUES (1002, 1000, 'customer:view', '查看', 5) ON CONFLICT (menu_id) DO NOTHING;
INSERT INTO manager_menu (menu_id, parent_id, realm, realm_name, type) VALUES (1003, 1000, 'customer:edit', '编辑', 5) ON CONFLICT (menu_id) DO NOTHING;
INSERT INTO manager_menu (menu_id, parent_id, realm, realm_name, type) VALUES (1004, 1000, 'customer:delete', '删除', 5) ON CONFLICT (menu_id) DO NOTHING;
INSERT INTO manager_menu (menu_id, parent_id, realm, realm_name, type) VALUES (1005, 1000, 'customer:change_stage', '变更阶段', 5) ON CONFLICT (menu_id) DO NOTHING;
INSERT INTO manager_menu (menu_id, parent_id, realm, realm_name, type) VALUES (1006, 1000, 'customer:transfer', '转移', 5) ON CONFLICT (menu_id) DO NOTHING;
INSERT INTO manager_menu (menu_id, parent_id, realm, realm_name, type) VALUES (1007, 1000, 'customer:import', '导入', 5) ON CONFLICT (menu_id) DO NOTHING;
INSERT INTO manager_menu (menu_id, parent_id, realm, realm_name, type) VALUES (1008, 1000, 'customer:export', '导出', 5) ON CONFLICT (menu_id) DO NOTHING;
INSERT INTO manager_menu (menu_id, parent_id, realm, realm_name, type) VALUES (1100, 0, 'contact', '联系人管理', 3) ON CONFLICT (menu_id) DO NOTHING;
INSERT INTO manager_menu (menu_id, parent_id, realm, realm_name, type) VALUES (1101, 1100, 'contact:create', '新建', 5) ON CONFLICT (menu_id) DO NOTHING;
INSERT INTO manager_menu (menu_id, parent_id, realm, realm_name, type) VALUES (1102, 1100, 'contact:view', '查看', 5) ON CONFLICT (menu_id) DO NOTHING;
INSERT INTO manager_menu (menu_id, parent_id, realm, realm_name, type) VALUES (1103, 1100, 'contact:edit', '编辑', 5) ON CONFLICT (menu_id) DO NOTHING;
INSERT INTO manager_menu (menu_id, parent_id, realm, realm_name, type) VALUES (1104, 1100, 'contact:delete', '删除', 5) ON CONFLICT (menu_id) DO NOTHING;
INSERT INTO manager_menu (menu_id, parent_id, realm, realm_name, type) VALUES (1105, 1100, 'contact:set_primary', '设为主要联系人', 5) ON CONFLICT (menu_id) DO NOTHING;
INSERT INTO manager_menu (menu_id, parent_id, realm, realm_name, type) VALUES (1200, 0, 'task', '任务管理', 3) ON CONFLICT (menu_id) DO NOTHING;
INSERT INTO manager_menu (menu_id, parent_id, realm, realm_name, type) VALUES (1201, 1200, 'task:create', '新建', 5) ON CONFLICT (menu_id) DO NOTHING;
INSERT INTO manager_menu (menu_id, parent_id, realm, realm_name, type) VALUES (1202, 1200, 'task:view', '查看', 5) ON CONFLICT (menu_id) DO NOTHING;
INSERT INTO manager_menu (menu_id, parent_id, realm, realm_name, type) VALUES (1203, 1200, 'task:edit', '编辑', 5) ON CONFLICT (menu_id) DO NOTHING;
INSERT INTO manager_menu (menu_id, parent_id, realm, realm_name, type) VALUES (1204, 1200, 'task:delete', '删除', 5) ON CONFLICT (menu_id) DO NOTHING;
INSERT INTO manager_menu (menu_id, parent_id, realm, realm_name, type) VALUES (1205, 1200, 'task:update_status', '变更状态', 5) ON CONFLICT (menu_id) DO NOTHING;
INSERT INTO manager_menu (menu_id, parent_id, realm, realm_name, type) VALUES (1300, 0, 'followup', '跟进记录', 3) ON CONFLICT (menu_id) DO NOTHING;
INSERT INTO manager_menu (menu_id, parent_id, realm, realm_name, type) VALUES (1301, 1300, 'followup:create', '新建', 5) ON CONFLICT (menu_id) DO NOTHING;
INSERT INTO manager_menu (menu_id, parent_id, realm, realm_name, type) VALUES (1302, 1300, 'followup:view', '查看', 5) ON CONFLICT (menu_id) DO NOTHING;
INSERT INTO manager_menu (menu_id, parent_id, realm, realm_name, type) VALUES (1303, 1300, 'followup:delete', '删除', 5) ON CONFLICT (menu_id) DO NOTHING;
INSERT INTO manager_menu (menu_id, parent_id, realm, realm_name, type) VALUES (1400, 0, 'knowledge', '知识库', 3) ON CONFLICT (menu_id) DO NOTHING;
INSERT INTO manager_menu (menu_id, parent_id, realm, realm_name, type) VALUES (1401, 1400, 'knowledge:upload', '上传', 5) ON CONFLICT (menu_id) DO NOTHING;
INSERT INTO manager_menu (menu_id, parent_id, realm, realm_name, type) VALUES (1402, 1400, 'knowledge:view', '查看', 5) ON CONFLICT (menu_id) DO NOTHING;
INSERT INTO manager_menu (menu_id, parent_id, realm, realm_name, type) VALUES (1403, 1400, 'knowledge:delete', '删除', 5) ON CONFLICT (menu_id) DO NOTHING;
INSERT INTO manager_menu (menu_id, parent_id, realm, realm_name, type) VALUES (1404, 1400, 'knowledge:download', '下载', 5) ON CONFLICT (menu_id) DO NOTHING;
INSERT INTO manager_menu (menu_id, parent_id, realm, realm_name, type) VALUES (1500, 0, 'chat', 'AI 对话', 3) ON CONFLICT (menu_id) DO NOTHING;
INSERT INTO manager_menu (menu_id, parent_id, realm, realm_name, type) VALUES (1501, 1500, 'chat:session', '会话管理', 5) ON CONFLICT (menu_id) DO NOTHING;
INSERT INTO manager_menu (menu_id, parent_id, realm, realm_name, type) VALUES (1502, 1500, 'chat:send', '发送消息', 5) ON CONFLICT (menu_id) DO NOTHING;
INSERT INTO manager_menu (menu_id, parent_id, realm, realm_name, type) VALUES (1600, 0, 'agent', 'AI Agent', 3) ON CONFLICT (menu_id) DO NOTHING;
INSERT INTO manager_menu (menu_id, parent_id, realm, realm_name, type) VALUES (1601, 1600, 'agent:create', '新建', 5) ON CONFLICT (menu_id) DO NOTHING;
INSERT INTO manager_menu (menu_id, parent_id, realm, realm_name, type) VALUES (1602, 1600, 'agent:edit', '编辑', 5) ON CONFLICT (menu_id) DO NOTHING;
INSERT INTO manager_menu (menu_id, parent_id, realm, realm_name, type) VALUES (1603, 1600, 'agent:delete', '删除', 5) ON CONFLICT (menu_id) DO NOTHING;
INSERT INTO manager_menu (menu_id, parent_id, realm, realm_name, type) VALUES (1700, 0, 'user', '用户管理', 3) ON CONFLICT (menu_id) DO NOTHING;
INSERT INTO manager_menu (menu_id, parent_id, realm, realm_name, type) VALUES (1701, 1700, 'user:create', '新建', 5) ON CONFLICT (menu_id) DO NOTHING;
INSERT INTO manager_menu (menu_id, parent_id, realm, realm_name, type) VALUES (1702, 1700, 'user:edit', '编辑', 5) ON CONFLICT (menu_id) DO NOTHING;
INSERT INTO manager_menu (menu_id, parent_id, realm, realm_name, type) VALUES (1703, 1700, 'user:delete', '删除', 5) ON CONFLICT (menu_id) DO NOTHING;
INSERT INTO manager_menu (menu_id, parent_id, realm, realm_name, type) VALUES (1704, 1700, 'user:status', '启用/禁用', 5) ON CONFLICT (menu_id) DO NOTHING;
INSERT INTO manager_menu (menu_id, parent_id, realm, realm_name, type) VALUES (1800, 0, 'dept', '部门管理', 3) ON CONFLICT (menu_id) DO NOTHING;
INSERT INTO manager_menu (menu_id, parent_id, realm, realm_name, type) VALUES (1801, 1800, 'dept:create', '新建', 5) ON CONFLICT (menu_id) DO NOTHING;
INSERT INTO manager_menu (menu_id, parent_id, realm, realm_name, type) VALUES (1802, 1800, 'dept:edit', '编辑', 5) ON CONFLICT (menu_id) DO NOTHING;
INSERT INTO manager_menu (menu_id, parent_id, realm, realm_name, type) VALUES (1803, 1800, 'dept:delete', '删除', 5) ON CONFLICT (menu_id) DO NOTHING;
INSERT INTO manager_menu (menu_id, parent_id, realm, realm_name, type) VALUES (1900, 0, 'role', '角色管理', 3) ON CONFLICT (menu_id) DO NOTHING;
INSERT INTO manager_menu (menu_id, parent_id, realm, realm_name, type) VALUES (1901, 1900, 'role:create', '新建', 5) ON CONFLICT (menu_id) DO NOTHING;
INSERT INTO manager_menu (menu_id, parent_id, realm, realm_name, type) VALUES (1902, 1900, 'role:edit', '编辑', 5) ON CONFLICT (menu_id) DO NOTHING;
INSERT INTO manager_menu (menu_id, parent_id, realm, realm_name, type) VALUES (1903, 1900, 'role:delete', '删除', 5) ON CONFLICT (menu_id) DO NOTHING;
INSERT INTO manager_menu (menu_id, parent_id, realm, realm_name, type) VALUES (1904, 1900, 'role:permission', '分配权限', 5) ON CONFLICT (menu_id) DO NOTHING;
INSERT INTO manager_menu (menu_id, parent_id, realm, realm_name, type) VALUES (1905, 1900, 'role:user', '分配用户', 5) ON CONFLICT (menu_id) DO NOTHING;
INSERT INTO manager_menu (menu_id, parent_id, realm, realm_name, type) VALUES (2000, 0, 'config', '系统配置', 3) ON CONFLICT (menu_id) DO NOTHING;
INSERT INTO manager_menu (menu_id, parent_id, realm, realm_name, type) VALUES (2001, 2000, 'config:ai', 'AI 配置', 5) ON CONFLICT (menu_id) DO NOTHING;
INSERT INTO manager_menu (menu_id, parent_id, realm, realm_name, type) VALUES (2002, 2000, 'config:storage', '存储配置', 5) ON CONFLICT (menu_id) DO NOTHING;
INSERT INTO manager_menu (menu_id, parent_id, realm, realm_name, type) VALUES (2003, 2000, 'config:knowledge', '知识库配置', 5) ON CONFLICT (menu_id) DO NOTHING;
INSERT INTO manager_menu (menu_id, parent_id, realm, realm_name, type) VALUES (2100, 0, 'customField', '自定义字段', 3) ON CONFLICT (menu_id) DO NOTHING;
INSERT INTO manager_menu (menu_id, parent_id, realm, realm_name, type) VALUES (2101, 2100, 'customField:create', '新建', 5) ON CONFLICT (menu_id) DO NOTHING;
INSERT INTO manager_menu (menu_id, parent_id, realm, realm_name, type) VALUES (2102, 2100, 'customField:edit', '编辑', 5) ON CONFLICT (menu_id) DO NOTHING;
INSERT INTO manager_menu (menu_id, parent_id, realm, realm_name, type) VALUES (2103, 2100, 'customField:delete', '删除', 5) ON CONFLICT (menu_id) DO NOTHING;
        $wk_restore_menu_seed$;
    END IF;
END;
$wk_restore_empty_menu$;


DO $wk_apply_migrations$
DECLARE
    migration RECORD;
    started_at TIMESTAMPTZ;
    next_rank INTEGER;
    elapsed_ms INTEGER;
BEGIN
    FOR migration IN SELECT * FROM pg_temp._wk_v1_v48_manifest ORDER BY execution_order LOOP
        IF EXISTS (SELECT 1 FROM public.flyway_schema_history h
                   WHERE h.version = migration.version AND h.success) THEN
            RAISE NOTICE '跳过 V%：%', migration.version, migration.script;
            CONTINUE;
        END IF;

        started_at := clock_timestamp();
        RAISE NOTICE '执行 V%：%', migration.version, migration.script;
        IF migration.sql_payload IS NOT NULL THEN
            BEGIN
                EXECUTE migration.sql_payload;
            EXCEPTION WHEN OTHERS THEN
                RAISE EXCEPTION '执行 % 失败（SQLSTATE=%）：%。整份升级将回滚。',
                    migration.script, SQLSTATE, SQLERRM;
            END;
        END IF;

        SELECT COALESCE(MAX(installed_rank), 0) + 1 INTO next_rank FROM public.flyway_schema_history;
        elapsed_ms := GREATEST(0, (EXTRACT(EPOCH FROM (clock_timestamp() - started_at)) * 1000)::INTEGER);
        IF migration.version = '1' THEN
            INSERT INTO public.flyway_schema_history
                (installed_rank, version, description, type, script, checksum, installed_by, execution_time, success)
            VALUES (next_rank, '1', '<< Flyway Baseline >>', 'BASELINE', '<< Flyway Baseline >>',
                    NULL, current_user, elapsed_ms, TRUE);
        ELSE
            INSERT INTO public.flyway_schema_history
                (installed_rank, version, description, type, script, checksum, installed_by, execution_time, success)
            VALUES (next_rank, migration.version, migration.description, 'SQL', migration.script,
                    migration.checksum, current_user, elapsed_ms, TRUE);
        END IF;
    END LOOP;
END;
$wk_apply_migrations$;

-- 提交前核对全部 58 张应用表，以及 V48 的候选人头像字段。
DO $wk_verify_result$
DECLARE missing_tables TEXT;
BEGIN
    SELECT string_agg(name, ', ' ORDER BY name) INTO missing_tables
    FROM unnest(ARRAY['crm_access_log', 'crm_ai_agent', 'crm_candidate', 'crm_chat_attachment', 'crm_chat_message', 'crm_chat_session', 'crm_contact', 'crm_contact_tag', 'crm_custom_field', 'crm_custom_field_pool', 'crm_custom_field_sort', 'crm_customer', 'crm_customer_tag', 'crm_customer_team', 'crm_error_log', 'crm_external_auth_identity', 'crm_follow_up', 'crm_follow_up_attachment', 'crm_global_search_index', 'crm_im_conversation', 'crm_im_conversation_member', 'crm_im_message', 'crm_im_message_reaction', 'crm_knowledge', 'crm_knowledge_tag', 'crm_mail_account', 'crm_mail_attachment', 'crm_mail_draft', 'crm_mail_message', 'crm_mail_sync_cursor', 'crm_mail_sync_log', 'crm_mail_template', 'crm_operation_log', 'crm_product', 'crm_product_category', 'crm_project', 'crm_project_attachment', 'crm_project_chat_message', 'crm_project_lane', 'crm_project_member', 'crm_project_member_log', 'crm_project_schedule', 'crm_project_task', 'crm_project_task_attachment', 'crm_project_task_chat_message', 'crm_project_task_note', 'crm_project_task_schedule', 'crm_recruitment_job', 'crm_relation', 'crm_schedule', 'crm_system_config', 'crm_task', 'manager_dept', 'manager_menu', 'manager_role', 'manager_role_menu', 'manager_user', 'manager_user_role']) AS required(name)
    WHERE to_regclass(format('public.%I', name)) IS NULL;
    IF missing_tables IS NOT NULL THEN RAISE EXCEPTION '升级后仍缺少表：%', missing_tables; END IF;
    IF NOT EXISTS (SELECT 1 FROM information_schema.columns
                   WHERE table_schema = 'public' AND table_name = 'crm_candidate' AND column_name = 'avatar') THEN
        RAISE EXCEPTION 'V48 校验失败：crm_candidate.avatar 不存在';
    END IF;
    IF (SELECT count(*) FROM public.flyway_schema_history h
        JOIN pg_temp._wk_v1_v48_manifest m ON m.version = h.version WHERE h.success) <> 49 THEN
        RAISE EXCEPTION 'V1–V48（含 V9_1）的 49 条迁移记录不完整';
    END IF;
END;
$wk_verify_result$;

SELECT current_database() AS database_name,
       'V48（包含 V9_1）' AS target_version,
       49 AS successful_migration_count,
       58 AS expected_application_table_count,
       '升级成功，提交后可重新启动后端' AS result;
COMMIT;
