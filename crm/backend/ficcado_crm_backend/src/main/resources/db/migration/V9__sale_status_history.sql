-- V9: Phase 2 D5. Typed delivery-status history shown to customers (W3) and the final delivery status set.
-- sales_logs stays the internal free-text audit log.
ALTER TABLE sales
    ADD CONSTRAINT chk_sales_delivery_status CHECK (delivery_status IN (
        'PENDING', 'CONFIRMED', 'PACKED_AND_READY_FOR_SHIPMENT', 'IN_TRANSIT', 'OUT_FOR_DELIVERY',
        'ORDER_DELIVERED_SUCCESSFULLY', 'DELIVERED', 'ORDER_MISSING', 'ORDER_FAILED_TO_DELIVER_AND_RETURNING_BACK',
        'FAILED', 'SPECIFIC_ITEMS_RETURNING', 'ALL_ITEMS_RETURNING_BACK', 'RETURNED', 'CANCELLED'));

CREATE TABLE sale_status_history (
    id                  BIGSERIAL    PRIMARY KEY,
    sale_id             BIGINT       NOT NULL REFERENCES sales(id) ON DELETE CASCADE,
    from_status         VARCHAR(100),
    to_status           VARCHAR(100) NOT NULL,
    changed_by_admin_id BIGINT       REFERENCES admins(id) ON DELETE SET NULL,
    changed_at          TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    note                VARCHAR(500)
);

CREATE INDEX idx_sale_status_history_sale       ON sale_status_history (sale_id, changed_at);
CREATE INDEX idx_sale_status_history_changed_by ON sale_status_history (changed_by_admin_id);
