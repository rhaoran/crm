-- Public and assigned customers share one record and retain their original customer ID.
ALTER TABLE crm_customer
    ALTER COLUMN owner_id DROP NOT NULL,
    ADD COLUMN IF NOT EXISTS pool_status VARCHAR(20) NOT NULL DEFAULT 'assigned',
    ADD COLUMN IF NOT EXISTS pool_entered_at TIMESTAMP,
    ADD COLUMN IF NOT EXISTS claimed_at TIMESTAMP,
    ADD COLUMN IF NOT EXISTS legal_representative VARCHAR(255),
    ADD COLUMN IF NOT EXISTS unified_social_credit_code VARCHAR(32),
    ADD COLUMN IF NOT EXISTS province_code VARCHAR(32),
    ADD COLUMN IF NOT EXISTS city_code VARCHAR(32),
    ADD COLUMN IF NOT EXISTS district_code VARCHAR(32),
    ADD COLUMN IF NOT EXISTS intent_level VARCHAR(20);

CREATE INDEX IF NOT EXISTS idx_customer_public_pool
    ON crm_customer (tenant_id, pool_entered_at DESC NULLS LAST, customer_id DESC)
    WHERE pool_status = 'public' AND owner_id IS NULL AND status = 1;

CREATE TABLE IF NOT EXISTS crm_customer_pool_log (
    id BIGINT PRIMARY KEY,
    tenant_id BIGINT NOT NULL,
    customer_id BIGINT NOT NULL,
    action VARCHAR(20) NOT NULL,
    operator_id BIGINT NOT NULL,
    to_owner_id BIGINT,
    create_time TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

ALTER TABLE crm_customer_pool_log ALTER COLUMN to_owner_id DROP NOT NULL;

CREATE INDEX IF NOT EXISTS idx_customer_pool_log_weekly_claims
    ON crm_customer_pool_log (tenant_id, to_owner_id, create_time)
    WHERE action = 'claim';
