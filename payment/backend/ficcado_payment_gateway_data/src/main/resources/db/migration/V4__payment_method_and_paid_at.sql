-- Phase 2 C1/D4: the CRM sale shows how and when a website order was paid.
-- payment_method is Razorpay's own method name ("upi", "card", "netbanking", ...); the CRM maps it to its
-- PaymentMode enum, so the mapping has one owner. NULL until Razorpay reports it.
ALTER TABLE payment_transactions
    ADD COLUMN payment_method VARCHAR(30) CHECK (payment_method ~ '^[a-z_]{2,30}$'),
    ADD COLUMN paid_at        TIMESTAMPTZ;
