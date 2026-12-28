-- Register existing file ownership without moving or deleting any stored objects.
DO $$
DECLARE c RECORD; size_expression TEXT;
BEGIN
    FOR c IN SELECT table_name, column_name FROM information_schema.columns
        WHERE table_schema = current_schema()
          AND column_name IN ('file_path', 'file_url', 'raw_file_path', 'attachment_path', 'img', 'avatar', 'logo', 'main_image')
          AND table_name <> 'crm_file_object'
          AND EXISTS (SELECT 1 FROM information_schema.columns tc WHERE tc.table_schema = current_schema()
              AND tc.table_name = columns.table_name AND tc.column_name = 'tenant_id')
    LOOP
        size_expression := '0::BIGINT';
        IF EXISTS (SELECT 1 FROM information_schema.columns s WHERE s.table_schema = current_schema()
                AND s.table_name = c.table_name AND s.column_name = 'file_size') THEN
            size_expression := 'GREATEST(COALESCE(file_size, 0), 0)';
        END IF;
        EXECUTE format('INSERT INTO crm_file_object (object_key, file_size, tenant_id)
            SELECT %1$I, MAX(%2$s), tenant_id FROM %3$I
            WHERE %1$I IS NOT NULL AND %1$I <> '''' AND %1$I NOT LIKE ''/%%''
              AND position('':'' in %1$I) = 0 AND position(''..'' in %1$I) = 0
            GROUP BY tenant_id, %1$I
            ON CONFLICT (tenant_id, object_key) DO UPDATE SET file_size = GREATEST(crm_file_object.file_size, EXCLUDED.file_size)',
            c.column_name, size_expression, c.table_name);
    END LOOP;
END $$;

INSERT INTO crm_file_object (object_key, file_size, tenant_id)
SELECT config_value, 0, tenant_id FROM crm_system_config
WHERE config_key = 'enterprise_logo' AND config_value IS NOT NULL AND config_value <> ''
  AND config_value NOT LIKE '/%' AND position(':' in config_value) = 0
ON CONFLICT (tenant_id, object_key) DO NOTHING;

-- New associations must remain inside one enterprise. Existing orphan rows are left for review.
DO $$
DECLARE link RECORD;
BEGIN
    FOR link IN SELECT * FROM (VALUES
        ('crm_customer', 'owner_id', 'manager_user', 'user_id'),
        ('crm_task', 'assigned_to', 'manager_user', 'user_id'),
        ('crm_task', 'customer_id', 'crm_customer', 'customer_id'),
        ('crm_task', 'relation_id', 'crm_relation', 'relation_id'),
        ('crm_task', 'project_id', 'crm_project', 'project_id'),
        ('crm_follow_up', 'customer_id', 'crm_customer', 'customer_id'),
        ('crm_follow_up', 'contact_id', 'crm_contact', 'contact_id'),
        ('crm_follow_up', 'relation_id', 'crm_relation', 'relation_id'),
        ('crm_knowledge', 'customer_id', 'crm_customer', 'customer_id'),
        ('crm_knowledge', 'employee_id', 'manager_user', 'user_id'),
        ('crm_knowledge', 'relation_id', 'crm_relation', 'relation_id'),
        ('crm_schedule', 'customer_id', 'crm_customer', 'customer_id'),
        ('crm_schedule', 'relation_id', 'crm_relation', 'relation_id'),
        ('crm_product', 'category_id', 'crm_product_category', 'category_id'),
        ('crm_product', 'owner_id', 'manager_user', 'user_id'),
        ('crm_project', 'customer_id', 'crm_customer', 'customer_id'),
        ('crm_project', 'owner_id', 'manager_user', 'user_id'),
        ('crm_project_attachment', 'project_id', 'crm_project', 'project_id'),
        ('crm_project_schedule', 'project_id', 'crm_project', 'project_id'),
        ('crm_project_task', 'lane_id', 'crm_project_lane', 'lane_id'),
        ('crm_mail_account', 'user_id', 'manager_user', 'user_id'),
        ('crm_mail_draft', 'account_id', 'crm_mail_account', 'account_id'),
        ('crm_im_message_reaction', 'user_id', 'manager_user', 'user_id')
    ) AS links(child_table, child_column, parent_table, parent_column)
    LOOP
        EXECUTE format('ALTER TABLE %I ADD CONSTRAINT %I FOREIGN KEY (tenant_id, %I) REFERENCES %I (tenant_id, %I) NOT VALID',
            link.child_table, left('fk_mt_' || link.child_table || '_' || link.child_column, 63),
            link.child_column, link.parent_table, link.parent_column);
    END LOOP;
END $$;
