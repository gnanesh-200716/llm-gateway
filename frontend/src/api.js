export const API_BASE = import.meta.env.VITE_API_BASE ?? 'http://localhost:8080';

async function readJson(response) {
  const text = await response.text();
  if (!text) return null;
  try {
    return JSON.parse(text);
  } catch {
    return { error: text };
  }
}

export async function fetchSummary() {
  const res = await fetch(`${API_BASE}/admin/analytics/summary`);
  if (!res.ok) throw new Error(`Summary request failed (${res.status})`);
  return readJson(res);
}

export async function fetchTenants() {
  const res = await fetch(`${API_BASE}/admin/analytics/tenants`);
  if (!res.ok) throw new Error(`Tenants request failed (${res.status})`);
  return readJson(res);
}

export async function fetchLogs(limit = 30) {
  const res = await fetch(`${API_BASE}/admin/analytics/logs?limit=${limit}`);
  if (!res.ok) throw new Error(`Logs request failed (${res.status})`);
  return readJson(res);
}

export async function createTenant(payload) {
  const res = await fetch(`${API_BASE}/admin/tenants`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(payload),
  });
  const data = await readJson(res);
  if (!res.ok) {
    throw new Error(data?.error ?? `Failed to create tenant (${res.status})`);
  }
  return data;
}

export async function sendChat(apiKey, prompt) {
  const res = await fetch(`${API_BASE}/v1/chat`, {
    method: 'POST',
    headers: {
      'Content-Type': 'application/json',
      'X-API-Key': apiKey.trim(),
    },
    body: JSON.stringify({ prompt }),
  });
  const data = await readJson(res);
  return { ok: res.ok, status: res.status, data };
}