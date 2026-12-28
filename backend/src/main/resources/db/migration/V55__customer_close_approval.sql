CREATE TABLE crm_customer_close_approval (
    approval_id BIGINT PRIMARY KEY,
    tenant_id BIGINT NOT NULL,
    customer_id BIGINT NOT NULL REFERENCES crm_customer (customer_id),
    company_name TEXT NOT NULL,
    applicant_id BIGINT NOT NULL,
    applicant_name TEXT NOT NULL,
    contract_key TEXT NOT NULL,
    contract_name TEXT NOT NULL,
    status VARCHAR(12) NOT NULL CHECK (status IN ('pending', 'approved', 'rejected', 'cancelled')),
    submitted_at TIMESTAMP NOT NULL,
    reviewer_id BIGINT,
    reviewed_at TIMESTAMP,
    review_note VARCHAR(500)
);

CREATE UNIQUE INDEX uq_customer_close_approval_pending
    ON crm_customer_close_approval (tenant_id, customer_id) WHERE status = 'pending';
CREATE INDEX idx_customer_close_approval_customer
    ON crm_customer_close_approval (tenant_id, customer_id, approval_id DESC);
CREATE INDEX idx_customer_close_approval_queue
    ON crm_customer_close_approval (tenant_id, status, approval_id DESC);

-- Retire a pending contract application when its original customer assignment or stage changes.
CREATE FUNCTION cancel_customer_close_approval() RETURNS TRIGGER AS $$
BEGIN
    IF OLD.stage IS DISTINCT FROM NEW.stage
        OR OLD.owner_id IS DISTINCT FROM NEW.owner_id
        OR OLD.pool_status IS DISTINCT FROM NEW.pool_status
        OR OLD.status IS DISTINCT FROM NEW.status THEN
        UPDATE crm_customer_close_approval
        SET status = 'cancelled', reviewed_at = CURRENT_TIMESTAMP,
            review_note = '客户阶段、负责人或公海池状态已变更，请重新提交成交申请'
        WHERE tenant_id = OLD.tenant_id AND customer_id = OLD.customer_id AND status = 'pending';
    END IF;
    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER trg_cancel_customer_close_approval
    AFTER UPDATE OF stage, owner_id, pool_status, status ON crm_customer
    FOR EACH ROW EXECUTE FUNCTION cancel_customer_close_approval();
