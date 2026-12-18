# Multi-Tenant LLM Gateway & Semantic Cache Proxy

A unified control plane between client applications and upstream LLM providers (Google Gemini and Groq), built with **Java 17+**, **Spring Boot 4.2**, **PostgreSQL 17 (`pgvector`)**, **Redis 7**, and **React + Vite**.

It enforces tenant-scoped API key authentication, sliding-window rate limits, atomic dollar-budget caps, semantic prompt caching, automatic provider failover, and request-level cost telemetry from a single `POST /v1/chat` entry point.

**Repository:** `https://github.com/gnanesh-200716/llm-gateway`

---

## Core Capabilities

* **API Key Management:** Generates `gw_live_`-prefixed keys using `SecureRandom`, displays the raw secret once at tenant creation, and stores only its 64-character SHA-256 hash (`api_key_hash`) in PostgreSQL.
* **Traffic & Budget Gates:** Rejects exhausted tenants (`402 Payment Required`) and rate-limited bursts (`429 Too Many Requests`) before making any embedding or generative LLM call.
* **Semantic Prompt Caching:** Embeds prompts into 768-dimension vectors (`gemini-embedding-001`) and matches rephrased questions per tenant in PostgreSQL `pgvector` using cosine distance backed by an HNSW index, serving hits at `$0.000000` generation cost.
* **Provider Failover:** Normalizes Google Gemini (`gemini-3.5-flash-lite`) and Groq (`openai/gpt-oss-120b`) behind one internal contract (`LlmResult`) and fails over transparently when the primary provider returns an error.
* **Live Control Plane UI:** A React + Vite dashboard displaying KPI summaries, hit-vs-miss latency comparisons, outcome distributions, tenant budgets, filterable request logs, tenant provisioning, and an in-memory `/v1/chat` playground.

---

## Architecture & Request Pipeline

Every `POST /v1/chat` call passes through six sequential stages inside `ChatGatewayController`:

```text
Client App / React Control Plane (:5173)
                  │
                  ▼  POST /v1/chat  (Header: X-API-Key: gw_live_...)
┌──────────────────────────────────────────────────────────────────────┐
│                   Spring Boot Gateway (:8080)                        │
│                                                                      │
│  1. API Key Auth        SHA-256 lookup in Postgres  ──► 401 Unauth   │
│  2. Budget Gate         spend >= monthly_budget     ──► 402 Blocked  │
│  3. Rate Limit Gate     Redis ZSET + Lua (60s RPM)  ──► 429 Blocked  │
│  4. Semantic Cache      pgvector HNSW (tenant_id)   ──► 200 HIT      │
│                         threshold >= 0.88               ($0.00 gen)  │
│  5. Failover Router     Primary: Gemini (flash-lite)                 │
│                         Backup:  Groq (gpt-oss-120b)──► 200 MISS /   │
│  6. Post-Processing     BigDecimal billing + cache      FAILOVER     │
│                         insert + request_logs audit                  │
└──────────────────────────────────────────────────────────────────────┘
            │                          │                      │
            ▼                          ▼                      ▼
   PostgreSQL 17 (:5433)         Redis 7 (:6379)      Gemini / Groq APIs
   (tenants, request_logs,       (rate_limit:{id}     (REST via Spring
    semantic_cache w/ HNSW)       sorted sets)         RestClient)
```

---

## Engineering Decisions & Trade-Offs

| Decision | Choice Made | Why |
| :--- | :--- | :--- |
| **API key hashing** | SHA-256 instead of BCrypt | BCrypt is intentionally slow (~100 ms+) to resist brute-forcing low-entropy passwords. High-entropy `SecureRandom` `gw_live_` keys resist brute-force guessing directly, so SHA-256 authenticates requests in under a millisecond without adding proxy overhead. |
| **Rate limiting** | Redis `ZSET` + Lua script instead of fixed-window `INCR` | A fixed-minute `INCR` counter allows up to 2x a tenant's RPM across a minute boundary. Storing millisecond timestamps in a sorted set keyed by `rate_limit:{tenantId}` with UUID members (preventing same-millisecond collisions) enforces a rolling 60-second window atomically across concurrent requests. |
| **Concurrent billing** | Atomic SQL `UPDATE` + `BigDecimal` | Reading `current_spend_usd` into Java, adding cost, and saving back creates lost-update races under concurrency. `TenantRepository.incrementSpend` runs `SET current_spend_usd = current_spend_usd + :cost` directly in PostgreSQL using `BigDecimal` (`RoundingMode.HALF_UP`, scale `6`). |
| **Cache failure mode** | Fail-open `Optional` returns | If the embedding endpoint times out, hits quota, or a vector query errors, `EmbeddingService` and `SemanticCacheService` log a warning and return empty so `/v1/chat` still serves the caller from Gemini or Groq rather than failing with `500`. |
| **Tenant isolation** | `WHERE tenant_id = :tenantId` on every vector search | Prevents Tenant B from receiving cached answers generated from Tenant A's prompts. Verified directly with identical prompts across separate tenants. |
| **Schema & timezone** | Flyway + `ddl-auto: validate` + JVM `UTC` lock | Versioned SQL migrations manage `pgvector` extensions and HNSW indexes deterministically while Hibernate validates entity mappings at startup. Locking JVM timezone to `UTC` prevents PostgreSQL 17 from rejecting Windows' legacy `Asia/Calcutta` timezone ID. |
| **Dashboard security** | `api_key_hash` omitted; in-memory playground keys | `/admin/analytics/tenants` projects only non-secret tenant fields, and the React playground stores pasted `gw_live_` keys only in component state (not `localStorage`). |

### Real Bug Caught During Development: Fractional-Cent Rounding Drift

In the initial `V1` schema, `request_logs.cost_usd` used `NUMERIC(10, 6)` while `tenants.current_spend_usd` used `NUMERIC(10, 4)`. Individual short Gemini calls cost `$0.000001` to `$0.000003`, which rounded down to `0.0000` on the tenant row—producing `$0.000008` in aggregate logs while every tenant displayed `$0.0000` spent.

`V2__expand_tenant_spend_precision.sql` fixes this without altering applied `V1` checksums by widening `tenants.monthly_budget_usd` and `tenants.current_spend_usd` to `NUMERIC(12, 6)` and backfilling historical spend from `request_logs`.

---

## Observed Local Benchmarks

Numbers recorded from local Docker (`localhost:5433` Postgres, `localhost:6379` Redis) against live Gemini and Groq APIs:

### Request Lifecycle Sample

| Scenario | Status | Provider | Tokens | Gen Cost | Latency | Cosine Similarity |
| :--- | :--- | :--- | ---: | ---: | ---: | ---: |
| Initial prompt (Tenant A) | `MISS` | `gemini` | 37 | `$0.000003` | `2119 ms` | — |
| Rephrased prompt (Tenant A) | `HIT` | `cache` | 0 | `$0.000000` | `432 ms` | `0.9582` |
| Unrelated prompt (Tenant A) | `MISS` | `gemini` | 17 | `$0.000001` | `1029 ms` | — |
| Same prompt (Tenant B — isolation check) | `MISS` | `gemini` | 33 | `$0.000002` | `1356 ms` | — |
| Backup path (primary failed) | `FAILOVER` | `groq` | 161 | *pre-billing run* | `1143 ms` | — |
| Over RPM limit (`429`) | `BLOCKED_RATE_LIMIT` | `none` | 0 | `$0.000000` | `4 ms` | — |
| Over budget (`402`) | `BLOCKED_BUDGET` | `none` | 0 | `$0.000000` | `11 ms` | — |

### Aggregate Snapshot (`GET /admin/analytics/summary`)

* **10 total requests:** `1 HIT`, `6 MISS`, `1 FAILOVER`, `1 BLOCKED_RATE_LIMIT`, `1 BLOCKED_BUDGET` (`3` vectors stored at `768` dimensions)
* **12.5% cache hit rate:** computed over cache-eligible calls (`hits / (hits + misses + failovers)`) so `429`/`402` rejections do not skew cache efficiency
* **4.0x faster average hit:** `432.0 ms` (`HIT`) vs. `1743.9 ms` average across live LLM calls (`MISS` / `FAILOVER`)
* **Total tokens / spend / est. savings:** `321` tokens · `$0.000008` spent · `$0.000001` estimated savings

> **Why is a cache hit ~432 ms instead of <10 ms?** Most of that latency is the remote HTTPS round-trip to Gemini's `gemini-embedding-001` endpoint; the local `pgvector` HNSW lookup itself takes only a few milliseconds. An L1 Redis exact-hash cache or local embedding model would bring repeat hits into single-digit milliseconds.

*(The `FAILOVER` row above was captured during the Day 2 failover check, before Day 3 token billing was enabled.)*

---

## API Reference

| Method | Endpoint | Auth | Description |
| :--- | :--- | :--- | :--- |
| `POST` | `/admin/tenants` | Local dev | Create a tenant with `rpmLimit` and `monthlyBudgetUsd`; returns raw `gw_live_` key once |
| `POST` | `/v1/chat` | `X-API-Key` | Execute rate limit, budget, semantic cache, failover routing, billing, and audit logging |
| `GET` | `/admin/analytics/summary` | Local dev | Return request counts, cache hit rate, latency averages, spend, and estimated savings |
| `GET` | `/admin/analytics/tenants` | Local dev | List tenant metrics and budget utilization without `api_key_hash` |
| `GET` | `/admin/analytics/logs?limit=25` | Local dev | Return recent audit rows joined with tenant names (`limit` clamped `1–100`) |
| `GET` | `/actuator/health` | Public | Spring Boot health endpoint checking database and Redis connectivity |

### Quick Smoke Test (PowerShell)

```powershell
# 1. Create a tenant and capture its one-time key
$tenant = Invoke-RestMethod -Uri "http://localhost:8080/admin/tenants" `
  -Method Post -ContentType "application/json" `
  -Body (@{ name = "Demo Tenant"; rpmLimit = 20; monthlyBudgetUsd = 1.00 } | ConvertTo-Json)

$headers = @{ "X-API-Key" = $tenant.apiKey }

# 2. First prompt (MISS -> calls Gemini and caches 768-dim embedding)
Invoke-RestMethod -Uri "http://localhost:8080/v1/chat" `
  -Method Post -Headers $headers -ContentType "application/json" `
  -Body (@{ prompt = "What is an API gateway in one short sentence?" } | ConvertTo-Json)

# 3. Rephrased prompt (HIT -> served from pgvector, $0.000000 generation cost)
Invoke-RestMethod -Uri "http://localhost:8080/v1/chat" `
  -Method Post -Headers $headers -ContentType "application/json" `
  -Body (@{ prompt = "Can you explain what an API gateway is in one brief sentence?" } | ConvertTo-Json)
```

Sample cache-hit response:

```json
{
  "answer": "An API gateway is a single entry point that manages, routes, and secures all requests between clients and a system's backend services.",
  "cacheStatus": "HIT",
  "providerUsed": "cache",
  "modelUsed": "gemini-3.5-flash-lite",
  "tokensUsed": 0,
  "costUsd": 0.000000,
  "latencyMs": 432,
  "cacheSimilarity": 0.9582
}
```

---

## Project Structure

```text
llm-gateway/
├── docker-compose.yml                # PostgreSQL 17 (pgvector :5433) & Redis 7 (:6379)
├── .env.example                      # Required API key placeholders
├── backend/
│   ├── pom.xml                       # Spring Boot 4.2.0, Flyway, JPA, Redis, Actuator
│   └── src/main/
│       ├── java/com/gateway/llmgatewayapi/
│       │   ├── config/
│       │   │   └── CorsConfig.java
│       │   ├── controller/
│       │   │   ├── AdminTenantController.java
│       │   │   ├── AnalyticsController.java
│       │   │   └── ChatGatewayController.java
│       │   ├── dto/
│       │   │   ├── ChatRequest.java
│       │   │   ├── ChatResponse.java
│       │   │   ├── CreateTenantRequest.java
│       │   │   ├── CreateTenantResponse.java
│       │   │   └── LlmResult.java
│       │   ├── model/
│       │   │   ├── RequestLog.java
│       │   │   └── Tenant.java
│       │   ├── repository/
│       │   │   ├── RequestLogRepository.java
│       │   │   └── TenantRepository.java
│       │   └── service/
│       │       ├── ApiKeyService.java
│       │       ├── CostCalculatorService.java
│       │       ├── EmbeddingService.java
│       │       ├── LlmRouterService.java
│       │       ├── RateLimiterService.java
│       │       └── SemanticCacheService.java
│       └── resources/
│           ├── application.yaml
│           └── db/migration/
│               ├── V1__init_schema.sql
│               └── V2__expand_tenant_spend_precision.sql
└── frontend/
    ├── index.html
    └── src/
        ├── api.js                    # Typed REST helpers for /admin and /v1/chat
        ├── App.jsx                   # Overview, Playground, and Tenants views
        └── index.css                 # Responsive light-mode UI & design tokens
```

---

## Run Locally

### Prerequisites
* Java 17+ (Maven wrapper included via `mvnw` / `mvnw.cmd`)
* Node.js 18+ and npm
* Docker Desktop running locally
* Free-tier API keys from Google AI Studio (Gemini) and Groq

### 1. Clone and Configure Secrets

```powershell
git clone [https://github.com/gnanesh-200716/llm-gateway.git](https://github.com/gnanesh-200716/llm-gateway.git)
cd llm-gateway
Copy-Item .env.example .env
```

Edit `.env` to set `GEMINI_API_KEY` and `GROQ_API_KEY` (`.env` is gitignored).

*(On macOS/Linux, use `cp .env.example .env` and `./mvnw spring-boot:run`.)*

### 2. Start PostgreSQL (`pgvector`) and Redis

```powershell
docker compose up -d
```

PostgreSQL is mapped to host port `5433` (avoiding collisions with local PostgreSQL installations on `5432`) and Redis listens on `6379`.

### 3. Start the Backend (`:8080`)

```powershell
cd backend
.\mvnw.cmd spring-boot:run
```

Flyway runs `V1` and `V2` automatically at startup. Confirm health at `http://localhost:8080/actuator/health`.

### 4. Start the Control Plane UI (`:5173`)

In a second terminal:

```powershell
cd frontend
npm install
npm run dev
```

Open `http://localhost:5173`. Create a tenant under **Tenants**, click **Use in Playground**, and send the same question twice (once normally, once rephrased) to observe `MISS` → `HIT` and live updates on **Overview**.

---

## Known Limitations & Next Steps

Building this incrementally exposed clear production gaps worth calling out:

* **Unauthenticated `/admin/*` endpoints:** Currently left open for local control-plane development; a deployed environment requires admin auth/RBAC (JWT, mTLS, or internal network restriction).
* **Embedding latency on cache hits:** Adding an L1 Redis exact-prompt hash check and/or a local embedding model would remove the ~400 ms remote embedding call on repeat hits.
* **HNSW recall under heavy multi-tenancy:** Strict `WHERE tenant_id = ?` filtering on an approximate HNSW index can shrink candidate sets once a single table holds millions of rows across many tenants. Production fixes typically enable `pgvector` iterative index scans or partition `semantic_cache` by tenant.
* **Non-streaming completions & embedding cost accounting:** `/v1/chat` currently returns full JSON completions rather than SSE streams, and billing tracks generative tokens only (not embedding tokens).
* **Automated tests & CI:** Integration tests with Testcontainers (Postgres `pgvector` + Redis) and a GitHub Actions compile/test workflow are planned next.

---

## Development History

Built iteratively via feature branches and pull requests (`day-1-setup` → `day-2-proxy` → `day-3-rate-limit-budget` → `day-4-semantic-cache` → `day-5-analytics-dashboard`):

* **Day 1:** Docker Compose (`pgvector` + Redis), Flyway `V1` schema, UTC timezone lock, Actuator health checks
* **Day 2:** `SecureRandom` + SHA-256 tenant keys, Gemini-to-Groq failover router, request audit logging
* **Day 3:** Redis Lua sliding-window rate limiter (`429`) and atomic `BigDecimal` budget enforcement (`402`)
* **Day 4:** `gemini-embedding-001` 768-dim vector service, tenant-isolated `pgvector` HNSW lookup, fail-open caching
* **Day 5:** Analytics endpoints, CORS config, React + Vite control plane, `V2` spend precision migration

---

**Author:** S. Gnaneshwaran ([gnanesh-200716](https://github.com/gnanesh-200716))
