// k6/lib/api.js
//
// 1 hàm / endpoint. Tự ghi Monitor. KHÔNG tự đánh giá đúng/sai ở tầng logic
// (chỉ ghi nhận outcome); tầng Account quyết định state tiếp theo.

import http from 'k6/http';
import { check } from 'k6';
import { newIdempotencyKey } from './idempotency.js';

function getHeader(headers, name) {
  if (!headers) return undefined;
  if (name in headers) return headers[name];
  const lower = name.toLowerCase();
  for (const key of Object.keys(headers)) {
    if (key.toLowerCase() === lower) return headers[key];
  }
  return undefined;
}

function withWallet(path, walletId) {
  if (walletId === null || walletId === undefined) return path;
  const sep = path.includes('?') ? '&' : '?';
  return `${path}${sep}walletId=${encodeURIComponent(String(walletId))}`;
}

export class ApiClient {
  constructor(baseUrl, monitor) {
    this.baseUrl = baseUrl;
    this.monitor = monitor;
  }

  _processResponse(res, error, { requestName, expected, state, idempotencyKey }) {
    const actual = res ? res.status : null;

    let parsedBody = null;
    if (res && res.body) {
      try { parsedBody = JSON.parse(res.body); } catch (_) { parsedBody = res.body; }
    }

    let detail = '';
    const expectedIncludes = (v) => v !== null && v !== undefined && expected.indexOf(v) >= 0;
    const isFailure = error || !expectedIncludes(actual);
    if (isFailure) {
      if (error) {
        detail = error;
      } else if (parsedBody !== null) {
        detail = typeof parsedBody === 'string' ? parsedBody : JSON.stringify(parsedBody);
      }
    }

    const durationMs = res && res.timings ? res.timings.duration : null;
    this.monitor.recordRequest({
      request: requestName, state, expected, actual, error, detail, durationMs,
    });

    const resForCheck = res ?? { status: 0 };
    check(resForCheck, {
      [`${requestName}_status`]: (r) => expected.indexOf(r.status) >= 0,
    });

    return {
      status: actual,
      body: parsedBody,
      replayed: String(getHeader(res && res.headers, 'Idempotent-Replayed') || '').toLowerCase() === 'true',
      durationMs,
      error,
      idempotencyKey,
    };
  }

  _request(method, path, { token, body, requestName, expected, state, idempotencyKey }) {
    const url = `${this.baseUrl}${path}`;
    const headers = { 'Content-Type': 'application/json' };
    if (token) headers['Authorization'] = `Bearer ${token}`;
    if (idempotencyKey) headers['Idempotency-Key'] = idempotencyKey;

    let res = null, error = null;
    try {
      res = http.request(method, url, body ? JSON.stringify(body) : null, { headers });
    } catch (e) {
      error = e && e.message ? e.message : String(e);
    }

    return this._processResponse(res, error, { requestName, expected, state, idempotencyKey });
  }

  /** Gửi đồng thời nhiều request (dùng cho kịch bản doubleSpend UC2). */
  batchMoneyRequests(specs) {
    const reqs = specs.map((s) => {
      const headers = { 'Content-Type': 'application/json' };
      if (s.token) headers['Authorization'] = `Bearer ${s.token}`;
      if (s.idempotencyKey) headers['Idempotency-Key'] = s.idempotencyKey;
      return {
        method: s.method || 'POST',
        url: `${this.baseUrl}${withWallet(s.path, s.walletId)}`,
        body: s.body ? JSON.stringify(s.body) : null,
        params: { headers },
      };
    });

    const responses = http.batch(reqs);
    return specs.map((s, idx) => {
      const res = responses[idx];
      const err = (!res || res.status === 0) ? (res && res.error ? res.error : 'batch network error') : null;
      return this._processResponse(res, err, {
        requestName: s.requestName,
        expected: s.expected,
        state: s.state,
        idempotencyKey: s.idempotencyKey,
      });
    });
  }

  // ── Auth ─────────────────────────────────────────────────────────────────

  register(payload, state = undefined) {
    return this._request('POST', '/api/v1/auth/register',
      { requestName: 'register', expected: [201], body: payload, state });
  }

  login(payload, state = undefined) {
    return this._request('POST', '/api/v1/auth/login',
      { requestName: 'login', expected: [200], body: payload, state });
  }

  // ── Wallets ──────────────────────────────────────────────────────────────

  getWallet(token, state = undefined) {
    return this._request('GET', '/api/v1/wallets/me',
      { requestName: 'viewBalance', expected: [200], token, state });
  }

  listWallets(token, state = undefined) {
    return this._request('GET', '/api/v1/wallets',
      { requestName: 'listWallets', expected: [200], token, state });
  }

  createWallet(token, currency = 'USD', expected = [201], state = undefined) {
    return this._request('POST', '/api/v1/wallets',
      { requestName: 'createWallet', expected, token, body: { currency }, state });
  }

  getWalletById(token, walletId, state = undefined) {
    return this._request('GET', `/api/v1/wallets/${walletId}`,
      { requestName: 'viewBalance', expected: [200], token, state });
  }

  // ── Linked Banks & History ───────────────────────────────────────────────

  getLinkedBanks(token, walletId = null, state = undefined) {
    return this._request('GET', withWallet('/api/v1/linked-banks', walletId),
      { requestName: 'viewAccounts', expected: [200], token, state });
  }

  getTransactions(token, walletId = null, state = undefined) {
    return this._request('GET', withWallet('/api/v1/transactions', walletId),
      { requestName: 'viewHistory', expected: [200], token, state });
  }

  linkBank(token, payload, walletId = null, state = undefined) {
    return this._request('POST', withWallet('/api/v1/linked-banks', walletId),
      { requestName: 'linkBank', expected: [201], token, body: payload, state });
  }

  // ── Money Movements (Idempotency-Key required) ───────────────────────────

  topUp(token, payload, expected = [200], state = undefined, idempotencyKey = newIdempotencyKey(), walletId = null) {
    return this._request('POST', withWallet('/api/v1/transactions/topup', walletId),
      { requestName: 'topUp', expected, token, body: payload, state, idempotencyKey });
  }

  transfer(token, payload, expected = [200], state = undefined, idempotencyKey = newIdempotencyKey(), walletId = null) {
    return this._request('POST', withWallet('/api/v1/transactions/transfer', walletId),
      { requestName: 'transfer', expected, token, body: payload, state, idempotencyKey });
  }

  withdraw(token, payload, expected = [200], state = undefined, idempotencyKey = newIdempotencyKey(), walletId = null) {
    return this._request('POST', withWallet('/api/v1/transactions/withdraw', walletId),
      { requestName: 'withdraw', expected, token, body: payload, state, idempotencyKey });
  }

  unlinkBank(token, id, walletId = null, state = undefined) {
    return this._request('DELETE', withWallet(`/api/v1/linked-banks/${id}`, walletId),
      { requestName: 'unlinkBank', expected: [200], token, state });
  }

  // ── Smoke Probes ─────────────────────────────────────────────────────────

  probeRegisterInvalid() {
    return this._request('POST', '/api/v1/auth/register', {
      requestName: 'probe_register_400',
      expected: [400],
      body: { username: 'probe', password: '123', fullName: 'probe', email: 'bad' },
    });
  }
  probeMissingAuth() {
    return this._request('GET', '/api/v1/wallets/me', {
      requestName: 'probe_wallet_401',
      expected: [401],
    });
  }
  probeNotFound(token) {
    return this._request('DELETE', '/api/v1/linked-banks/2147483647', {
      requestName: 'probe_unlink_404',
      expected: [404],
      token,
    });
  }
}
