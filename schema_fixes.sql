-- One-off PostgreSQL script. Safe to re-run: every statement checks that the object exists first.
-- Run it BEFORE starting the app with the new entities.
-- Optional: drop it into src/main/resources/db/migration/V1__schema_fixes.sql if you adopt Flyway.

-- 1) HIB-ID-003: product_price_seq must match allocationSize = 50 in ProductPrice.
--    setval moves the sequence past existing ids so the pooled optimizer cannot reuse them.
DO $$
BEGIN
    IF to_regclass('public.product_price_seq') IS NOT NULL THEN
        ALTER SEQUENCE public.product_price_seq INCREMENT BY 50;
        IF to_regclass('public.product_price') IS NOT NULL THEN
            PERFORM setval('public.product_price_seq',
                           COALESCE((SELECT MAX(id) FROM public.product_price), 0) + 50);
        END IF;
    END IF;
END $$;

-- 2) HIB-ENTITY-008: @Version columns. Existing rows must be backfilled with 0,
--    otherwise Spring Data treats rows with a null version as new and tries to INSERT them.
ALTER TABLE IF EXISTS public.plan_product_price ADD COLUMN IF NOT EXISTS version BIGINT NOT NULL DEFAULT 0;
ALTER TABLE IF EXISTS public.product_price      ADD COLUMN IF NOT EXISTS version BIGINT NOT NULL DEFAULT 0;

-- 3) DB-SCHEMA-002: indexes on the four unindexed foreign keys.
DO $$
BEGIN
    IF to_regclass('public.active_price_plan') IS NOT NULL THEN
        CREATE INDEX IF NOT EXISTS idx_active_price_plan_plan_id
            ON public.active_price_plan (plan_id);
    END IF;
    IF to_regclass('public.customer_invoices') IS NOT NULL THEN
        CREATE INDEX IF NOT EXISTS idx_customer_invoices_customer_id
            ON public.customer_invoices (customer_id);
    END IF;
    IF to_regclass('public.payment') IS NOT NULL THEN
        CREATE INDEX IF NOT EXISTS idx_payment_invoice_internal_id
            ON public.payment (invoice_internal_id);
    END IF;
    IF to_regclass('public.plan_paid_item_usage_history') IS NOT NULL THEN
        CREATE INDEX IF NOT EXISTS idx_plan_paid_item_usage_history_customer_id
            ON public.plan_paid_item_usage_history (customer_id);
    END IF;
END $$;