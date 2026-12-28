ALTER TABLE crm_customer ADD COLUMN IF NOT EXISTS imported_via_excel BOOLEAN NOT NULL DEFAULT FALSE;

-- Older imports did not record their origin separately. Keep explicit import labels where available.
UPDATE crm_customer
SET imported_via_excel = TRUE
WHERE source IN ('自己导入', 'Excel导入', '表格导入')
  AND NOT imported_via_excel;

ALTER TABLE crm_customer_pool_log ADD COLUMN IF NOT EXISTS follow_up_due_at TIMESTAMP;

CREATE UNIQUE INDEX IF NOT EXISTS uk_customer_pool_follow_up_reminder
    ON crm_customer_pool_log (tenant_id, customer_id, operator_id, follow_up_due_at)
    WHERE action = 'reminder' AND follow_up_due_at IS NOT NULL;

CREATE INDEX IF NOT EXISTS idx_customer_pool_assigned_claims
    ON crm_customer (tenant_id, customer_id)
    WHERE pool_status = 'assigned' AND claimed_at IS NOT NULL AND owner_id IS NOT NULL AND status = 1;

CREATE INDEX IF NOT EXISTS idx_chat_message_user_activity
    ON crm_chat_message (tenant_id, session_id, create_time DESC)
    WHERE role = 'user';
