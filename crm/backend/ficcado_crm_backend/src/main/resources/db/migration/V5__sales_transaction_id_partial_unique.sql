-- VW-002: Add partial unique index on sales(transaction_id) where transaction_id IS NOT NULL.
-- Eliminates duplicate sales from payment retries or concurrent webhook/verify deliveries.
-- Rule R5: No new columns on existing CRM tables; index only.

CREATE UNIQUE INDEX IF NOT EXISTS idx_sales_transaction_id_unique
    ON sales (transaction_id)
    WHERE transaction_id IS NOT NULL;

