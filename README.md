# Multi-Tenant LLM Gateway & Semantic Cache Proxy

A production-oriented AI gateway built with **Java 21, Spring Boot 4.2, PostgreSQL 17 (`pgvector`), Redis 7, and React**. It sits between client applications and upstream LLM providers (Google Gemini and Groq) to handle tenant API key auth, automatic failover, sliding-window rate limiting, atomic dollar-budget enforcement, semantic prompt caching, and live telemetry.

## Architecture

```text
Client App / React Control Plane (localhost:5173)
                  │
                  ▼  POST /v1/chat (X-API-Key: gw_live_...)
     ┌────────────────────────────────────────────────────────┐
     │             Spring Boot Gateway (:8080)                │
     │                                                        │
     │  1. SHA-256 API Key Auth          ──► 401 Unauthorized │
     │  2. Atomic Budget Gate (Postgres) ──► 402 Payment Req  │
     │  3. Sliding-Window RPM (Redis Lua)──► 429 Too Many Req │
     │  4. Semantic Cache (pgvector HNSW)──► HIT ($0.00 cost) │
     │  5. Provider Failover Router                           │
     │       ├─ Primary: Gemini (gemini-3.5-flash-lite)       │
     │       └─ Backup:  Groq   (openai/gpt-oss-120b)         │
     │  6. Audit Logging + Micro-Cent Billing (BigDecimal)    │
     └────────────────────────────────────────────────────────┘