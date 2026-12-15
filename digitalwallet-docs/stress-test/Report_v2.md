# Báo cáo Kiểm thử Hiệu năng Pha 2 (Stress Test V2) - Digital Wallet

## 1. Mục tiêu & Thay đổi so với Pha 1

1. **Khắc phục nút thắt tranh chấp khóa (`409 Conflict`):** Backend Pha 2 thay read-modify-write + `@Version` bằng atomic conditional `UPDATE`, khóa ví theo thứ tự ID tăng dần, `RetryingExecutor` (tối đa 3 lần), `innodb_lock_wait_timeout=5s`, đưa BCrypt ra ngoài `@Transactional`, và `DB_POOL_SIZE=20`.
2. **Tách Load Generator & SUT:** Sử dụng `notebooks/DigitalWallet_SUT.ipynb` và `notebooks/DigitalWallet_LoadGen.ipynb` để loại bỏ hiện tượng k6 chiếm CPU của SUT như ở Pha 1 (`results_final`).
3. **Kịch bản V2 (`WORKLOAD=v2`):** Bổ sung `createWallet` (`USD`), `retryDuplicate` (UC1), `doubleSpend` (UC2 song song), cùng các chỉ số `p50/p95/p99`, `conflict_409`, `transient_mismatch`, `duplicate_charged`, `double_spend`.

---

## 2. Kết quả đã xác minh hiện có

- **Smoke Test Pha 2 (`PROFILE=smoke`, `WORKLOAD=v1` + `Idempotency-Key`):** `871` requests, `0` failures, `0` invariant violations *(ghi nhận từ nhánh `chore/stress-test-phase2`)*.
- **Kiểm thử chức năng & đồng thời trên MySQL thật:** xem [endpoint-test-results.md](../testing/endpoint-test-results.md) (UC1 20 request đồng thời cùng key → 1 giao dịch; UC2 `100 / 60+60` → 1 thành công; `10 x 20` → 5 thành công; 40 chuyển chéo A↔B → 0 lỗi; VND→USD bị chặn).

---

## 3. Bảng đối chứng Cấu hình A / B / C (`WORKLOAD=v1`, `--seed 42`)

> **Nguyên tắc trung thực:** Các ô `[Chưa chạy]` cần được điền tự động từ đầu ra của `orchestrator/compare.py` sau khi chạy đủ bộ Load (32 phút) / Stress (30 phút) trên 2 máy tách biệt.

| Cấu hình | Requests | RPS | Success % | Failure % | Lỗi 409 | Violation | p50 (ms) | p95 (ms) | p99 (ms) | CPU avg/max | RTT p50/p95 |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | --- | --- |
| **A — Pha 1 cùng máy** *(Stress, `Report.md`)* | 315,555 | ~175 avg (~300 peak) | 99.65% | 0.35% | 1,119 | 0 | - | - | - | Đạt đỉnh 100% | - |
| **B — Pha 1 tách 2 máy** *(`WORKLOAD=v1`)* | [Chưa chạy] | [Chưa chạy] | [Chưa chạy] | [Chưa chạy] | [Chưa chạy] | [Chưa chạy] | [Chưa chạy] | [Chưa chạy] | [Chưa chạy] | [Chưa chạy] | [Chưa chạy] |
| **C — Pha 2 tách 2 máy** *(`WORKLOAD=v1`)* | [Chưa chạy] | [Chưa chạy] | [Chưa chạy] | [Chưa chạy] | [Chưa chạy] | [Chưa chạy] | [Chưa chạy] | [Chưa chạy] | [Chưa chạy] | [Chưa chạy] | [Chưa chạy] |

---

## 4. Kết quả kịch bản Pha 2 V2 (`WORKLOAD=v2`)

| Kịch bản / Chỉ số | Smoke (`3 phút`) | Load (`32 phút`) | Stress (`30 phút`) |
| --- | ---: | ---: | ---: |
| Tổng requests | [Chưa chạy] | [Chưa chạy] | [Chưa chạy] |
| `conflict_409` (sau retry 3 lần) | [Chưa chạy] | [Chưa chạy] | [Chưa chạy] |
| `transient_mismatch` (hội tụ sau 500ms × 2) | [Chưa chạy] | [Chưa chạy] | [Chưa chạy] |
| `duplicate_charged` (vi phạm UC1) | [Chưa chạy] | [Chưa chạy] | [Chưa chạy] |
| `double_spend` (vi phạm UC2) | [Chưa chạy] | [Chưa chạy] | [Chưa chạy] |
| `invariant_violation` | [Chưa chạy] | [Chưa chạy] | [Chưa chạy] |

---

## 5. Lệnh tái lập & tổng hợp số liệu

```bash
# 1) Trên máy LoadGen (trỏ tới SUT_BASE_URL của DigitalWallet_SUT.ipynb)
python3 orchestrator/run.py --no-sampler --profile stress --workload v1 --seed 42 --base-url "$SUT_BASE_URL" --measure-baseline-rtt --out ./results/c_stress_v1
python3 orchestrator/reconcile.py --k6-csv ./results/c_stress_v1/k6_raw.csv --out-dir ./results/c_stress_v1

# 2) Ghép log LoadGen + SUT (sau khi giải nén sut_artifacts.tar.gz)
python3 orchestrator/merge_results.py --loadgen-dir ./results/c_stress_v1 --sut-dir ./sut_artifacts --out-dir ./results/merged_c_v1

# 3) Xuất bảng đối chứng B vs C
python3 orchestrator/compare.py --run B_P1_Split=./results/merged_b_v1 --run C_P2_Split=./results/merged_c_v1 --out-dir ./results/comparison
```
