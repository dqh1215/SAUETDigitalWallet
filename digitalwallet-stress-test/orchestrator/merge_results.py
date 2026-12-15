#!/usr/bin/env python3
"""Ghép kết quả từ máy LoadGen (k6) và máy SUT (sampler + db dump) thành 1 thư mục thống nhất."""
import argparse
import csv
import json
import os
import shutil
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
if HERE not in sys.path:
    sys.path.insert(0, HERE)

import reconcile  # noqa: E402

LOADGEN_FILES = ['k6_raw.csv', 'k6_summary.json', 'baseline_rtt.json', 'request_log.csv', 'summary.json']
SUT_FILES = ['sampler.csv', 'dump_summary.json', 'app.log']


def summarize_sampler(sampler_csv_path):
    if not os.path.exists(sampler_csv_path):
        return None
    cpu_vals, ram_vals, mysql_threads = [], [], []
    with open(sampler_csv_path, newline='') as f:
        for row in csv.DictReader(f):
            for key, bucket in [
                ('cpu_percent', cpu_vals),
                ('cpu_pct', cpu_vals),
                ('ram_percent', ram_vals),
                ('mem_pct', ram_vals),
                ('mysql_threads_running', mysql_threads),
                ('mysql_threads', mysql_threads),
            ]:
                if key in row and row[key] not in ('', None):
                    try:
                        bucket.append(float(row[key]))
                    except ValueError:
                        pass

    def stats(vals):
        if not vals:
            return {'avg': None, 'max': None}
        return {'avg': round(sum(vals) / len(vals), 2), 'max': round(max(vals), 2)}

    return {
        'samples':       max(len(cpu_vals), len(ram_vals), len(mysql_threads)),
        'cpu_pct':       stats(cpu_vals),
        'ram_pct':       stats(ram_vals),
        'mysql_threads': stats(mysql_threads),
    }


def merge_directories(loadgen_dir, sut_dir, out_dir, force_reconcile=False):
    os.makedirs(out_dir, exist_ok=True)

    for name in LOADGEN_FILES:
        src = os.path.join(loadgen_dir, name)
        if os.path.exists(src):
            shutil.copy2(src, os.path.join(out_dir, name))

    if sut_dir:
        for name in SUT_FILES:
            src = os.path.join(sut_dir, name)
            if os.path.exists(src):
                shutil.copy2(src, os.path.join(out_dir, name))

    k6_csv = os.path.join(out_dir, 'k6_raw.csv')
    summary_path = os.path.join(out_dir, 'summary.json')
    if os.path.exists(k6_csv) and (force_reconcile or not os.path.exists(summary_path)):
        rows, v2_counters, v2_samples = reconcile.load_k6_raw(k6_csv)
        reconcile.write_request_log(rows, os.path.join(out_dir, 'request_log.csv'))
        summary = reconcile.summarize(rows, v2_counters, v2_samples)
        for extra_name, key in [('dump_summary.json', 'db_dump'), ('baseline_rtt.json', 'baseline_rtt')]:
            p = os.path.join(out_dir, extra_name)
            if os.path.exists(p):
                with open(p) as f:
                    summary[key] = json.load(f)
        with open(summary_path, 'w') as f:
            json.dump(summary, f, indent=2, ensure_ascii=False)
    elif os.path.exists(summary_path):
        with open(summary_path) as f:
            summary = json.load(f)
        for extra_name, key in [('dump_summary.json', 'db_dump'), ('baseline_rtt.json', 'baseline_rtt')]:
            p = os.path.join(out_dir, extra_name)
            if os.path.exists(p) and key not in summary:
                with open(p) as f:
                    summary[key] = json.load(f)
        with open(summary_path, 'w') as f:
            json.dump(summary, f, indent=2, ensure_ascii=False)
    else:
        summary = {}

    sut_stats = summarize_sampler(os.path.join(out_dir, 'sampler.csv'))
    merged = {
        'client': summary,
        'sut_resources': sut_stats,
    }
    with open(os.path.join(out_dir, 'merged_summary.json'), 'w') as f:
        json.dump(merged, f, indent=2, ensure_ascii=False)
    return merged


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--loadgen-dir', required=True)
    ap.add_argument('--sut-dir', default=None)
    ap.add_argument('--out-dir', required=True)
    ap.add_argument('--reconcile', action='store_true')
    args = ap.parse_args()

    merged = merge_directories(args.loadgen_dir, args.sut_dir, args.out_dir, force_reconcile=args.reconcile)
    print(f"[merge] merged_summary.json written to {args.out_dir} "
          f"(total_requests={merged['client'].get('total_requests')})")


if __name__ == '__main__':
    main()
