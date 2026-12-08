-- V8: Phase 2 D1 + D4.
-- sale_source is the only record of where a sale came from (replaces the CRM SALE / WEBSITE SALE remarks prefix).
-- No default: a code path that forgets the source must fail, not guess.
ALTER TABLE sales
    ADD COLUMN sale_source VARCHAR(20) NOT NULL
        CONSTRAINT chk_sales_sale_source CHECK (sale_source IN ('ADMIN', 'WEBSITE', 'WHATSAPP', 'CUSTOM'));

-- Sales list: filter by tab, newest first.
CREATE INDEX idx_sales_source_created_at ON sales (sale_source, created_at DESC);

-- mode_of_payment already holds the payment method; constrain it instead of adding a second column.
ALTER TABLE sales
    ADD CONSTRAINT chk_sales_mode_of_payment CHECK (mode_of_payment IN (
        'CASH', 'UPI', 'CARD', 'BANK_TRANSFER', 'NET_BANKING', 'WALLET', 'EMI', 'PAY_LATER'));

ALTER TABLE sales
    ADD COLUMN razorpay_order_id      VARCHAR(100),
    ADD COLUMN paid_amount            NUMERIC(12,2) CONSTRAINT chk_sales_paid_amount CHECK (paid_amount >= 0),
    ADD COLUMN paid_at                TIMESTAMPTZ,
    ADD COLUMN courier_name           VARCHAR(100),
    ADD COLUMN tracking_number        VARCHAR(100),
    ADD COLUMN tracking_url           VARCHAR(500),
    ADD COLUMN expected_delivery_date DATE,
    -- Server-generated idempotency key for WhatsApp orders placed on the website.
    ADD COLUMN submission_id          VARCHAR(64);

CREATE UNIQUE INDEX idx_sales_razorpay_order_id_unique ON sales (razorpay_order_id) WHERE razorpay_order_id IS NOT NULL;
CREATE UNIQUE INDEX idx_sales_submission_id_unique     ON sales (submission_id)     WHERE submission_id IS NOT NULL;

ALTER TABLE sale_line_items ADD COLUMN color VARCHAR(50);
