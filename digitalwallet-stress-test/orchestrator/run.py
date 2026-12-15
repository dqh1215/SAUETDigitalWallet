#!/usr/bin/env python3
"""Chạy một kịch bản k6: (tuỳ chọn baseline RTT) → sampler (background) → k6 → dừng sampler.

Không khởi động/dừng SUT hay reset DB (việc đó của scripts/*.sh).
"""
import argparse
import json
import math
import os
import signal
import subprocess
import sys
import time
import urllib.error
import urllib.request
from datetime import datetime

ROOT    = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
K6_DIR  = os.path.join(ROOT, 'k6')
MONITOR = os.path.join(ROOT, 'monitor')


def log(msg): print(f'[orchestrator] {msg}', flush=True)


def _pct(sorted_vals, p):
    if not sorted_vals:
        return None
    if len(sorted_vals) == 1:
        return round(sorted_vals[0], 3)
    idx = (len(sorted_vals) - 1) * (p / 100.0)
    lo, hi = int(math.floor(idx)), int(math.ceil(idx))
    if lo == hi:
        return round(sorted_vals[lo], 3)
    return round(sorted_vals[lo] * (1.0 - (idx - lo)) + sorted_vals[hi] * (idx - lo), 3)


def measure_baseline_rtt(base_url, samples=30, timeout=5.0):
    """Đo 30 HTTP GET nhẹ tới endpoint công khai để ghi nhận network baseline RTT (không trừ vào k6 latency)."""
    probe_url = base_url.rstrip('/') + '/v3/api-docs'
    rtts = []
    errors = 0
    for _ in range(samples):
        t0 = time.perf_counter()
        try:
            req = urllib.request.Request(probe_url, method='GET')
            with urllib.request.urlopen(req, timeout=timeout) as resp:
                resp.read(64)
        except urllib.error.HTTPError:
            # 4xx vẫn đo được RTT thực tế qua tunnel/mạng
            pass
        except Exception:
            errors += 1
            continue
        rtts.append((time.perf_counter() - t0) * 1000.0)

    rtts.sort()
    return {
        'probe_url': probe_url,
        'samples':   samples,
        'succeeded': len(rtts),
        'errors':    errors,
        'min_ms':    round(rtts[0], 3) if rtts else None,
        'avg_ms':    round(sum(rtts) / len(rtts), 3) if rtts else None,
        'p50_ms':    _pct(rtts, 50),
        'p95_ms':    _pct(rtts, 95),
        'p99_ms':    _pct(rtts, 99),
        'max_ms':    round(rtts[-1], 3) if rtts else None,
    }


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--profile', required=True, choices=['smoke', 'load', 'stress'])
    ap.add_argument('--workload', default='v1', choices=['v1', 'v2'])
    ap.add_argument('--seed', type=int, default=None)
    ap.add_argument('--out', default=None)
    ap.add_argument('--base-url', default='http://localhost:8080')
    ap.add_argument('--no-sampler', action='store_true')
    ap.add_argument('--measure-baseline-rtt', action='store_true')
    args = ap.parse_args()

    ts = datetime.now().strftime('%Y-%m-%dT%H-%M-%S')
    out = args.out or os.path.join(ROOT, 'results', f'{args.profile}_{args.workload}_{ts}')
    os.makedirs(out, exist_ok=True)
    log(f'out = {out} (profile={args.profile}, workload={args.workload}, seed={args.seed})')

    if args.measure_baseline_rtt:
        rtt = measure_baseline_rtt(args.base_url)
        rtt_path = os.path.join(out, 'baseline_rtt.json')
        with open(rtt_path, 'w') as f:
            json.dump(rtt, f, indent=2)
        log(f"baseline RTT: p50={rtt['p50_ms']}ms p95={rtt['p95_ms']}ms (saved to baseline_rtt.json)")

    # ── Sampler (background, log ra file để chẩn đoán) ───────────────────
    sampler = None
    sampler_csv = os.path.join(out, 'sampler.csv')
    sampler_log = os.path.join(out, 'sampler.log')
    sampler_script = os.path.join(MONITOR, 'sampler.py')

    if not args.no_sampler:
        if not os.path.isfile(sampler_script):
            log(f'WARN: không tìm thấy sampler script: {sampler_script}')
        else:
            try:
                log_f = open(sampler_log, 'w')
                sampler = subprocess.Popen(
                    [sys.executable, sampler_script,
                     '--interval', '2', '--out', sampler_csv],
                    stdout=log_f, stderr=log_f,
                )
                log(f'sampler pid={sampler.pid} → {sampler_csv} (log: {sampler_log})')

                time.sleep(0.5)
                if sampler.poll() is not None:
                    log(f'WARN: sampler chết ngay (exit={sampler.returncode})')
                    if os.path.exists(sampler_log):
                        with open(sampler_log) as f:
                            err = f.read().strip()
                        if err:
                            log(f'WARN: sampler error:\n{err[:1000]}')
                    sampler = None
            except Exception as e:
                log(f'WARN: sampler không start được ({e}); tiếp tục không sampler')
                sampler = None

    # ── k6 (blocking) ───────────────────────────────────────────────────
    k6_csv     = os.path.join(out, 'k6_raw.csv')
    k6_summary = os.path.join(out, 'k6_summary.json')
    env = os.environ.copy()
    env['PROFILE']  = args.profile
    env['BASE_URL'] = args.base_url
    env['WORKLOAD'] = args.workload
    if args.seed is not None:
        env['SEED'] = str(args.seed)

    k6_exit = -1
    try:
        proc = subprocess.run(
            ['k6', 'run',
             '--out', f'csv={k6_csv}',
             '--summary-export', k6_summary,
             '--quiet',
             os.path.join(K6_DIR, 'main.js')],
            cwd=K6_DIR, env=env, check=False,
        )
        k6_exit = proc.returncode
        log(f'k6 exit = {k6_exit} (0 = ok, 99 = threshold abort)')
    finally:
        if sampler is not None:
            try:
                sampler.send_signal(signal.SIGTERM)
                sampler.wait(timeout=10)
            except subprocess.TimeoutExpired:
                sampler.kill()
            if os.path.exists(sampler_csv):
                size = os.path.getsize(sampler_csv)
                log(f'sampler.csv = {size} bytes')
                if size < 100:
                    log(f'WARN: sampler.csv quá nhỏ ({size} bytes); xem {sampler_log}')
            else:
                log(f'WARN: sampler.csv KHÔNG được tạo; xem {sampler_log}')

    if k6_exit == 0:
        return 0
    if k6_exit == 99:
        log('k6 aborted via stopCondition threshold (expected ở stress)')
        return 2
    log(f'WARN: k6 exit={k6_exit} (bất thường)')
    return 1


if __name__ == '__main__':
    sys.exit(main())
