CREATE EXTENSION IF NOT EXISTS vector;

CREATE TABLE tenants (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    name VARCHAR(100) NOT NULL,
    api_key_hash VARCHAR(64) UNIQUE NOT NULL,
    rpm_limit INT NOT NULL DEFAULT 20,
    monthly_budget_usd NUMERIC(10, 4) NOT NULL DEFAULT 5.0000,
    current_spend_usd NUMERIC(10, 4) NOT NULL DEFAULT 0.0000,
    created_at TIMESTAMP DEFAULT NOW()
);

CREATE TABLE semantic_cache (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id UUID NOT NULL REFERENCES tenants(id) ON DELETE CASCADE,
    prompt_text TEXT NOT NULL,
    response_text TEXT NOT NULL,
    embedding vector(768) NOT NULL,
    model_used VARCHAR(50) NOT NULL,
    created_at TIMESTAMP DEFAULT NOW()
);

CREATE INDEX idx_semantic_cache_hnsw
    ON semantic_cache USING hnsw (embedding vector_cosine_ops);

CREATE TABLE request_logs (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id UUID NOT NULL REFERENCES tenants(id) ON DELETE CASCADE,
    cache_status VARCHAR(20) NOT NULL,
    provider_used VARCHAR(50),
    latency_ms INT NOT NULL,
    tokens_used INT DEFAULT 0,
    cost_usd NUMERIC(10, 6) DEFAULT 0.000000,
    created_at TIMESTAMP DEFAULT NOW()
);