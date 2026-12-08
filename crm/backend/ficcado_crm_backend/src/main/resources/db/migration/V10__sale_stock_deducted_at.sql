-- V10: Phase 2 D2. WhatsApp orders are saved without taking stock; the admin's confirmation takes it.
-- NULL means stock has not been taken for this sale yet.
ALTER TABLE sales ADD COLUMN stock_deducted_at TIMESTAMPTZ;
