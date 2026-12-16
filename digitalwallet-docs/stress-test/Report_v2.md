# Báo cáo Kiểm thử Hiệu năng Pha 2 (Stress Test V2) - Digital Wallet

## 1. Mục tiêu & Thay đổi so với Pha 1

1. **Khắc phục nút thắt tranh chấp khóa (`409 Conflict`):** Backend Pha 2 thay read-modify-write + `@Version` bằng atomic conditional `UPDATE`, khóa ví theo thứ tự ID tăng dần, `RetryingExecutor` (tối đa 3 lần), `innodb_lock_wait_timeout=5s`, đưa BCrypt ra ngoài `@Transactional`, và `DB_POOL_SIZE=20`.
2. **Tách Load Generator & SUT:** Sử dụng `notebooks/DigitalWallet_SUT.ipynb` và `notebooks/DigitalWallet_LoadGen.ipynb` qua tunnel Ngrok ở `smoke` và `load`. Khi đẩy lên bài `stress` 30 phút (lên tới 600 VU / 1.000 RPS), Ngrok Free giới hạn kết nối/băng thông (59,17% request `EOF` tại Ngrok edge), nên bài `stress` 30 phút đầy tải (`v1` và `v2`) được chạy trên cùng một máy Kaggle (`localhost:8080`) để đối chứng 1:1 với hạ tầng mốc **A** của Pha 1 (đúng phương án dự phòng trong kế hoạch Pha 2 mục 5.4).
3. **Kịch bản V2 (`WORKLOAD=v2`):** Bổ sung `createWallet` (`USD`), `retryDuplicate` (UC1), `doubleSpend` (UC2 song song), cùng các chỉ số `p50/p95/p99`, `conflict_409`, `transient_mismatch`, `duplicate_charged`, `double_spend`.

---

## 2. Kết quả đã xác minh hiện có

- **Smoke Test Pha 2 V1 (`PROFILE=smoke`, `WORKLOAD=v1` + `Idempotency-Key`):** `871` requests, `0` failures, `0` invariant violations *(ghi nhận từ nhánh `chore/stress-test-phase2`)*.
- **Smoke Test Pha 2 V2 tách 2 máy qua Ngrok (`PROFILE=smoke`, `WORKLOAD=v2`, `--seed 42`):** `939/939` checks pass (**100%**), `0` failures, `0` lỗi `409`, `0` violations, `p95 = 152.76 ms` (baseline RTT `p50 = 194.28 ms`, `p95 = 209.07 ms`).
- **Kiểm toán trực tiếp MySQL `full_dump.sql` sau 2 bài Stress 30 phút:**
  - `stress_v1`: `700` ví VND, `328,876` giao dịch khớp 1:1 `328,876` `idempotency_keys`, **`0` ví âm, `0` lệch số dư vs sổ cái**.
  - `stress_v2`: `1,322` ví (`711` VND + `611` USD), `384,624` giao dịch khớp 1:1 `384,624` `idempotency_keys`, **`0` ví âm, `0` lệch số dư vs sổ cái**.
- **Kiểm thử chức năng & đồng thời trên MySQL thật:** xem [endpoint-test-results.md](../testing/endpoint-test-results.md) (UC1 20 request đồng thời cùng key → 1 giao dịch; UC2 `100 / 60+60` → 1 thành công; `10 x 20` → 5 thành công; 40 chuyển chéo A↔B → 0 lỗi; VND→USD bị chặn).

---

## 3. Bảng đối chứng Cấu hình A / B / C (`WORKLOAD=v1`, `--seed 42`)

| Cấu hình | Requests | RPS | Success % | Failure % | Lỗi 409 | Violation (k6 / DB thực) | p50 (ms) | p95 (ms) | p99 (ms) | CPU avg / max | RTT p50 / p95 |
| --- | ---: | ---: | ---: | ---: | ---: | --- | ---: | ---: | ---: | --- | --- |
| **A — Pha 1 cùng máy** *(Stress 30p, `Report.md`)* | 315,555 | ~175 avg (~300 peak) | 99.65% | 0.35% | 1,119 | 0 / — | - | - | - | Đạt đỉnh 100% | `localhost` |
| **B — Pha 1 tách 2 máy** *(`WORKLOAD=v1`)* | [Chưa chạy] | [Chưa chạy] | [Chưa chạy] | [Chưa chạy] | [Chưa chạy] | [Chưa chạy] | [Chưa chạy] | [Chưa chạy] | [Chưa chạy] | [Chưa chạy] | [Chưa chạy] |
| **C-split Load — Pha 2 tách 2 máy Ngrok** *(Load 10p, `v1`)* | 29,242 | 48.82 | 98.64% | 1.36% *(397 `register` status `0` tại Ngrok)* | **0** | **0** / — | 83.67 | 113.35 | 161.91 | - | 185.95 / 261.50 ms |
| **C-local Stress — Pha 2 cùng máy Kaggle** *(Stress 30p, `v1`)* | **505,192** *(+60.1%)* | **280.20** | **99.998%** | 0.0018% *(9 `500` Hikari timeout ở đỉnh)* | **0** *(giảm 100%)* | **0 / 0** | 1,279.35 | 2,823.24 | 3,729.81 | 75.94% / 99.8% *(RAM avg 3.94 GiB)* | `localhost` |

> **Ghi chú thực nghiệm tách 2 máy ở mức Stress (`C-split Stress`, `v1` qua Ngrok Free):** Tổng `212,119` requests (`113.38 RPS`): **`86,597` requests chạm tới backend đạt `0` lỗi `409` và `0` violation** (`expected_response:true` `med = 87.08 ms`, `p95 = 177.09 ms`); `125,522` requests (`59.17%`) bị ngắt kết nối `EOF` tại Ngrok Free edge trên cả API đọc lẫn ghi, vì vậy bài Stress 30 phút đầy tải được chạy tại `localhost:8080` (`C-local Stress`) để đối chứng công bằng với mốc **A**.

---

## 4. Kết quả kịch bản Pha 2 V2 (`WORKLOAD=v2`, `--seed 42`)

| Kịch bản / Chỉ số | Smoke (`3 phút`, 2 máy Ngrok) | Load (`10 phút`) | Stress (`30 phút`, 1 máy Kaggle) |
| --- | ---: | ---: | ---: |
| Tổng requests | 939 (`5.25 RPS`) | [Chưa chạy] | **680,378** (`377.78 RPS`) |
| Tỷ lệ thành công | **100.00%** (`0` failure) | [Chưa chạy] | **99.995%** (`24` failure, gồm `5` lỗi `500`) |
| Latency `p50 / p95 / p99` | 92.81 / 152.76 / 171.30 ms | [Chưa chạy] | 782.49 / 2,016.24 / 2,812.02 ms |
| Baseline RTT `p50 / p95` | 194.28 / 209.07 ms | [Chưa chạy] | `localhost` |
| CPU avg / max (RAM avg) | - | [Chưa chạy] | 80.85% / 99.9% (`3.90 GiB`) |
| `conflict_409` (sau retry 3 lần) | **0** | [Chưa chạy] | **1** |
| `transient_mismatch` (500ms × 2) | **0** | [Chưa chạy] | **0** |
| **Kiểm toán DB thực (`full_dump.sql`)** | *(không dump)* | [Chưa chạy] | **0 vi phạm** (`1,322` ví: `711` VND + `611` USD; `384,624` GD; `0` ví âm; `0` lệch sổ cái) |
| `invariant_violation` (log client k6) | **0** | [Chưa chạy] | `11`* (`3` `duplicate_charged`, `8` `double_spend`) |

> **\*Ghi chú trung thực về `11` cảnh báo trên log client k6 ở bài Stress V2:** Toàn bộ `11` cảnh báo này đều là **false-positive phía script client `account.js` trước khi vá `fix/k6-multiwallet-accounting`**, không phải lỗi backend hay sai lệch DB:
> - Cả `3` cảnh báo `duplicate_charged` đều có `ref1 == ref2` (backend chỉ thực thi 1 giao dịch duy nhất).
> - Kiểm toán toán học toàn bộ `full_dump.sql` xác nhận **0 ví âm, 0 lệch số dư vs sổ cái trên toàn bộ `384,624` giao dịch**, và `idempotency_keys` khớp 1:1 (`0` bản ghi `transaction_id IS NULL`).
> - Nguyên nhân nằm ở `_defaultWallet()` trong `k6/lib/account.js`: khi VU gọi `createWallet()` tạo ví `USD` trước khi `getWallet()` đồng bộ ví `VND`, fallback `this.wallets[0]` lấy nhầm ví `USD` để theo dõi số dư `VND`. Lỗi này đã được sửa triệt để ở nhánh `fix/k6-multiwallet-accounting`.

---

## 5. Phân tích & Đánh giá kỹ thuật

1. **Giải quyết triệt để tranh chấp khóa (`409 Conflict`):** Ở cùng tải Stress 30 phút và cùng phần cứng 1 máy Kaggle, lỗi `409` giảm từ **`1,119` (Pha 1)** xuống **`0` (Pha 2 V1)** và chỉ **`1` trên `680,378` requests (Pha 2 V2)**.
2. **Thông lượng tăng mạnh ở tải Stress:** Với cùng `WORKLOAD=v1`, tổng request xử lý tăng từ **`315,555` → `505,192` (+60.1%)**, đạt `280.20 RPS` trung bình (`99.998%` thành công).
3. **Toàn vẹn dữ liệu tài chính tuyệt đối:** Tổng cộng **`713,500` giao dịch** qua 2 bài Stress 30 phút (`328,876` V1 + `384,624` V2) ghi nhận **`0` ví âm** và **`0` sai lệch giữa số dư ví và tổng sổ cái**.
4. **Nút thắt quan sát được ở đỉnh 1.000 RPS:** Ở cường độ đỉnh của `stress`, `app.log` ghi nhận một số ít lỗi `500` (`9` trong `505,192` ở V1; `5` trong `680,378` ở V2) do `HikariPool-1` (`DB_POOL_SIZE=20`, `connection-timeout=5000ms`) đầy hàng đợi (`waiting=179`). Có thể tối ưu thêm trong triển khai thật bằng cách tăng `DB_POOL_SIZE` (ví dụ `40–50`) và `max_connections` tương ứng.

---

## 6. Lệnh tái lập & tổng hợp số liệu

```bash
# 1) Trên máy LoadGen (trỏ tới SUT_BASE_URL của DigitalWallet_SUT.ipynb)
python3 orchestrator/run.py --no-sampler --profile smoke --workload v2 --seed 42 --base-url "$SUT_BASE_URL" --measure-baseline-rtt --out ./results/c_smoke_v2
python3 orchestrator/reconcile.py --k6-csv ./results/c_smoke_v2/k6_raw.csv --out-dir ./results/c_smoke_v2

# 2) Stress 30 phút đầy tải (trên localhost:8080 tránh giới hạn Ngrok Free)
python3 orchestrator/run.py --profile stress --workload v1 --seed 42 --base-url http://localhost:8080 --out ./results/local_stress_v1
python3 orchestrator/reconcile.py --k6-csv ./results/local_stress_v1/k6_raw.csv --out-dir ./results/local_stress_v1

# 3) Ghép log LoadGen + SUT và xuất bảng đối chứng
python3 orchestrator/merge_results.py --loadgen-dir ./results/c_smoke_v2 --sut-dir ./sut_artifacts --out-dir ./results/merged_c_v2
python3 orchestrator/compare.py --run C_Smoke_V2=./results/merged_c_v2 --run C_Stress_V1=./results/local_stress_v1 --out-dir ./results/comparison
```
