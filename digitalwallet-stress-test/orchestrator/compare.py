#!/usr/bin/env python3
"""So sánh kết quả các cấu hình A (P1 cùng máy), B (P1 tách máy), C (P2 tách máy)."""
import argparse
import json
import os
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
if HERE not in sys.path:
    sys.path.insert(0, HERE)

import merge_results  # noqa: E402


def _fmt(val, suffix=''):
    if val is None:
        return '-'
    if isinstance(val, float):
        return f'{val:.2f}{suffix}'
    return f'{val}{suffix}'


def load_run(name, path):
    merged_path = os.path.join(path, 'merged_summary.json')
    summary_path = os.path.join(path, 'summary.json')
    if os.path.exists(merged_path):
        with open(merged_path) as f:
            data = json.load(f)
        client = data.get('client', {})
        sut = data.get('sut_resources')
    elif os.path.exists(summary_path):
        with open(summary_path) as f:
            client = json.load(f)
        sut = merge_results.summarize_sampler(os.path.join(path, 'sampler.csv'))
    else:
        raise FileNotFoundError(f'No merged_summary.json or summary.json in {path}')

    lat = client.get('latency_ms') or {}
    rtt = client.get('baseline_rtt') or {}
    cpu = (sut or {}).get('cpu_pct') or {}
    ram = (sut or {}).get('ram_pct') or {}

    return {
        'name':               name,
        'total_requests':     client.get('total_requests', 0),
        'throughput_rps':     client.get('throughput_rps'),
        'success_rate_pct':   round(client.get('success_rate', 0.0) * 100.0, 2),
        'failure_rate_pct':   round(client.get('failure_rate', 0.0) * 100.0, 2),
        'conflict_409':       client.get('conflict_409', 0),
        'violation':          client.get('violation', 0),
        'transient_mismatch': client.get('transient_mismatch', 0),
        'duplicate_charged':  client.get('duplicate_charged', 0),
        'double_spend':       client.get('double_spend', 0),
        'p50_ms':             lat.get('p50'),
        'p95_ms':             lat.get('p95'),
        'p99_ms':             lat.get('p99'),
        'cpu_avg_pct':        cpu.get('avg'),
        'cpu_max_pct':        cpu.get('max'),
        'ram_avg_pct':        ram.get('avg'),
        'ram_max_pct':        ram.get('max'),
        'baseline_rtt_p50':   rtt.get('p50_ms'),
        'baseline_rtt_p95':   rtt.get('p95_ms'),
    }


def render_markdown(rows):
    lines = [
        '# So sánh kết quả Benchmark (A / B / C)',
        '',
        '| Cấu hình | Requests | RPS | Success % | Failure % | 409 | Violation | Transient | DupCharge | DoubleSpend | p50 (ms) | p95 (ms) | p99 (ms) | CPU avg/max | RAM avg/max | RTT p50/p95 |',
        '| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | --- | --- | --- |',
    ]
    for r in rows:
        cpu_s = f"{_fmt(r['cpu_avg_pct'], '%')} / {_fmt(r['cpu_max_pct'], '%')}"
        ram_s = f"{_fmt(r['ram_avg_pct'], '%')} / {_fmt(r['ram_max_pct'], '%')}"
        rtt_s = f"{_fmt(r['baseline_rtt_p50'])} / {_fmt(r['baseline_rtt_p95'])}"
        lines.append(
            f"| {r['name']} | {r['total_requests']} | {_fmt(r['throughput_rps'])} | "
            f"{_fmt(r['success_rate_pct'], '%')} | {_fmt(r['failure_rate_pct'], '%')} | "
            f"{r['conflict_409']} | {r['violation']} | {r['transient_mismatch']} | "
            f"{r['duplicate_charged']} | {r['double_spend']} | "
            f"{_fmt(r['p50_ms'])} | {_fmt(r['p95_ms'])} | {_fmt(r['p99_ms'])} | "
            f"{cpu_s} | {ram_s} | {rtt_s} |"
        )
    lines.extend([
        '',
        '> Ghi chú: `RTT p50/p95` là độ trễ mạng nền (30 request nhẹ) báo cáo riêng, không trừ thô khỏi `p50/p95/p99` tổng.',
    ])
    return '\n'.join(lines) + '\n'


def compare_runs(run_specs, out_dir):
    os.makedirs(out_dir, exist_ok=True)
    rows = []
    for spec in run_specs:
        if '=' not in spec:
            raise ValueError(f'Invalid --run "{spec}", expected NAME=DIR')
        name, path = spec.split('=', 1)
        rows.append(load_run(name, path))

    with open(os.path.join(out_dir, 'comparison.json'), 'w') as f:
        json.dump(rows, f, indent=2, ensure_ascii=False)
    md = render_markdown(rows)
    with open(os.path.join(out_dir, 'comparison.md'), 'w') as f:
        f.write(md)
    return rows, md


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--run', action='append', required=True, help='NAME=DIR (can be specified multiple times)')
    ap.add_argument('--out-dir', required=True)
    args = ap.parse_args()

    _, md = compare_runs(args.run, args.out_dir)
    print(md)


if __name__ == '__main__':
    main()
