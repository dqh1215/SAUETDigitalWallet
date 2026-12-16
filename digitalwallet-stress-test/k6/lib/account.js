// Trạng thái + hành vi của MỘT account. Hỗ trợ:
//   - WORKLOAD=v1: 1 ví mặc định VND, hành vi và chuỗi RNG tương đương Pha 1
//   - WORKLOAD=v2: multi-wallet (VND/USD), createWallet, retryDuplicate (UC1),
//                  doubleSpend (UC2), retry 409 cùng key, và transient_mismatch recheck.

import { sleep } from 'k6';
import { newIdempotencyKey } from './idempotency.js';

const MIN_GAP_SEC = 0.001;
const MAX_GAP_FACTOR = 10;   // clamp outlier của exponential ở 10×mean

export class Account {
  constructor({ seq, data, api, mdp, monitor, rng, cfg, workload = 'v1', sleepFn = sleep }) {
    this.seq = seq;
    this.data = data;
    this.api = api;
    this.mdp = mdp;
    this.monitor = monitor;
    this.rng = rng;
    this.cfg = cfg;
    this.workload = workload;
    this.sleepFn = sleepFn;

    // Identity
    this.username = data.username(seq);
    this.password = data.password();
    this.email = data.email(seq);
    this.fullName = data.fullName(seq);

    // Ràng buộc hữu hạn
    this.K = data.drawK(cfg.mdp.linkedBanks.kMin, cfg.mdp.linkedBanks.kMax);
    this.banksAvailableCount = this.K;
    this.linkedBanks = [];         // ví mặc định VND (tương thích v1)

    // Auth
    this.token = null;
    this.tokenExpiresAt = 0;

    // Wallet mặc định (tương thích v1)
    this.walletId = null;
    this.walletNumber = null;
    this.knownBalance = 0;
    this.balanceSynced = false;

    // Multi-wallet (v2): danh sách ví của user
    this.wallets = [];             // [{ id, walletNumber, currency, isDefault, knownBalance, balanceSynced, linkedBanks, mustTopUp }]

    // MDP state
    this.currentZone = 'auth';
    this._currentState = 'auth';
    this.mustTopUp = false;
    this.isDead = false;

    // Lifecycle & timing
    this._registered = false;
    this.lastRttSec = 0;
  }

  // ── Lifecycle ────────────────────────────────────────────────────────────

  hasToken() { return this.token !== null; }
  isTokenExpired() { return this.token !== null && Date.now() >= this.tokenExpiresAt; }
  isAlive() { return !this.isDead; }

  register() {
    if (this._registered) throw new Error('register called twice');
    const res = this.api.register({
      username: this.username, password: this.password,
      fullName: this.fullName, email: this.email,
    }, this._currentState);
    this._updateRtt(res);
    if (res.status === 201) this._registered = true;
    return res;
  }

  login() {
    const res = this.api.login({ username: this.username, password: this.password }, this._currentState);
    this._updateRtt(res);
    if (res.status === 200 && res.body?.data?.accessToken) {
      this.token = res.body.data.accessToken;
      const muMs = this.cfg.profile.tokenTimeout.muSec * 1000;
      const j = this.cfg.mdp.tokenTimeoutJitter;
      const T = this.rng.normalClipped(muMs, muMs * j / 3, muMs * (1 - j), muMs * (1 + j));
      this.tokenExpiresAt = Date.now() + T;
    }
    return res;
  }

  logout() {
    this.token = null;
    this.tokenExpiresAt = 0;
  }

  // ── Multi-wallet helpers ─────────────────────────────────────────────────

  _ensureWalletEntry(data) {
    const isDefault = data.isDefault !== false;
    let w = this.wallets.find((x) => x.id === data.id);
    if (!w && isDefault) {
      w = this.wallets.find((x) => x.isDefault);
    }
    if (!w) {
      if (isDefault) {
        w = {
          id: data.id,
          walletNumber: data.walletNumber,
          currency: data.currency || 'VND',
          isDefault: true,
          knownBalance: this.knownBalance,
          balanceSynced: this.balanceSynced,
          linkedBanks: this.linkedBanks,
          mustTopUp: this.mustTopUp,
        };
        this.wallets.unshift(w);
      } else {
        w = {
          id: data.id,
          walletNumber: data.walletNumber,
          currency: data.currency || 'USD',
          isDefault: false,
          knownBalance: data.balance ?? 0,
          balanceSynced: true,
          linkedBanks: [],
          mustTopUp: false,
        };
        this.wallets.push(w);
      }
    } else {
      w.id = data.id;
      w.walletNumber = data.walletNumber;
      if (data.currency) w.currency = data.currency;
    }
    return w;
  }

  _defaultWallet() {
    return this.wallets.find((w) => w.isDefault) || null;
  }

  _syncLegacyFieldsFromDefault() {
    const def = this._defaultWallet();
    if (!def) return;
    this.walletId = def.id;
    this.walletNumber = def.walletNumber;
    this.knownBalance = def.knownBalance;
    this.balanceSynced = def.balanceSynced;
    this.mustTopUp = def.mustTopUp;
  }

  _activeWallet() {
    if (this.workload !== 'v2' || this.wallets.length <= 1) {
      return this._defaultWallet();
    }
    const candidates = this.wallets.filter((w) => w.linkedBanks.length > 0);
    if (candidates.length === 0) return this._defaultWallet();
    return this.rng.pickOne(candidates);
  }

  _nextIdemKey() {
    return this.workload === 'v2' ? this.data.uuid() : newIdempotencyKey();
  }

  _withConflictRetry(sendWithKey, idempotencyKey) {
    let res = sendWithKey(idempotencyKey);
    if (this.workload !== 'v2' || !res || res.status !== 409) {
      return res;
    }
    const maxAttempts = this.cfg.mdp.v2.conflictRetryMaxAttempts;
    const delaySec = this.cfg.mdp.v2.conflictRetryDelayMs / 1000;
    for (let attempt = 1; attempt < maxAttempts; attempt++) {
      this.sleepFn(delaySec);
      res = sendWithKey(idempotencyKey);
      this._updateRtt(res);
      if (!res || res.status !== 409) break;
    }
    return res;
  }

  // ── Confirmation ─────────────────────────────────────────────────────────

  getWallet(targetWallet = null) {
    const w = targetWallet;
    const res = w && w.id && !w.isDefault
      ? this.api.getWalletById(this.token, w.id, this._currentState)
      : this.api.getWallet(this.token, this._currentState);
    this._updateRtt(res);

    if (res.status === 401) { this.logout(); return res; }

    if (res.status === 200 && res.body && res.body.data) {
      const d = res.body.data;
      if (this.walletId === null && (d.isDefault !== false)) {
        this.walletId = d.id;
        this.walletNumber = d.walletNumber;
      }
      const entry = this._ensureWalletEntry(d);
      this._applyInvariantCheck(entry, d.balance);
      this._syncLegacyFieldsFromDefault();
    }
    return res;
  }

  getLinkedBanks() {
    const w = this._activeWallet();
    const walletParam = (this.workload === 'v2' && w && !w.isDefault) ? w.id : null;
    const res = this.api.getLinkedBanks(this.token, walletParam, this._currentState);
    this._updateRtt(res);
    if (res.status === 401) this.logout();
    if (res.status === 200 && Array.isArray(res.body?.data)) {
      const mapped = res.body.data.map((b) => ({
        id: b.id,
        bankCode: b.bankCode,
        bankName: b.bankName,
        accountNumberMasked: b.accountNumberMasked,
        holderName: b.holderName,
      }));
      if (w) {
        w.linkedBanks = mapped;
        if (w.isDefault) this.linkedBanks = mapped;
      } else {
        this.linkedBanks = mapped;
      }
    }
    return res;
  }

  getHistory() {
    const w = this._activeWallet();
    const walletParam = (this.workload === 'v2' && w && !w.isDefault) ? w.id : null;
    const res = this.api.getTransactions(this.token, walletParam, this._currentState);
    this._updateRtt(res);
    if (res.status === 401) this.logout();
    return res;
  }

  // ── Transaction ──────────────────────────────────────────────────────────

  linkBank(targetWallet = null) {
    if (this.banksAvailableCount <= 0) return null;
    const w = targetWallet || this._defaultWallet();
    const walletParam = (this.workload === 'v2' && w && !w.isDefault) ? w.id : null;
    const kIndex = this.K - this.banksAvailableCount;
    const info = this.data.bankInfo(this.seq, kIndex);
    const res = this.api.linkBank(this.token, info, walletParam, this._currentState);
    this._updateRtt(res);

    if (res.status === 401) { this.logout(); return res; }
    if (res.status === 201 && res.body && res.body.data) {
      const item = { id: res.body.data.id, ...info };
      if (w) {
        w.linkedBanks.push(item);
        if (w.isDefault && w.linkedBanks !== this.linkedBanks) this.linkedBanks.push(item);
      } else {
        this.linkedBanks.push(item);
      }
      this.banksAvailableCount -= 1;
    }
    return res;
  }

  createWallet() {
    if (this.wallets.length >= this.cfg.mdp.wallets.maxWallets) return null;
    if (!this._defaultWallet()) {
      const gw = this.getWallet(null);
      if (!gw || gw.status !== 200 || !this._defaultWallet()) return gw;
    }
    const currency = (this.cfg.mdp.wallets.secondaryCurrencies || ['USD'])[0] || 'USD';
    if (this.wallets.some((w) => w.currency === currency)) return null;
    const res = this.api.createWallet(this.token, currency, [201, 409], this._currentState);
    this._updateRtt(res);
    if (res.status === 401) { this.logout(); return res; }
    if (res.status === 201 && res.body && res.body.data) {
      const d = res.body.data;
      const entry = {
        id: d.id,
        walletNumber: d.walletNumber,
        currency: d.currency || currency,
        isDefault: Boolean(d.isDefault),
        knownBalance: d.balance ?? 0,
        balanceSynced: true,
        linkedBanks: [],
        mustTopUp: false,
      };
      this.wallets.push(entry);
      if (this.banksAvailableCount > 0) {
        this.linkBank(entry);
      }
    }
    return res;
  }

  topUp(amount, targetWallet = null) {
    const w = targetWallet || this._defaultWallet();
    const banks = w ? w.linkedBanks : this.linkedBanks;
    if (!banks || banks.length === 0) return null;
    const amt = amount ?? this._randomAmount();
    const bank = banks[0];
    const walletParam = (this.workload === 'v2' && w && !w.isDefault) ? w.id : null;
    const key = this._nextIdemKey();
    const expected = this.workload === 'v2' ? [200, 409] : [200];

    const res = this._withConflictRetry(
      (k) => this.api.topUp(this.token, {
        linkedBankAccountId: bank.id, amount: amt, description: `topup_${this.seq}`,
      }, expected, this._currentState, k, walletParam),
      key,
    );
    this._updateRtt(res);
    if (res.status === 401) { this.logout(); return res; }
    if (res.status === 200) {
      if (w) {
        w.knownBalance += amt;
        w.mustTopUp = false;
        this._syncLegacyFieldsFromDefault();
      } else {
        this.knownBalance += amt;
        this.mustTopUp = false;
      }
    }
    return res;
  }

  transfer(receivingWalletNumbers, amount) {
    // Trong v2, receivingWalletNumbers là các ví VND mặc định nên giữ transfer trên ví VND để cùng currency.
    const w = this._defaultWallet();
    const banks = w ? w.linkedBanks : this.linkedBanks;
    const d = this._decideAmount(amount, w);
    if (d.replaceWithTopUp) {
      if (w) w.mustTopUp = true;
      this.mustTopUp = true;
      if (!banks || banks.length === 0) return null;
      return this.topUp(undefined, w);
    }
    const target = this.rng.pickOne(receivingWalletNumbers);
    const expected = this.workload === 'v2'
      ? (d.isOverdraw ? [400, 409] : [200, 409])
      : (d.isOverdraw ? [400] : [200]);
    const key = this._nextIdemKey();

    const res = this._withConflictRetry(
      (k) => this.api.transfer(this.token, {
        targetWalletNumber: target, amount: d.amt, description: `transfer_${this.seq}`,
      }, expected, this._currentState, k, null),
      key,
    );
    this._updateRtt(res);
    if (res.status === 401) { this.logout(); return res; }
    if (res.status === 200) {
      if (w) {
        w.knownBalance -= d.amt;
        this._syncLegacyFieldsFromDefault();
      } else {
        this.knownBalance -= d.amt;
      }
    } else if (res.status === 400 && d.isOverdraw) {
      if (w) w.mustTopUp = true;
      this.mustTopUp = true;
    }
    return res;
  }

  withdraw(amount) {
    const w = this._activeWallet();
    const banks = w ? w.linkedBanks : this.linkedBanks;
    if (!banks || banks.length === 0) return null;
    const d = this._decideAmount(amount, w);
    if (d.replaceWithTopUp) {
      if (w) w.mustTopUp = true;
      this.mustTopUp = true;
      return this.topUp(undefined, w);
    }
    const bank = banks[0];
    const walletParam = (this.workload === 'v2' && w && !w.isDefault) ? w.id : null;
    const expected = this.workload === 'v2'
      ? (d.isOverdraw ? [400, 409] : [200, 409])
      : (d.isOverdraw ? [400] : [200]);
    const key = this._nextIdemKey();

    const res = this._withConflictRetry(
      (k) => this.api.withdraw(this.token, {
        linkedBankAccountId: bank.id, amount: d.amt, description: `withdraw_${this.seq}`,
      }, expected, this._currentState, k, walletParam),
      key,
    );
    this._updateRtt(res);
    if (res.status === 401) { this.logout(); return res; }
    if (res.status === 200) {
      if (w) {
        w.knownBalance -= d.amt;
        this._syncLegacyFieldsFromDefault();
      } else {
        this.knownBalance -= d.amt;
      }
    } else if (res.status === 400 && d.isOverdraw) {
      if (w) w.mustTopUp = true;
      this.mustTopUp = true;
    }
    return res;
  }

  /** UC1 (V2): gửi lại đúng cùng Idempotency-Key + cùng body và xác minh chỉ thực thi 1 lần. */
  retryDuplicate() {
    const w = this._activeWallet() || this._defaultWallet();
    const banks = w ? w.linkedBanks : this.linkedBanks;
    if (!banks || banks.length === 0) return null;

    if (!w || !w.balanceSynced) {
      const gw = this.getWallet(w);
      if (!gw || gw.status !== 200) return gw;
    }
    const targetWallet = w || this._defaultWallet();
    if (!targetWallet || !targetWallet.linkedBanks || targetWallet.linkedBanks.length === 0) return null;
    const walletParam = !targetWallet.isDefault ? targetWallet.id : null;
    const bank = targetWallet.linkedBanks[0];
    const amt = this.cfg.mdp.money.minAmount;
    const isTopup = targetWallet.knownBalance < amt;
    const balanceBefore = targetWallet.knownBalance;
    const key = this._nextIdemKey();
    const payload = {
      linkedBankAccountId: bank.id,
      amount: amt,
      description: `uc1_${this.seq}`,
    };

    const send = (k) => (isTopup
      ? this.api.topUp(this.token, payload, [200, 409], this._currentState, k, walletParam)
      : this.api.withdraw(this.token, payload, [200, 409], this._currentState, k, walletParam));

    const res1 = this._withConflictRetry(send, key);
    this._updateRtt(res1);
    if (res1.status === 401) { this.logout(); return res1; }
    if (res1.status !== 200) return res1;

    const ref1 = res1.body?.data?.referenceCode;
    const expectedBalance = isTopup ? balanceBefore + amt : balanceBefore - amt;
    targetWallet.knownBalance = expectedBalance;
    this._syncLegacyFieldsFromDefault();

    // Lần 2: gửi lại đúng key + body cũ → phải replay đúng referenceCode và Idempotent-Replayed: true
    const res2 = this._withConflictRetry(send, key);
    this._updateRtt(res2);
    if (res2.status === 401) { this.logout(); return res2; }
    if (res2.status === 200) {
      const ref2 = res2.body?.data?.referenceCode;
      if (ref1 && ref2 && ref1 !== ref2) {
        this.monitor.recordDuplicateCharged({
          accountSeq: this.seq,
          username: this.username,
          walletId: targetWallet.id,
          amount: amt,
          before: balanceBefore,
          after: expectedBalance,
          ref1,
          ref2,
        });
        this.isDead = true;
        return res2;
      }
    }

    // Kiểm chứng lại số dư trên server đúng như mong đợi (chỉ đổi 1 lần)
    const verifyRes = targetWallet.isDefault
      ? this.api.getWallet(this.token, this._currentState)
      : this.api.getWalletById(this.token, targetWallet.id, this._currentState);
    if (verifyRes.status === 200 && verifyRes.body?.data) {
      const serverBal = verifyRes.body.data.balance;
      if (serverBal !== expectedBalance) {
        this.monitor.recordDuplicateCharged({
          accountSeq: this.seq,
          username: this.username,
          walletId: targetWallet.id,
          amount: amt,
          before: balanceBefore,
          after: serverBal,
          ref1,
          ref2: res2.body?.data?.referenceCode,
        });
        this.isDead = true;
      }
    }
    return res2;
  }

  /** UC2 (V2): gửi đồng thời 2 lệnh chi A, B với A<=N, B<=N và A+B>N bằng 2 key khác nhau. */
  doubleSpend(receivingWalletNumbers) {
    const w = this._defaultWallet();
    const banks = w ? w.linkedBanks : this.linkedBanks;
    if (!banks || banks.length === 0) return null;

    if (!w || !w.balanceSynced) {
      const gw = this.getWallet(w);
      if (!gw || gw.status !== 200) return gw;
    }
    const targetWallet = w || this._defaultWallet();
    if (!targetWallet || !targetWallet.linkedBanks || targetWallet.linkedBanks.length === 0) return null;
    const minNeeded = this.cfg.mdp.money.minAmount * 2;
    if (targetWallet.knownBalance < minNeeded) {
      const topupRes = this.topUp(minNeeded, targetWallet);
      if (!topupRes || topupRes.status !== 200) return topupRes;
    }

    const N = targetWallet.knownBalance;
    const amtA = Math.max(1, Math.floor(N * 0.6));
    const amtB = Math.max(1, Math.floor(N * 0.6));
    const keyA = this._nextIdemKey();
    const keyB = this._nextIdemKey();

    const useTransfer = Array.isArray(receivingWalletNumbers) && receivingWalletNumbers.length > 0;
    const bankId = targetWallet.linkedBanks[0].id;
    const path = useTransfer ? '/api/v1/transactions/transfer' : '/api/v1/transactions/withdraw';
    const requestName = useTransfer ? 'transfer' : 'withdraw';
    const targetA = useTransfer ? this.rng.pickOne(receivingWalletNumbers) : null;
    const targetB = useTransfer ? this.rng.pickOne(receivingWalletNumbers) : null;

    const bodyA = useTransfer
      ? { targetWalletNumber: targetA, amount: amtA, description: `uc2_a_${this.seq}` }
      : { linkedBankAccountId: bankId, amount: amtA, description: `uc2_a_${this.seq}` };
    const bodyB = useTransfer
      ? { targetWalletNumber: targetB, amount: amtB, description: `uc2_b_${this.seq}` }
      : { linkedBankAccountId: bankId, amount: amtB, description: `uc2_b_${this.seq}` };

    const results = this.api.batchMoneyRequests([
      {
        method: 'POST', path, requestName, token: this.token, body: bodyA,
        expected: [200, 400, 409], state: this._currentState, idempotencyKey: keyA,
      },
      {
        method: 'POST', path, requestName, token: this.token, body: bodyB,
        expected: [200, 400, 409], state: this._currentState, idempotencyKey: keyB,
      },
    ]);

    const resolved = results.map((r, idx) => {
      if (r.status !== 409) return r;
      const body = idx === 0 ? bodyA : bodyB;
      const key = idx === 0 ? keyA : keyB;
      return this._withConflictRetry(
        (k) => (useTransfer
          ? this.api.transfer(this.token, body, [200, 400, 409], this._currentState, k, null)
          : this.api.withdraw(this.token, body, [200, 400, 409], this._currentState, k, null)),
        key,
      );
    });

    if (resolved.some((r) => r.status === 401)) {
      this.logout();
      return resolved[0];
    }

    const okA = resolved[0].status === 200;
    const okB = resolved[1].status === 200;
    if (okA && okB) {
      this.monitor.recordDoubleSpend({
        accountSeq: this.seq,
        username: this.username,
        walletId: targetWallet.id,
        balanceBefore: N,
        amountA: amtA,
        amountB: amtB,
      });
      this.isDead = true;
      return resolved[0];
    }

    if (okA) targetWallet.knownBalance -= amtA;
    if (okB) targetWallet.knownBalance -= amtB;
    this._syncLegacyFieldsFromDefault();
    return resolved[0];
  }

  _decideAmount(explicit, walletEntry = null) {
    const bal = walletEntry ? walletEntry.knownBalance : this.knownBalance;
    if (explicit !== undefined) {
      return { amt: explicit, isOverdraw: explicit > bal };
    }
    const m = this.cfg.mdp.money;
    const deliberate = this.rng.bernoulli(this.cfg.mdp.insufficientProb);

    if (deliberate) {
      const extra = this.rng.int(1, m.overflowExtra);
      return { amt: bal + extra, isOverdraw: true };
    }

    if (bal < m.minAmount) {
      return { replaceWithTopUp: true };
    }

    const maxValid = Math.min(m.maxAmount, bal);
    const amt = this.rng.int(m.minAmount, maxValid);
    return { amt, isOverdraw: false };
  }

  // ── Smoke probe: 3 định dạng exception ───────────────────────────────────

  probeExceptionFormats() {
    this.api.probeRegisterInvalid();
    this.api.probeMissingAuth();
    this.api.probeNotFound(this.token);
  }

  // ── Gap cho main.js ──────────────────────────────────────────────────────

  nextGapSec(elapsedSec) {
    const stage = this.cfg.profile.stageAt(elapsedSec);
    const mean = stage.accounts / stage.targetRps;
    const g = this.rng.exponential(mean);
    return Math.max(MIN_GAP_SEC, Math.min(g, MAX_GAP_FACTOR * mean));
  }

  sleepGap(elapsedSec, sleepFn) {
    const gap = this.nextGapSec(elapsedSec);
    const adjusted = Math.max(MIN_GAP_SEC, gap - this.lastRttSec);
    sleepFn(adjusted);
    return adjusted;
  }

  // ── Nội bộ ───────────────────────────────────────────────────────────────

  _updateRtt(res) {
    if (res && res.durationMs !== null && res.durationMs !== undefined) {
      this.lastRttSec = res.durationMs / 1000;
    }
  }

  _randomAmount() {
    return this.rng.int(this.cfg.mdp.money.minAmount, this.cfg.mdp.money.maxAmount);
  }

  _applyInvariantCheck(walletEntry, serverBalance) {
    if (!walletEntry.balanceSynced) {
      walletEntry.knownBalance = serverBalance;
      walletEntry.balanceSynced = true;
      return;
    }
    if (walletEntry.knownBalance === serverBalance) {
      walletEntry.knownBalance = serverBalance;
      return;
    }

    // V2: chỉ phân loại transient_mismatch khi recheck sau 500ms tối đa 2 lần thấy hội tụ;
    // nếu vẫn lệch thì ghi nhận invariant_violation thật (không che lỗi).
    if (this.workload === 'v2') {
      const maxRechecks = this.cfg.mdp.v2.transientRecheckMaxAttempts;
      const delaySec = this.cfg.mdp.v2.transientRecheckDelayMs / 1000;
      for (let i = 1; i <= maxRechecks; i++) {
        this.sleepFn(delaySec);
        const r = walletEntry.isDefault
          ? this.api.getWallet(this.token, this._currentState)
          : this.api.getWalletById(this.token, walletEntry.id, this._currentState);
        if (r.status === 200 && r.body?.data && r.body.data.balance === walletEntry.knownBalance) {
          this.monitor.recordTransientMismatch({
            accountSeq: this.seq,
            username: this.username,
            walletId: walletEntry.id,
            attempts: i,
            client: walletEntry.knownBalance,
            server: serverBalance,
          });
          return;
        }
      }
    }

    this.monitor.recordInvariantViolation({
      accountSeq: this.seq,
      username: this.username,
      walletId: walletEntry.id,
      field: 'balance',
      client: walletEntry.knownBalance,
      server: serverBalance,
    });
    this.isDead = true;
  }
}
