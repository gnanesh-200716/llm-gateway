import { useCallback, useEffect, useMemo, useState } from 'react';
import {
  API_BASE,
  createTenant,
  fetchLogs,
  fetchSummary,
  fetchTenants,
  sendChat,
} from './api';

const SAMPLE_PROMPTS = [
  'What is an API gateway in one short sentence?',
  'Can you explain what an API gateway is in one brief sentence?',
  'Explain Redis sorted sets in one short sentence.',
];

function formatUsd(value, digits = 6) {
  const num = Number(value ?? 0);
  if (Number.isNaN(num)) return `$${(0).toFixed(digits)}`;
  return `$${num.toFixed(digits)}`;
}

function formatMs(value) {
  const num = Number(value ?? 0);
  if (!Number.isFinite(num) || num <= 0) return '0 ms';
  return num >= 100 ? `${Math.round(num)} ms` : `${num.toFixed(1)} ms`;
}

function formatTimestamp(iso) {
  if (!iso) return '—';
  const date = new Date(iso);
  if (Number.isNaN(date.getTime())) return '—';
  return date.toLocaleString(undefined, {
    month: 'short',
    day: 'numeric',
    hour: '2-digit',
    minute: '2-digit',
    second: '2-digit',
  });
}

function statusClass(status) {
  if (status === 'HIT') return 'hit';
  if (status === 'FAILOVER') return 'failover';
  if (status?.startsWith('BLOCKED')) return 'blocked';
  return '';
}

function statusLabel(status) {
  if (status === 'BLOCKED_RATE_LIMIT') return 'RATE_LIMIT';
  if (status === 'BLOCKED_BUDGET') return 'BUDGET';
  return status ?? 'UNKNOWN';
}

export default function App() {
  const [view, setView] = useState('overview');
  const [summary, setSummary] = useState(null);
  const [tenants, setTenants] = useState([]);
  const [logs, setLogs] = useState([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState('');
  const [lastUpdated, setLastUpdated] = useState(null);
  const [statusFilter, setStatusFilter] = useState('ALL');

  // Playground state (API key stays in React memory only)
  const [apiKey, setApiKey] = useState('');
  const [prompt, setPrompt] = useState(SAMPLE_PROMPTS[0]);
  const [chatLoading, setChatLoading] = useState(false);
  const [chatResult, setChatResult] = useState(null);
  const [chatError, setChatError] = useState('');

  // Tenant creation state
  const [tenantName, setTenantName] = useState('');
  const [rpmLimit, setRpmLimit] = useState('20');
  const [monthlyBudgetUsd, setMonthlyBudgetUsd] = useState('1.00');
  const [creatingTenant, setCreatingTenant] = useState(false);
  const [tenantFormError, setTenantFormError] = useState('');
  const [newTenantKey, setNewTenantKey] = useState(null);
  const [copiedKey, setCopiedKey] = useState(false);

  const loadAll = useCallback(async () => {
    setLoading(true);
    setError('');
    try {
      const [summaryData, tenantsData, logsData] = await Promise.all([
        fetchSummary(),
        fetchTenants(),
        fetchLogs(30),
      ]);
      setSummary(summaryData);
      setTenants(Array.isArray(tenantsData) ? tenantsData : []);
      setLogs(Array.isArray(logsData) ? logsData : []);
      setLastUpdated(new Date());
    } catch (err) {
      setError(
        err?.message ??
          `Cannot reach gateway API at ${API_BASE}. Check that Spring Boot and Docker are running.`
      );
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    loadAll();
  }, [loadAll]);

  const filteredLogs = useMemo(() => {
    if (statusFilter === 'ALL') return logs;
    if (statusFilter === 'BLOCKED') {
      return logs.filter((entry) => entry.cacheStatus?.startsWith('BLOCKED'));
    }
    return logs.filter((entry) => entry.cacheStatus === statusFilter);
  }, [logs, statusFilter]);

  const outcomes = useMemo(() => {
    const total = Number(summary?.totalRequests ?? 0);
    const rows = [
      { key: 'hit', label: 'Cache Hit', count: Number(summary?.cacheHits ?? 0), color: 'var(--accent)' },
      { key: 'miss', label: 'Live Miss', count: Number(summary?.cacheMisses ?? 0), color: 'var(--ink)' },
      { key: 'failover', label: 'Failover', count: Number(summary?.failovers ?? 0), color: 'var(--warn)' },
      {
        key: 'blocked',
        label: 'Blocked (429 / 402)',
        count:
          Number(summary?.blockedRateLimit ?? 0) +
          Number(summary?.blockedBudget ?? 0),
        color: 'var(--danger)',
      },
    ];
    return rows.map((row) => ({
      ...row,
      pct: total > 0 ? Math.round((row.count / total) * 1000) / 10 : 0,
    }));
  }, [summary]);

  const speedup = useMemo(() => {
    const hitMs = Number(summary?.avgHitLatencyMs ?? 0);
    const missMs = Number(summary?.avgMissLatencyMs ?? 0);
    if (hitMs <= 0 || missMs <= 0) return null;
    return (missMs / hitMs).toFixed(1);
  }, [summary]);

  const maxLatency = Math.max(
    Number(summary?.avgHitLatencyMs ?? 0),
    Number(summary?.avgMissLatencyMs ?? 0),
    1
  );

  async function handleSendChat(event) {
    event.preventDefault();
    setChatError('');
    setChatResult(null);

    if (!apiKey.trim()) {
      setChatError('Paste a tenant gw_live_ API key first, or create one in the Tenants tab.');
      return;
    }
    if (!prompt.trim()) {
      setChatError('Enter a prompt to send to /v1/chat.');
      return;
    }

    setChatLoading(true);
    try {
      const response = await sendChat(apiKey, prompt.trim());
      setChatResult(response);
      await loadAll();
    } catch (err) {
      setChatError(err?.message ?? 'Request failed. Check that Spring Boot is running.');
    } finally {
      setChatLoading(false);
    }
  }

  async function handleCreateTenant(event) {
    event.preventDefault();
    setTenantFormError('');
    setNewTenantKey(null);
    setCopiedKey(false);

    if (!tenantName.trim()) {
      setTenantFormError('Enter a tenant name.');
      return;
    }

    setCreatingTenant(true);
    try {
      const created = await createTenant({
        name: tenantName.trim(),
        rpmLimit: Number(rpmLimit),
        monthlyBudgetUsd: Number(monthlyBudgetUsd),
      });
      setNewTenantKey(created);
      setTenantName('');
      await loadAll();
    } catch (err) {
      setTenantFormError(err?.message ?? 'Could not create tenant.');
    } finally {
      setCreatingTenant(false);
    }
  }

  async function handleCopyKey() {
    if (!newTenantKey?.apiKey) return;
    try {
      await navigator.clipboard.writeText(newTenantKey.apiKey);
      setCopiedKey(true);
      setTimeout(() => setCopiedKey(false), 1800);
    } catch {
      setCopiedKey(false);
    }
  }

  return (
    <div className="shell">
      <header className="topbar">
        <div className="brand">
          <div className="brand-mark" aria-hidden="true">GW</div>
          <div>
            <h1 className="brand-title">LLM Gateway</h1>
            <p className="brand-sub mono">{API_BASE}</p>
          </div>
        </div>

        <div className="topbar-controls">
          <nav className="segmented" aria-label="Dashboard views">
            {[
              { id: 'overview', label: 'Overview' },
              { id: 'playground', label: 'Playground' },
              { id: 'tenants', label: 'Tenants' },
            ].map((tab) => (
              <button
                key={tab.id}
                type="button"
                className={`seg-btn ${view === tab.id ? 'active' : ''}`}
                onClick={() => setView(tab.id)}
              >
                {tab.label}
              </button>
            ))}
          </nav>

          <span className="status-pill">
            <span className={`dot ${error ? 'err' : 'ok'}`} />
            {error ? 'Offline' : 'Connected'}
          </span>

          <button type="button" className="btn" onClick={loadAll} disabled={loading}>
            {loading ? 'Refreshing...' : 'Refresh'}
          </button>
        </div>
      </header>

      {error && (
        <div className="banner" role="alert">
          <span>{error}</span>
          <button type="button" className="btn btn-quiet" onClick={loadAll}>
            Retry
          </button>
        </div>
      )}

      {view === 'overview' && (
        <>
          <section className="kpi-strip" aria-label="Gateway summary metrics">
            <div className="kpi-cell">
              <p className="kpi-label">Total requests</p>
              <p className="kpi-value">{summary?.totalRequests ?? 0}</p>
              <p className="kpi-meta">{summary?.cachedEntries ?? 0} cached vectors</p>
            </div>
            <div className="kpi-cell">
              <p className="kpi-label">Cache hit rate</p>
              <p className="kpi-value accent">
                {Number(summary?.cacheHitRatePct ?? 0).toFixed(1)}%
              </p>
              <p className="kpi-meta">
                {summary?.cacheHits ?? 0} hits of{' '}
                {(summary?.cacheHits ?? 0) +
                  (summary?.cacheMisses ?? 0) +
                  (summary?.failovers ?? 0)}{' '}
                eligible
              </p>
            </div>
            <div className="kpi-cell">
              <p className="kpi-label">Avg hit latency</p>
              <p className="kpi-value">{formatMs(summary?.avgHitLatencyMs)}</p>
              <p className="kpi-meta">
                {speedup ? `${speedup}x faster than miss` : 'Waiting for hit data'}
              </p>
            </div>
            <div className="kpi-cell">
              <p className="kpi-label">Recorded spend</p>
              <p className="kpi-value">{formatUsd(summary?.totalSpendUsd)}</p>
              <p className="kpi-meta">
                {Number(summary?.totalTokensUsed ?? 0).toLocaleString()} tokens
              </p>
            </div>
            <div className="kpi-cell">
              <p className="kpi-label">Est. cache savings</p>
              <p className="kpi-value accent">
                {formatUsd(summary?.estimatedSavingsUsd)}
              </p>
              <p className="kpi-meta">
                {summary?.failovers ?? 0} failovers served
              </p>
            </div>
          </section>

          <section className="grid-asymmetric">
            <div className="panel">
              <div className="panel-header">
                <h2 className="panel-title">Latency and request outcomes</h2>
                <p className="panel-note">
                  {lastUpdated ? `Updated ${lastUpdated.toLocaleTimeString()}` : 'Live PostgreSQL'}
                </p>
              </div>

              <div className="bar-group">
                <div>
                  <div className="bar-row-top">
                    <span>Semantic cache HIT</span>
                    <span className="mono">{formatMs(summary?.avgHitLatencyMs)}</span>
                  </div>
                  <div className="bar-track">
                    <div
                      className="bar-fill hit"
                      style={{
                        width: `${Math.max(
                          (Number(summary?.avgHitLatencyMs ?? 0) / maxLatency) * 100,
                          summary?.cacheHits > 0 ? 4 : 0
                        )}%`,
                      }}
                    />
                  </div>
                </div>

                <div>
                  <div className="bar-row-top">
                    <span>Live LLM (MISS / FAILOVER)</span>
                    <span className="mono">{formatMs(summary?.avgMissLatencyMs)}</span>
                  </div>
                  <div className="bar-track">
                    <div
                      className="bar-fill miss"
                      style={{
                        width: `${
                          (Number(summary?.avgMissLatencyMs ?? 0) / maxLatency) * 100
                        }%`,
                      }}
                    />
                  </div>
                </div>
              </div>

              <div className="panel-header" style={{ marginBottom: 10 }}>
                <h3 className="panel-title">Outcome distribution</h3>
                <span className="panel-note mono">
                  {summary?.totalRequests ?? 0} total
                </span>
              </div>

              <div className="stacked-bar" aria-label="Request outcome proportions">
                {outcomes
                  .filter((o) => o.count > 0)
                  .map((o) => (
                    <div
                      key={o.key}
                      className="stacked-seg"
                      style={{ width: `${o.pct}%`, background: o.color }}
                      title={`${o.label}: ${o.count} (${o.pct}%)`}
                    />
                  ))}
              </div>

              <div className="legend-grid">
                {outcomes.map((o) => (
                  <div key={o.key} className="legend-item">
                    <span className="legend-left">
                      <span className="dot" style={{ background: o.color }} />
                      <span>{o.label}</span>
                    </span>
                    <span className="mono">
                      {o.count} ({o.pct}%)
                    </span>
                  </div>
                ))}
              </div>
            </div>

            <div className="panel">
              <div className="panel-header">
                <h2 className="panel-title">Tenants</h2>
                <button
                  type="button"
                  className="btn btn-quiet"
                  onClick={() => setView('tenants')}
                >
                  Manage
                </button>
              </div>

              {tenants.length === 0 ? (
                <div className="empty-state">No tenants registered yet.</div>
              ) : (
                <div className="tenant-list">
                  {tenants.slice(0, 5).map((t) => {
                    const budget = Number(t.monthlyBudgetUsd ?? 0);
                    const spend = Number(t.currentSpendUsd ?? 0);
                    const pct = budget > 0 ? Math.min((spend / budget) * 100, 100) : 100;
                    const exhausted = budget <= 0 || spend >= budget;
                    return (
                      <div key={t.id} className="tenant-item">
                        <div className="tenant-row-top">
                          <span className="tenant-name">{t.name}</span>
                          <span className="mono" style={{ fontSize: 12 }}>
                            {formatUsd(spend, 6)} / {formatUsd(budget, 4)}
                          </span>
                        </div>
                        <div className="tenant-stats mono">
                          <span>{t.rpmLimit} RPM</span>
                          <span>{t.totalRequests} req</span>
                          <span>{t.cacheHits} hits</span>
                          <span>{t.failovers} failover</span>
                        </div>
                        <div className="progress-mini">
                          <div
                            className={`bar-fill ${exhausted ? 'danger' : 'hit'}`}
                            style={{ width: `${exhausted ? 100 : Math.max(pct, 2)}%` }}
                          />
                        </div>
                      </div>
                    );
                  })}
                </div>
              )}
            </div>
          </section>

          <section className="panel">
            <div className="panel-header">
              <div>
                <h2 className="panel-title">Recent request logs</h2>
                <p className="panel-note">Latest 30 gateway calls from request_logs</p>
              </div>

              <div className="filter-row" role="group" aria-label="Filter logs by status">
                {['ALL', 'HIT', 'MISS', 'FAILOVER', 'BLOCKED'].map((filter) => (
                  <button
                    key={filter}
                    type="button"
                    className={`filter-pill ${statusFilter === filter ? 'active' : ''}`}
                    onClick={() => setStatusFilter(filter)}
                  >
                    {filter === 'ALL' ? 'All' : filter}
                  </button>
                ))}
              </div>
            </div>

            {filteredLogs.length === 0 ? (
              <div className="empty-state">No requests match this filter.</div>
            ) : (
              <div className="table-wrap">
                <table className="data-table">
                  <thead>
                    <tr>
                      <th>Time</th>
                      <th>Tenant</th>
                      <th>Status</th>
                      <th>Provider</th>
                      <th className="num">Latency</th>
                      <th className="num">Tokens</th>
                      <th className="num">Cost</th>
                    </tr>
                  </thead>
                  <tbody>
                    {filteredLogs.map((log) => (
                      <tr key={log.id}>
                        <td className="mono" style={{ fontSize: 12, color: 'var(--ink-secondary)' }}>
                          {formatTimestamp(log.createdAt)}
                        </td>
                        <td>{log.tenantName}</td>
                        <td>
                          <span className={`status-tag ${statusClass(log.cacheStatus)}`}>
                            {statusLabel(log.cacheStatus)}
                          </span>
                        </td>
                        <td className="mono" style={{ fontSize: 12 }}>
                          {log.providerUsed}
                        </td>
                        <td className="num mono">{formatMs(log.latencyMs)}</td>
                        <td className="num mono">{log.tokensUsed}</td>
                        <td className="num mono">{formatUsd(log.costUsd)}</td>
                      </tr>
                    ))}
                  </tbody>
                </table>
              </div>
            )}
          </section>
        </>
      )}

      {view === 'playground' && (
        <section className="grid-split">
          <div className="panel">
            <div className="panel-header">
              <div>
                <h2 className="panel-title">Chat gateway playground</h2>
                <p className="panel-note">Calls POST /v1/chat live and refreshes analytics</p>
              </div>
            </div>

            <form onSubmit={handleSendChat}>
              <div className="field">
                <label className="field-label" htmlFor="apiKeyInput">
                  Tenant X-API-Key
                </label>
                <input
                  id="apiKeyInput"
                  type="password"
                  className="input mono"
                  placeholder="gw_live_..."
                  value={apiKey}
                  onChange={(e) => setApiKey(e.target.value)}
                  autoComplete="off"
                />
                <span className="panel-note">
                  Keys stay in browser memory only. Need one?{' '}
                  <button
                    type="button"
                    style={{
                      border: 0,
                      background: 'none',
                      padding: 0,
                      color: 'var(--accent)',
                      cursor: 'pointer',
                      textDecoration: 'underline',
                    }}
                    onClick={() => setView('tenants')}
                  >
                    Create a tenant
                  </button>
                  .
                </span>
              </div>

              <div className="field">
                <label className="field-label" htmlFor="promptInput">
                  Prompt
                </label>
                <textarea
                  id="promptInput"
                  className="textarea"
                  value={prompt}
                  onChange={(e) => setPrompt(e.target.value)}
                />
              </div>

              <div className="sample-prompts">
                <span className="field-label">Quick cache test prompts</span>
                {SAMPLE_PROMPTS.map((text) => (
                  <button
                    key={text}
                    type="button"
                    className="sample-btn"
                    onClick={() => setPrompt(text)}
                  >
                    {text}
                  </button>
                ))}
              </div>

              <button type="submit" className="btn btn-primary" disabled={chatLoading}>
                {chatLoading ? 'Sending...' : 'Send request'}
              </button>
            </form>
          </div>

          <div className="panel">
            <div className="panel-header">
              <h2 className="panel-title">Response</h2>
              {chatResult && (
                <span
                  className={`status-tag ${
                    chatResult.ok
                      ? statusClass(chatResult.data?.cacheStatus)
                      : 'blocked'
                  }`}
                >
                  HTTP {chatResult.status}
                  {chatResult.data?.cacheStatus
                    ? ` · ${statusLabel(chatResult.data.cacheStatus)}`
                    : ''}
                </span>
              )}
            </div>

            {chatError && <div className="banner">{chatError}</div>}

            {!chatResult && !chatError && (
              <div className="empty-state">
                Send a prompt twice—first normally, then slightly rephrased—to observe a semantic
                cache HIT and cost drop to $0.000000.
              </div>
            )}

            {chatResult && chatResult.ok && (
              <div className="inset">
                <p className="answer-text">{chatResult.data?.answer}</p>

                <div className="meta-grid">
                  <div>
                    <p className="meta-k">Provider</p>
                    <p className="meta-v">{chatResult.data?.providerUsed}</p>
                  </div>
                  <div>
                    <p className="meta-k">Model</p>
                    <p className="meta-v">{chatResult.data?.modelUsed}</p>
                  </div>
                  <div>
                    <p className="meta-k">Latency</p>
                    <p className="meta-v">{formatMs(chatResult.data?.latencyMs)}</p>
                  </div>
                  <div>
                    <p className="meta-k">Tokens</p>
                    <p className="meta-v">{chatResult.data?.tokensUsed ?? 0}</p>
                  </div>
                  <div>
                    <p className="meta-k">Cost</p>
                    <p className="meta-v">{formatUsd(chatResult.data?.costUsd)}</p>
                  </div>
                  <div>
                    <p className="meta-k">Similarity</p>
                    <p className="meta-v">
                      {chatResult.data?.cacheSimilarity != null
                        ? Number(chatResult.data.cacheSimilarity).toFixed(4)
                        : '—'}
                    </p>
                  </div>
                </div>
              </div>
            )}

            {chatResult && !chatResult.ok && (
              <div className="inset">
                <p className="answer-text mono" style={{ color: 'var(--danger)' }}>
                  {JSON.stringify(chatResult.data, null, 2)}
                </p>
              </div>
            )}
          </div>
        </section>
      )}

      {view === 'tenants' && (
        <section className="grid-split">
          <div className="panel">
            <div className="panel-header">
              <div>
                <h2 className="panel-title">Create tenant</h2>
                <p className="panel-note">Generates a SHA-256 hashed gw_live_ key</p>
              </div>
            </div>

            {tenantFormError && <div className="banner">{tenantFormError}</div>}

            <form onSubmit={handleCreateTenant}>
              <div className="field">
                <label className="field-label" htmlFor="tenantName">
                  Tenant name
                </label>
                <input
                  id="tenantName"
                  className="input"
                  placeholder="Demo Assistant"
                  value={tenantName}
                  onChange={(e) => setTenantName(e.target.value)}
                />
              </div>

              <div className="form-row-2">
                <div className="field">
                  <label className="field-label" htmlFor="rpmInput">
                    Rate limit (RPM)
                  </label>
                  <input
                    id="rpmInput"
                    type="number"
                    min="1"
                    className="input mono"
                    value={rpmLimit}
                    onChange={(e) => setRpmLimit(e.target.value)}
                  />
                </div>

                <div className="field">
                  <label className="field-label" htmlFor="budgetInput">
                    Monthly budget (USD)
                  </label>
                  <input
                    id="budgetInput"
                    type="number"
                    step="0.01"
                    min="0"
                    className="input mono"
                    value={monthlyBudgetUsd}
                    onChange={(e) => setMonthlyBudgetUsd(e.target.value)}
                  />
                </div>
              </div>

              <button type="submit" className="btn btn-primary" disabled={creatingTenant}>
                {creatingTenant ? 'Creating...' : 'Create tenant'}
              </button>
            </form>

            {newTenantKey?.apiKey && (
              <div className="key-reveal" role="status">
                <strong style={{ fontSize: 13 }}>
                  Save this API key now — it is shown once
                </strong>
                <div className="key-box">{newTenantKey.apiKey}</div>
                <div className="btn-row">
                  <button type="button" className="btn" onClick={handleCopyKey}>
                    {copiedKey ? 'Copied' : 'Copy key'}
                  </button>
                  <button
                    type="button"
                    className="btn btn-primary"
                    onClick={() => {
                      setApiKey(newTenantKey.apiKey);
                      setView('playground');
                    }}
                  >
                    Use in Playground
                  </button>
                </div>
              </div>
            )}
          </div>

          <div className="panel">
            <div className="panel-header">
              <div>
                <h2 className="panel-title">Registered tenants</h2>
                <p className="panel-note">Secret hashes are omitted from API responses</p>
              </div>
            </div>

            {tenants.length === 0 ? (
              <div className="empty-state">No tenants created yet.</div>
            ) : (
              <div className="table-wrap">
                <table className="data-table" style={{ minWidth: 520 }}>
                  <thead>
                    <tr>
                      <th>Name</th>
                      <th className="num">RPM</th>
                      <th className="num">Spend</th>
                      <th className="num">Budget</th>
                      <th className="num">Req / Hits</th>
                    </tr>
                  </thead>
                  <tbody>
                    {tenants.map((t) => (
                      <tr key={t.id}>
                        <td>
                          <div style={{ fontWeight: 500 }}>{t.name}</div>
                          <div className="mono" style={{ fontSize: 11, color: 'var(--ink-tertiary)' }}>
                            {t.id.slice(0, 8)}
                          </div>
                        </td>
                        <td className="num mono">{t.rpmLimit}</td>
                        <td className="num mono">{formatUsd(t.currentSpendUsd, 6)}</td>
                        <td className="num mono">{formatUsd(t.monthlyBudgetUsd, 4)}</td>
                        <td className="num mono">
                          {t.totalRequests} / {t.cacheHits}
                        </td>
                      </tr>
                    ))}
                  </tbody>
                </table>
              </div>
            )}
          </div>
        </section>
      )}
    </div>
  );
}