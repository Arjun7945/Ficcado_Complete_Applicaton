-- =============================================================================
-- Ficcado Website Data — V5 Schema Migration: Server-Side Cart Items (VW-031)
-- Owns authenticated customer server-side cart lines.
-- Strict Microservices Separation: No FK constraints to Ficcado-Data (different DB).
-- Zero changes to CRM tables.
-- =============================================================================

CREATE TABLE IF NOT EXISTS customer_cart_items (
    id BIGSERIAL PRIMARY KEY,
    customer_id BIGINT NOT NULL,
    item_id BIGINT NOT NULL,
    size VARCHAR(32) NOT NULL,
    quantity INTEGER NOT NULL CHECK (quantity > 0),
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uq_customer_cart_item UNIQUE (customer_id, item_id, size)
);

CREATE INDEX IF NOT EXISTS idx_cart_items_customer_id ON customer_cart_items(customer_id);
CREATE INDEX IF NOT EXISTS idx_cart_items_updated_at ON customer_cart_items(updated_at);

