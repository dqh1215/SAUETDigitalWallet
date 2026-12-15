// Metrics phát ra cho cả V1 và V2:
//   - request_outcome       (Counter) : mỗi request 1 sample; tags gọn, có label + state + detail + duration_ms
//   - invariant_violation   (Counter) : mỗi vi phạm số dư thực 1 sample
//   - unexpected_failure    (Rate)    : dùng cho threshold abort
//   - req_duration_ms       (Trend)   : latency (p50/p95/p99)
//   - conflict_409          (Counter) : số lần nhận 409 Conflict
//   - transient_mismatch    (Counter) : lệch tạm thời đã hội tụ sau recheck (không che lỗi)
//   - duplicate_charged     (Counter) : lỗi UC1 (cùng Idempotency-Key trừ/cộng 2 lần)
//   - double_spend          (Counter) : lỗi UC2 (hai lệnh đồng thời vượt số dư đều thành công)

import { Counter, Rate, Trend } from 'k6/metrics';

export class Monitor {
  constructor(cfg) {
    this.requestOutcome     = new Counter('request_outcome');
    this.invariantViolation = new Counter('invariant_violation');
    this.reqDurationMs      = new Trend('req_duration_ms', true);
    this.conflict409        = new Counter('conflict_409');
    this.transientMismatch  = new Counter('transient_mismatch');
    this.duplicateCharged   = new Counter('duplicate_charged');
    this.doubleSpend        = new Counter('double_spend');

    const sc = cfg.profile.stopConditions;
    const rateOpts = sc ? {
      thresholds: {
        [sc.threshold]: { abortOnFail: true, delayAbortEval: sc.delayAbortEval },
      },
    } : {};
    this.unexpectedFailure = new Rate('unexpected_failure', rateOpts);
  }

  classify(expected, actual, error) {
    if (error) return 'failure';
    if (actual === null || actual === undefined) return 'failure';
    return expected.indexOf(actual) >= 0 ? 'success' : 'failure';
  }

  recordRequest({ request, state, expected, actual, error, detail, durationMs }) {
    const label = this.classify(expected, actual, error);
    const encDetail = detail ? encodeURIComponent(detail.slice(0, 300)) : '';
    const durStr = (durationMs !== null && durationMs !== undefined) ? durationMs.toFixed(2) : '';
    this.requestOutcome.add(1, {
      request,
      state:       state || '',
      expected:    expected.join('|'),
      actual:      (actual === null || actual === undefined) ? 'error' : String(actual),
      label,
      detail:      encDetail,
      duration_ms: durStr,
    });
    if (durationMs !== null && durationMs !== undefined) {
      this.reqDurationMs.add(durationMs, { request });
    }
    if (actual === 409) {
      this.conflict409.add(1, { request, state: state || '' });
    }
    this.unexpectedFailure.add(label === 'failure' ? 1 : 0);
    return label;
  }

  recordInvariantViolation({ accountSeq, username, walletId, field, client, server }) {
    const detail = encodeURIComponent(`client=${client} server=${server}`);
    this.invariantViolation.add(1, {
      account:   String(accountSeq),
      username,
      wallet_id: String(walletId),
      field,
      state:     'confirmation',
      request:   'balance_check',
      expected:  'match',
      actual:    'mismatch',
      label:     'violation',
      detail,
    });
  }

  recordTransientMismatch({ accountSeq, username, walletId, attempts, client, server }) {
    const detail = encodeURIComponent(`attempts=${attempts} client=${client} server=${server}`);
    this.transientMismatch.add(1, {
      account:   String(accountSeq),
      username,
      wallet_id: String(walletId),
      detail,
    });
  }

  recordDuplicateCharged({ accountSeq, username, walletId, amount, before, after, ref1, ref2 }) {
    const detail = encodeURIComponent(`amt=${amount} before=${before} after=${after} ref1=${ref1} ref2=${ref2}`);
    this.duplicateCharged.add(1, {
      account:   String(accountSeq),
      username,
      wallet_id: String(walletId),
      detail,
    });
    this.recordInvariantViolation({
      accountSeq,
      username,
      walletId,
      field: 'duplicate_charged',
      client: `${before} (once)`,
      server: `${after} (ref1=${ref1},ref2=${ref2})`,
    });
  }

  recordDoubleSpend({ accountSeq, username, walletId, balanceBefore, amountA, amountB }) {
    const detail = encodeURIComponent(`balance=${balanceBefore} A=${amountA} B=${amountB}`);
    this.doubleSpend.add(1, {
      account:   String(accountSeq),
      username,
      wallet_id: String(walletId),
      detail,
    });
    this.recordInvariantViolation({
      accountSeq,
      username,
      walletId,
      field: 'double_spend',
      client: `max_1_of_${amountA}_${amountB}_on_${balanceBefore}`,
      server: 'both_succeeded',
    });
  }
}
