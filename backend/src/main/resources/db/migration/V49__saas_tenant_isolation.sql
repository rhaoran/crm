-- Upgrade an existing single-company database. All legacy rows belong to tenant 1.
-- This is an incremental migration: it does not drop business tables or business rows.
CREATE TABLE crm_tenant (
    tenant_id BIGINT PRIMARY KEY,
    tenant_code VARCHAR(48) NOT NULL UNIQUE,
    name VARCHAR(120) NOT NULL,
    status VARCHAR(16) NOT NULL DEFAULT 'active' CHECK (status IN ('active', 'suspended')),
    owner_user_id BIGINT,
    plan_code VARCHAR(32) NOT NULL DEFAULT 'standard',
    seat_limit INTEGER NOT NULL DEFAULT 100 CHECK (seat_limit > 0),
    storage_limit_bytes BIGINT NOT NULL DEFAULT 10737418240 CHECK (storage_limit_bytes > 0),
    expires_at TIMESTAMP,
    create_time TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE saas_plan (
    plan_code VARCHAR(32) PRIMARY KEY,
    name VARCHAR(80) NOT NULL,
    seat_limit INTEGER NOT NULL CHECK (seat_limit > 0),
    storage_limit_bytes BIGINT NOT NULL CHECK (storage_limit_bytes > 0)
);
INSERT INTO saas_plan VALUES
    ('starter', '基础版', 10, 1073741824),
    ('standard', '标准版', 100, 10737418240),
    ('enterprise', '企业版', 500, 107374182400);

INSERT INTO crm_tenant (tenant_id, tenant_code, name, owner_user_id)
SELECT 1, 'default', '默认企业', COALESCE(
    (SELECT user_id FROM manager_user WHERE user_id = 1),
    (SELECT MIN(user_id) FROM manager_user WHERE status = 1));

ALTER TABLE manager_user ADD COLUMN platform_admin BOOLEAN NOT NULL DEFAULT FALSE;
UPDATE manager_user SET platform_admin = TRUE
WHERE user_id = (SELECT owner_user_id FROM crm_tenant WHERE tenant_id = 1);
ALTER TABLE manager_user ALTER COLUMN dept_id TYPE BIGINT;

CREATE TABLE saas_admin_audit (
    audit_id BIGINT PRIMARY KEY,
    operator_id BIGINT NOT NULL,
    operator_tenant_id BIGINT NOT NULL,
    target_tenant_id BIGINT NOT NULL,
    action VARCHAR(40) NOT NULL,
    detail TEXT,
    create_time TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE crm_file_object (
    file_id BIGSERIAL PRIMARY KEY,
    object_key VARCHAR(1000) NOT NULL,
    file_size BIGINT NOT NULL CHECK (file_size >= 0),
    create_user_id BIGINT,
    create_time TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE (object_key)
);

DO $$
DECLARE t RECORD; u RECORD; idx RECORD; pk RECORD; definition TEXT; key_columns TEXT;
BEGIN
    FOR t IN SELECT tablename FROM pg_tables
        WHERE schemaname = current_schema()
          AND (tablename LIKE 'crm\_%' ESCAPE '\' OR tablename LIKE 'manager\_%' ESCAPE '\')
          AND tablename NOT IN ('crm_tenant', 'manager_menu', 'crm_custom_field_pool', 'crm_access_log', 'crm_error_log')
    LOOP
        EXECUTE format('ALTER TABLE %I ADD COLUMN IF NOT EXISTS tenant_id BIGINT', t.tablename);
        EXECUTE format('UPDATE %I SET tenant_id = 1 WHERE tenant_id IS NULL', t.tablename);
        EXECUTE format('ALTER TABLE %I ALTER COLUMN tenant_id SET NOT NULL', t.tablename);
        EXECUTE format('ALTER TABLE %I ALTER COLUMN tenant_id DROP DEFAULT', t.tablename);
        EXECUTE format('ALTER TABLE %I ADD CONSTRAINT %I FOREIGN KEY (tenant_id) REFERENCES crm_tenant (tenant_id) NOT VALID',
            t.tablename, 'fk_mt_' || t.tablename || '_tenant');
        EXECUTE format('CREATE INDEX IF NOT EXISTS %I ON %I (tenant_id)', 'idx_mt_' || t.tablename, t.tablename);

        -- Preserve primary keys. Convert business unique constraints to tenant-local constraints.
        FOR u IN SELECT c.conname, c.conkey FROM pg_constraint c
            WHERE c.conrelid = t.tablename::regclass AND c.contype = 'u'
              AND NOT EXISTS (SELECT 1 FROM pg_attribute a WHERE a.attrelid = c.conrelid
                    AND a.attname = 'tenant_id' AND a.attnum = ANY(c.conkey))
        LOOP
            SELECT string_agg(quote_ident(a.attname), ', ' ORDER BY k.ordinality) INTO key_columns
            FROM unnest(u.conkey) WITH ORDINALITY k(attnum, ordinality)
            JOIN pg_attribute a ON a.attrelid = t.tablename::regclass AND a.attnum = k.attnum;
            EXECUTE format('ALTER TABLE %I DROP CONSTRAINT %I', t.tablename, u.conname);
            EXECUTE format('ALTER TABLE %I ADD CONSTRAINT %I UNIQUE (tenant_id, %s)', t.tablename, u.conname, key_columns);
        END LOOP;

        -- Preserve expressions, soft-delete predicates and case-folding of unique indexes.
        FOR idx IN SELECT i.indexrelid::regclass AS index_name, pg_get_indexdef(i.indexrelid) AS definition
            FROM pg_index i WHERE i.indrelid = t.tablename::regclass AND i.indisunique AND NOT i.indisprimary
            AND NOT EXISTS (SELECT 1 FROM pg_constraint c WHERE c.conindid = i.indexrelid)
            AND NOT EXISTS (SELECT 1 FROM pg_attribute a WHERE a.attrelid = i.indrelid
                AND a.attname = 'tenant_id' AND a.attnum = ANY(i.indkey))
        LOOP
            definition := regexp_replace(idx.definition, '(USING btree \()', '\1tenant_id, ');
            IF definition = idx.definition THEN RAISE EXCEPTION 'Review unsupported unique index: %', idx.index_name; END IF;
            EXECUTE format('DROP INDEX %s', idx.index_name);
            EXECUTE definition;
        END LOOP;

        -- Composite parent keys are used by the tenant-aware foreign keys below.
        FOR pk IN SELECT a.attname FROM pg_constraint c
            JOIN pg_attribute a ON a.attrelid = c.conrelid AND a.attnum = c.conkey[1]
            WHERE c.conrelid = t.tablename::regclass AND c.contype = 'p' AND cardinality(c.conkey) = 1
        LOOP
            EXECUTE format('CREATE UNIQUE INDEX IF NOT EXISTS %I ON %I (tenant_id, %I)',
                'uk_mt_' || t.tablename || '_id', t.tablename, pk.attname);
        END LOOP;
    END LOOP;
END $$;

ALTER TABLE crm_access_log ADD COLUMN tenant_id BIGINT;
ALTER TABLE crm_error_log ADD COLUMN tenant_id BIGINT;
CREATE INDEX idx_access_log_tenant_time ON crm_access_log (tenant_id, create_time DESC);
CREATE INDEX idx_error_log_tenant_time ON crm_error_log (tenant_id, create_time DESC);
CREATE UNIQUE INDEX uk_mt_username ON manager_user (tenant_id, username);
CREATE INDEX idx_mt_customer_owner_time ON crm_customer (tenant_id, owner_id, update_time DESC);
CREATE INDEX idx_mt_message_session_time ON crm_chat_message (tenant_id, session_id, create_time);
CREATE INDEX idx_mt_search_sort ON crm_global_search_index (tenant_id, sort_time DESC);

-- NOT VALID keeps legacy orphan records available for review; new/changed references are enforced.
CREATE FUNCTION pg_temp.tenant_fk(child TEXT, child_column TEXT, parent TEXT, parent_column TEXT)
RETURNS VOID LANGUAGE plpgsql AS $$
BEGIN
    IF to_regclass(child) IS NOT NULL AND to_regclass(parent) IS NOT NULL THEN
        EXECUTE format('ALTER TABLE %I ADD CONSTRAINT %I FOREIGN KEY (tenant_id, %I) REFERENCES %I (tenant_id, %I) NOT VALID',
            child, left('fk_mt_' || child || '_' || child_column, 63), child_column, parent, parent_column);
    END IF;
END $$;
SELECT pg_temp.tenant_fk('manager_user', 'dept_id', 'manager_dept', 'dept_id');
SELECT pg_temp.tenant_fk('manager_user_role', 'user_id', 'manager_user', 'user_id');
SELECT pg_temp.tenant_fk('manager_user_role', 'role_id', 'manager_role', 'role_id');
SELECT pg_temp.tenant_fk('manager_role_menu', 'role_id', 'manager_role', 'role_id');
SELECT pg_temp.tenant_fk('crm_customer_team', 'customer_id', 'crm_customer', 'customer_id');
SELECT pg_temp.tenant_fk('crm_customer_team', 'user_id', 'manager_user', 'user_id');
SELECT pg_temp.tenant_fk('crm_customer_tag', 'customer_id', 'crm_customer', 'customer_id');
SELECT pg_temp.tenant_fk('crm_contact', 'customer_id', 'crm_customer', 'customer_id');
SELECT pg_temp.tenant_fk('crm_contact_tag', 'contact_id', 'crm_contact', 'contact_id');
SELECT pg_temp.tenant_fk('crm_follow_up_attachment', 'follow_up_id', 'crm_follow_up', 'follow_up_id');
SELECT pg_temp.tenant_fk('crm_knowledge_tag', 'knowledge_id', 'crm_knowledge', 'knowledge_id');
SELECT pg_temp.tenant_fk('crm_chat_session', 'user_id', 'manager_user', 'user_id');
SELECT pg_temp.tenant_fk('crm_chat_message', 'session_id', 'crm_chat_session', 'session_id');
SELECT pg_temp.tenant_fk('crm_chat_attachment', 'message_id', 'crm_chat_message', 'message_id');
SELECT pg_temp.tenant_fk('crm_project_member', 'project_id', 'crm_project', 'project_id');
SELECT pg_temp.tenant_fk('crm_project_member', 'user_id', 'manager_user', 'user_id');
SELECT pg_temp.tenant_fk('crm_project_lane', 'project_id', 'crm_project', 'project_id');
SELECT pg_temp.tenant_fk('crm_project_task', 'project_id', 'crm_project', 'project_id');
SELECT pg_temp.tenant_fk('crm_project_task_attachment', 'task_id', 'crm_project_task', 'task_id');
SELECT pg_temp.tenant_fk('crm_im_conversation_member', 'conversation_id', 'crm_im_conversation', 'id');
SELECT pg_temp.tenant_fk('crm_im_conversation_member', 'user_id', 'manager_user', 'user_id');
SELECT pg_temp.tenant_fk('crm_im_message', 'conversation_id', 'crm_im_conversation', 'id');
SELECT pg_temp.tenant_fk('crm_im_message', 'sender_id', 'manager_user', 'user_id');
SELECT pg_temp.tenant_fk('crm_im_message_reaction', 'message_id', 'crm_im_message', 'id');
SELECT pg_temp.tenant_fk('crm_mail_message', 'account_id', 'crm_mail_account', 'account_id');
SELECT pg_temp.tenant_fk('crm_mail_attachment', 'message_id', 'crm_mail_message', 'message_id');
SELECT pg_temp.tenant_fk('crm_mail_sync_cursor', 'account_id', 'crm_mail_account', 'account_id');

-- Legacy global cache/session namespaces are deliberately not read by the new application.
COMMENT ON COLUMN manager_user.platform_admin IS 'Platform privilege managed outside tenant user APIs';
COMMENT ON COLUMN crm_tenant.tenant_code IS 'Public enterprise login code; legacy enterprise is default';
