-- V11: Phase 2 C5. The sales list can sort by total amount; every other filter/sort column
-- (created_at, sale_source, sale_status, payment_status, delivery_status) is already indexed (V1, V8).
CREATE INDEX idx_sales_total_amount ON sales (total_amount);
