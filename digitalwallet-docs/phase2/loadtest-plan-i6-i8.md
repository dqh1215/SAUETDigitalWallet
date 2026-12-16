# Kế hoạch load test cho I6–I8 (nginx + 2 instance, rate limit, Redis cache)

Tài liệu này dành cho người chạy load test. Các ô **⏳** trong [i6-horizontal-scaling.md](i6-horizontal-scaling.md), [i7-rate-limiting.md](i7-rate-limiting.md) và [i8-read-cache.md](i8-read-cache.md) được điền từ các bài đo dưới đây.

## 1. Nguyên tắc đo

- **Cùng một bản build, bật/tắt bằng cờ.** Mọi cấu hình "trước" và "sau" chạy cùng một image Docker. Chỉ khác biến môi trường (`APP_CACHE_ENABLED`, `APP_RATELIMIT_ENABLED`) hoặc số instance. Như vậy chênh lệch chỉ đến từ cải tiến đang đo.
- **Cùng máy, cùng phiên, xen kẽ thứ tự.** Chạy A rồi B, sau đó B rồi A. Mỗi cấu hình 2 lượt, lấy trung vị. Hai phiên Kaggle khác nhau có thể chênh nhau hàng chục phần trăm dù code giống hệt.
- **Cùng kịch bản:** `--seed 42`, cùng `--profile` và `--workload`.
- **Reset DB giữa các lượt:** `make clean && make up` (xóa dữ liệu), hoặc ít nhất `docker compose restart` để cache và pool trở lại trạng thái ban đầu.
- **Tách k6 khỏi app nếu được:** chạy k6 ở máy khác và trỏ `--base-url` tới nginx. Nếu bắt buộc chạy chung máy, ghi rõ điều đó trong kết quả.

## 2. Chuẩn bị

```bash
cp .env.example .env
# k6 đăng ký hàng trăm tài khoản từ một IP: tắt giới hạn đăng nhập/đăng ký theo IP khi load test.
echo "APP_RATELIMIT_AUTH_PER_MINUTE=0" >> .env
make up            # nginx :8080 → app1 + app2, MySQL, Redis
```

Đã kiểm tra trước: bài `smoke` `v2` (`--seed 42`) chạy qua nginx với 2 instance, rate limit và cache bật cho **973/973 check đạt, `unexpected_failure` 0%, không có vi phạm số dư**.

Lệnh chạy k6 (từ thư mục `digitalwallet-stress-test`). Nếu chưa cài k6 thì dùng Docker:

```bash
docker run --rm --network host -v "$PWD":/st -w /st/k6 \
  -e PROFILE=load -e WORKLOAD=v2 -e SEED=42 -e BASE_URL=http://localhost:8080 \
  grafana/k6:0.55.0 run --summary-export /st/results/<tên-lượt>.json main.js
```

Hoặc dùng `python3 orchestrator/run.py --profile load --workload v2 --seed 42 --base-url http://localhost:8080 --no-sampler --out results/<tên-lượt>`. Sampler theo dõi tiến trình `java` và `mysqld` trên máy, không thấy được container, nên cần `--no-sampler`. CPU và RAM lấy bằng `docker stats` (mục 6).

## 3. Bài A: scale ngang (I6)

| Lượt | Cấu hình | Cách bật |
| --- | --- | --- |
| A1 | **1 instance** sau nginx | `docker compose stop app2` |
| A2 | **2 instance** sau nginx | `docker compose start app2` |

Chạy `--profile stress --workload v1` (cùng kịch bản với mốc Pha 1/Pha 2). Ghi lại: tổng request, RPS, p50/p95/p99, tỉ lệ lỗi, số `409`, số `503`.

**Bài sự cố (failover):** trong lúc chạy `--profile load` (10 phút), ở phút thứ 3 chạy `docker stop dw-app1`, đến phút thứ 5 chạy `docker start dw-app1`. Ghi lại tỉ lệ lỗi và p95 **trong 2 phút sự cố** so với trước và sau sự cố (lọc theo thời gian trong `k6_raw.csv`).

## 4. Bài B: cache đọc (I8)

| Lượt | Cấu hình |
| --- | --- |
| B1 | `APP_CACHE_ENABLED=false docker compose up -d` |
| B2 | `APP_CACHE_ENABLED=true docker compose up -d` |

Chạy `--profile load --workload v2`. Ghi lại:
- p95 của `viewBalance` (`GET /wallets/me`) và `viewAccounts` (`GET /wallets`); xem `latency_by_request` trong `summary.json`, hoặc tag `name` trong k6.
- **Số truy vấn MySQL:** lấy `SHOW GLOBAL STATUS LIKE 'Questions'` trước và sau lượt chạy, rồi chia cho số request.
- **Tỉ lệ cache hit:** `docker exec dw-redis redis-cli info stats | grep keyspace_` (hits / (hits + misses)).
- `duplicate_charged`, `double_spend`, `invariant_violation` phải bằng 0 (cache không được làm sai số dư).

## 5. Bài C: rate limit (I7)

| Lượt | Cấu hình |
| --- | --- |
| C1 | `APP_RATELIMIT_ENABLED=false` |
| C2 | `APP_RATELIMIT_ENABLED=true` (20 request/giây mỗi user) |

1. **Chi phí khi không có kẻ lạm dụng:** chạy `--profile load --workload v1` ở C1 và C2, so sánh p95 và RPS. Kỳ vọng chênh lệch nằm trong nhiễu. Số `429` phải bằng 0, vì người dùng thật trong kịch bản gửi chưa tới 2 request/giây.
2. **Có một user lạm dụng:** chạy bài `load` như trên, đồng thời chạy script dưới đây (một user gửi khoảng 150 request/giây vào `GET /wallets/me` trong 5 phút). So sánh p95 của **user bình thường** giữa C1 và C2, và số `429` mà user lạm dụng nhận được.

```bash
# token của một user đã đăng nhập
docker run --rm --network host -e TOKEN="$TOKEN" grafana/k6:0.55.0 run - <<'EOF'
import http from 'k6/http';
export const options = { scenarios: { abuse: { executor: 'constant-arrival-rate', rate: 150, timeUnit: '1s',
  duration: '5m', preAllocatedVUs: 50 } } };
export default function () {
  http.get('http://localhost:8080/api/v1/wallets/me', { headers: { Authorization: `Bearer ${__ENV.TOKEN}` } });
}
EOF
```

## 6. Tài nguyên

Chạy song song trong suốt lượt đo:

```bash
while true; do docker stats --no-stream --format '{{.Name}},{{.CPUPerc}},{{.MemUsage}}' | sed "s/^/$(date +%s),/"; sleep 5; done > results/<tên-lượt>_docker_stats.csv
```

## 7. Nộp kết quả

Mỗi lượt chạy để trong `digitalwallet-docs/stress-test/figures/results/results_phase2_arch/<tên-lượt>/`, gồm `summary.json` hoặc file `--summary-export`, `docker_stats.csv`, các con số ở trên, và thông tin máy (CPU, RAM, k6 chạy chung máy hay máy riêng). Sau đó điền vào các ô ⏳.
