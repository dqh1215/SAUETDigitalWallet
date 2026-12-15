import csv
import json
import os
import sys
import tempfile
import unittest

HERE = os.path.dirname(os.path.abspath(__file__))
if HERE not in sys.path:
    sys.path.insert(0, HERE)

import compare
import merge_results
import reconcile


class OrchestratorTest(unittest.TestCase):

    def _write_k6_csv(self, path):
        rows = [
            ['request_outcome', '1000.0', '1', 'request=topUp&state=transaction&expected=200&actual=200&label=success&duration_ms=12.5&detail='],
            ['request_outcome', '1001.0', '1', 'request=transfer&state=transaction&expected=200&actual=409&label=failure&duration_ms=45.0&detail=conflict'],
            ['conflict_409', '1001.0', '1', 'request=transfer&state=transaction&detail='],
            ['request_outcome', '1002.0', '1', 'request=withdraw&state=transaction&expected=200&actual=200&label=success&duration_ms=20.0&detail='],
            ['transient_mismatch', '1002.5', '1', 'account=1&detail=attempts%3D1'],
            ['duplicate_charged', '1003.0', '0', ''],  # value=0 ignored? no, counter only emitted on failure in k6
        ]
        with open(path, 'w', newline='') as f:
            w = csv.writer(f)
            w.writerow(['metric_name', 'timestamp', 'metric_value', 'extra_tags'])
            for r in rows[:5]:
                w.writerow(r)

    def test_reconcile_computes_latency_percentiles_and_v2_counters(self):
        with tempfile.TemporaryDirectory() as tmp:
            k6_csv = os.path.join(tmp, 'k6_raw.csv')
            out_dir = os.path.join(tmp, 'out')
            os.makedirs(out_dir)
            self._write_k6_csv(k6_csv)

            parsed, v2_counters, v2_samples = reconcile.load_k6_raw(k6_csv)
            reconcile.write_request_log(parsed, os.path.join(out_dir, 'request_log.csv'))
            summary = reconcile.summarize(parsed, v2_counters, v2_samples)

            self.assertEqual(3, summary['total_requests'])
            self.assertEqual(2, summary['success'])
            self.assertEqual(1, summary['failure'])
            self.assertEqual(0, summary['violation'])
            self.assertEqual(1, summary['conflict_409'])
            self.assertEqual(1, summary['transient_mismatch'])
            self.assertEqual(20.0, summary['latency_ms']['p50'])
            self.assertGreater(summary['latency_ms']['p95'], 40.0)
            self.assertTrue(os.path.exists(os.path.join(out_dir, 'request_log.csv')))

    def test_merge_results_combines_loadgen_and_sut_artifacts(self):
        with tempfile.TemporaryDirectory() as tmp:
            lg = os.path.join(tmp, 'loadgen')
            sut = os.path.join(tmp, 'sut')
            out = os.path.join(tmp, 'merged')
            os.makedirs(lg)
            os.makedirs(sut)

            self._write_k6_csv(os.path.join(lg, 'k6_raw.csv'))
            with open(os.path.join(lg, 'baseline_rtt.json'), 'w') as f:
                json.dump({'p50_ms': 4.2, 'p95_ms': 7.5}, f)
            with open(os.path.join(sut, 'sampler.csv'), 'w', newline='') as f:
                w = csv.writer(f)
                w.writerow(['ts', 'cpu_percent', 'ram_percent', 'mysql_threads_running'])
                w.writerow(['1000', '40.0', '55.0', '4'])
                w.writerow(['1002', '60.0', '65.0', '8'])
            with open(os.path.join(sut, 'dump_summary.json'), 'w') as f:
                json.dump({'total_balance': 100000}, f)

            merged = merge_results.merge_directories(lg, sut, out)
            self.assertEqual(3, merged['client']['total_requests'])
            self.assertEqual(50.0, merged['sut_resources']['cpu_pct']['avg'])
            self.assertEqual(60.0, merged['sut_resources']['cpu_pct']['max'])
            self.assertEqual(4.2, merged['client']['baseline_rtt']['p50_ms'])
            self.assertEqual(100000, merged['client']['db_dump']['total_balance'])

    def test_compare_produces_json_and_markdown_table(self):
        with tempfile.TemporaryDirectory() as tmp:
            run_b = os.path.join(tmp, 'run_b')
            run_c = os.path.join(tmp, 'run_c')
            out = os.path.join(tmp, 'cmp')
            os.makedirs(run_b)
            os.makedirs(run_c)

            with open(os.path.join(run_b, 'summary.json'), 'w') as f:
                json.dump({
                    'total_requests': 1000, 'throughput_rps': 50.0,
                    'success_rate': 0.99, 'failure_rate': 0.01,
                    'conflict_409': 10, 'violation': 0,
                    'latency_ms': {'p50': 25.0, 'p95': 90.0, 'p99': 140.0},
                }, f)
            with open(os.path.join(run_c, 'summary.json'), 'w') as f:
                json.dump({
                    'total_requests': 1000, 'throughput_rps': 75.0,
                    'success_rate': 1.0, 'failure_rate': 0.0,
                    'conflict_409': 0, 'violation': 0,
                    'latency_ms': {'p50': 15.0, 'p95': 45.0, 'p99': 80.0},
                }, f)

            rows, md = compare.compare_runs([f'B_P1={run_b}', f'C_P2={run_c}'], out)
            self.assertEqual(2, len(rows))
            self.assertIn('B_P1', md)
            self.assertIn('C_P2', md)
            self.assertTrue(os.path.exists(os.path.join(out, 'comparison.json')))
            self.assertTrue(os.path.exists(os.path.join(out, 'comparison.md')))


if __name__ == '__main__':
    unittest.main()
