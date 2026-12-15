#!/usr/bin/env python3
"""Parse k6_raw.csv → request_log.csv (cho vẽ) + summary.json (tổng hợp V1/V2).

request_log.csv cột:
  time_sec, state, request, expected, actual, label, duration_ms, detail
  - time_sec    = giây kể từ request đầu tiên
  - label       = success | failure | violation
  - duration_ms = thời gian phản hồi tính bằng ms (trống nếu log cũ Pha 1)
  - detail      = '' (success) | body/error (failure) | 'client=X server=Y' (violation)
"""
import argparse
import csv
import json
import math
import os
import sys
import urllib.parse
from collections import Counter

OUTCOME_METRICS = {'request_outcome', 'invariant_violation'}
V2_COUNTER_METRICS = {
    'conflict_409',
    'transient_mismatch',
    'duplicate_charged',
    'double_spend',
}
RELEVANT_METRICS = OUTCOME_METRICS | V2_COUNTER_METRICS
LOG_COLUMNS = ['time_sec', 'state', 'request', 'expected', 'actual', 'label', 'duration_ms', 'detail']


def parse_extra_tags(s):
    if not s:
        return {}
    out = {}
    for pair in s.split('&'):
        if '=' not in pair:
            continue
        k, v = pair.split('=', 1)
        out[k] = v
    return out


def percentile(sorted_vals, p):
    if not sorted_vals:
        return None
    if len(sorted_vals) == 1:
        return round(sorted_vals[0], 3)
    idx = (len(sorted_vals) - 1) * (p / 100.0)
    lo = int(math.floor(idx))
    hi = int(math.ceil(idx))
    if lo == hi:
        return round(sorted_vals[lo], 3)
    frac = idx - lo
    return round(sorted_vals[lo] * (1.0 - frac) + sorted_vals[hi] * frac, 3)


def latency_stats(durations):
    if not durations:
        return {'count': 0, 'avg': None, 'p50': None, 'p95': None, 'p99': None, 'max': None}
    s = sorted(durations)
    return {
        'count': len(s),
        'avg':   round(sum(s) / len(s), 3),
        'p50':   percentile(s, 50),
        'p95':   percentile(s, 95),
        'p99':   percentile(s, 99),
        'max':   round(s[-1], 3),
    }


def load_k6_raw(path):
    """Trả về (outcome_rows, v2_counters) đã parse từ k6_raw.csv."""
    rows = []
    v2_counters = {m: 0 for m in V2_COUNTER_METRICS}
    v2_samples = {m: [] for m in V2_COUNTER_METRICS}

    with open(path, newline='') as f:
        for row in csv.DictReader(f):
            metric = row.get('metric_name')
            if metric not in RELEVANT_METRICS:
                continue
            extra = parse_extra_tags(row.get('extra_tags', ''))

            if metric in V2_COUNTER_METRICS:
                try:
                    val = int(float(row.get('metric_value', 1)))
                except (TypeError, ValueError):
                    val = 1
                v2_counters[metric] += val
                if len(v2_samples[metric]) < 50:
                    detail_enc = extra.get('detail', '')
                    v2_samples[metric].append({
                        'request': extra.get('request', ''),
                        'state':   extra.get('state', ''),
                        'detail':  urllib.parse.unquote(detail_enc) if detail_enc else '',
                    })
                continue

            try:
                ts = float(row['timestamp'])
            except (KeyError, ValueError):
                continue

            detail_enc = extra.get('detail', '')
            detail = urllib.parse.unquote(detail_enc) if detail_enc else ''

            dur = None
            dur_raw = extra.get('duration_ms', '')
            if dur_raw:
                try:
                    dur = float(dur_raw)
                except ValueError:
                    dur = None

            rows.append({
                'ts':          ts,
                'state':       extra.get('state', ''),
                'request':     extra.get('request', ''),
                'expected':    extra.get('expected', ''),
                'actual':      extra.get('actual', ''),
                'label':       extra.get('label', ''),
                'duration_ms': dur,
                'detail':      detail,
            })
    return rows, v2_counters, v2_samples


def write_request_log(rows, out_path):
    if not rows:
        with open(out_path, 'w', newline='') as f:
            csv.writer(f).writerow(LOG_COLUMNS)
        return
    t0 = min(r['ts'] for r in rows)
    with open(out_path, 'w', newline='') as f:
        w = csv.DictWriter(f, fieldnames=LOG_COLUMNS)
        w.writeheader()
        for r in rows:
            dur = f"{r['duration_ms']:.2f}" if r['duration_ms'] is not None else ''
            w.writerow({
                'time_sec':    f"{r['ts'] - t0:.3f}",
                'state':       r['state'],
                'request':     r['request'],
                'expected':    r['expected'],
                'actual':      r['actual'],
                'label':       r['label'],
                'duration_ms': dur,
                'detail':      r['detail'],
            })


def summarize(rows, v2_counters=None, v2_samples=None):
    v2_counters = v2_counters or {m: 0 for m in V2_COUNTER_METRICS}
    v2_samples = v2_samples or {m: [] for m in V2_COUNTER_METRICS}

    labels = Counter(r['label'] for r in rows)
    by_request = {}
    durations_all = []
    durations_by_req = {}

    for r in rows:
        req = r['request'] or '(unknown)'
        d = by_request.setdefault(req, Counter())
        d[r['label']] += 1
        if r.get('duration_ms') is not None:
            durations_all.append(r['duration_ms'])
            durations_by_req.setdefault(req, []).append(r['duration_ms'])

    # Fallback đếm 409 từ actual nếu log không có counter conflict_409 riêng
    conflict_409 = v2_counters.get('conflict_409', 0)
    if conflict_409 == 0:
        conflict_409 = sum(1 for r in rows if r.get('actual') == '409')

    total = len(rows)
    duration_sec = 0.0
    if len(rows) >= 2:
        duration_sec = max(0.0, max(r['ts'] for r in rows) - min(r['ts'] for r in rows))
    throughput_rps = round(total / duration_sec, 3) if duration_sec > 0 else 0.0

    return {
        'total_requests':     total,
        'duration_sec':       round(duration_sec, 3),
        'throughput_rps':     throughput_rps,
        'success':            labels.get('success', 0),
        'failure':            labels.get('failure', 0),
        'violation':          labels.get('violation', 0),
        'success_rate':       (labels.get('success', 0) / total) if total else 0.0,
        'failure_rate':       (labels.get('failure', 0) / total) if total else 0.0,
        'violation_rate':     (labels.get('violation', 0) / total) if total else 0.0,
        'conflict_409':       conflict_409,
        'transient_mismatch': v2_counters.get('transient_mismatch', 0),
        'duplicate_charged':  v2_counters.get('duplicate_charged', 0),
        'double_spend':       v2_counters.get('double_spend', 0),
        'latency_ms':         latency_stats(durations_all),
        'latency_by_request': {k: latency_stats(v) for k, v in sorted(durations_by_req.items())},
        'by_request':         {k: dict(v) for k, v in by_request.items()},
        'failures':           [r for r in rows if r['label'] == 'failure'][:50],
        'violations':         [r for r in rows if r['label'] == 'violation'],
        'v2_samples':         {k: v for k, v in v2_samples.items() if v},
    }


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--k6-csv', required=True)
    ap.add_argument('--out-dir', required=True)
    args = ap.parse_args()

    if not os.path.exists(args.k6_csv):
        print(f'ERROR: {args.k6_csv} not found', file=sys.stderr)
        sys.exit(1)

    os.makedirs(args.out_dir, exist_ok=True)
    rows, v2_counters, v2_samples = load_k6_raw(args.k6_csv)

    write_request_log(rows, os.path.join(args.out_dir, 'request_log.csv'))
    summary = summarize(rows, v2_counters, v2_samples)

    for extra_name, key in [('dump_summary.json', 'db_dump'), ('baseline_rtt.json', 'baseline_rtt')]:
        p = os.path.join(args.out_dir, extra_name)
        if os.path.exists(p):
            try:
                with open(p) as f:
                    summary[key] = json.load(f)
            except Exception:
                pass

    with open(os.path.join(args.out_dir, 'summary.json'), 'w') as f:
        json.dump(summary, f, indent=2, ensure_ascii=False)

    print(f"[reconcile] {summary['total_requests']} log entries → request_log.csv")
    print(f"[reconcile] success={summary['success']}  failure={summary['failure']}  "
          f"violation={summary['violation']}  conflict_409={summary['conflict_409']}  "
          f"p95_ms={summary['latency_ms']['p95']}")


if __name__ == '__main__':
    main()
