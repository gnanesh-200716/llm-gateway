ALTER TABLE tenants
    ALTER COLUMN monthly_budget_usd TYPE NUMERIC(12, 6),
    ALTER COLUMN monthly_budget_usd SET DEFAULT 5.000000,
    ALTER COLUMN current_spend_usd TYPE NUMERIC(12, 6),
    ALTER COLUMN current_spend_usd SET DEFAULT 0.000000;

-- Backfill exact spend from historical audit logs
UPDATE tenants t
SET current_spend_usd = COALESCE((
    SELECT SUM(l.cost_usd)
    FROM request_logs l
    WHERE l.tenant_id = t.id
), 0.000000);