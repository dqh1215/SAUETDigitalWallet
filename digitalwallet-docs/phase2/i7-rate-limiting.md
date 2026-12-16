# I7. Rate limiting (Throttling) với bộ đếm dùng chung trên Redis

Ở Pha 1, không có giới hạn nào. Một người dùng (hoặc một script) có thể gửi bao nhiêu request cũng được, chiếm hết CPU, kết nối DB và khóa ví của những người khác. Cũng không có gì làm chậm việc dò mật khẩu ở `/auth/login`. Pha 2 thêm một filter **chặn ở rìa, ngay sau xác thực JWT**, trước khi request chạm tới controller hay DB.

Kết quả kiểm chứng:
- Gửi dồn **60** request từ một user qua **2 instance**: đúng **20** request được nhận, **40** request nhận `429`. Nghĩa là giới hạn đúng *trên toàn hệ thống*, không phải mỗi instance 20.
- Redis chết thì request vẫn được phục vụ: thiết kế cố ý fail-open, request trả về trong khoảng 6 ms.
- Ảnh hưởng tới người dùng bình thường dưới tải: chỉ `+2,1 ms` ở `p95` khi không có kẻ lạm dụng (`47,39 → 49,48 ms`); khi có user gửi `150 req/s`, rate limit chặn về **20,06 req/s** (**38.984** `429`), giúp `p95` user thường **giảm 8,7%** (`62,45 → 57,01 ms`).

**Thuộc tính chất lượng:** tính sẵn sàng (một người dùng không làm chậm được người khác), bảo mật (chống lạm dụng, làm chậm brute force).

**Pattern / tactic:** Throttling (Rate Limiting), Fixed Window Counter, Fail-open, Circuit Breaker (cho Redis).

## 1. Thay đổi

| | Pha 1 | Pha 2 |
| --- | --- | --- |
| Request đã đăng nhập | Không giới hạn | Mỗi user tối đa **20 request/giây** (`APP_RATELIMIT_USER_PER_SECOND`) |
| `/auth/login`, `/auth/register` | Không giới hạn | Mỗi IP tối đa **60 request/phút** (`APP_RATELIMIT_AUTH_PER_MINUTE`, đặt `0` để tắt) |
| Vượt giới hạn | — | `429 Too Many Requests` kèm `Retry-After` (1 s hoặc 60 s) và `X-RateLimit-Limit`. Request dừng ở filter, không chạm DB |
| Bộ đếm | — | **Redis dùng chung cho mọi instance**: một script Lua chạy `INCR` và `PEXPIRE` trong cùng một lệnh, nên cửa sổ đếm không bao giờ bị thiếu thời hạn |
| IP thật sau nginx | — | nginx ghi đè header `X-Real-IP`; app chỉ tin header này khi `APP_RATELIMIT_TRUST_PROXY_HEADERS=true` (bật trong Compose). Client không giả mạo được IP để né giới hạn |
| Redis chết | — | **Fail-open**: vẫn cho request đi. Circuit breaker bỏ qua Redis 5 s sau lỗi đầu tiên, nên request không phải chờ timeout. Timeout lệnh Redis 200 ms |
| Kiến trúc | — | `RateLimitPort` (port out) ← `RedisRateLimitAdapter`. `RateLimitFilter` (adapter in) được gắn vào security chain sau JWT. Bật/tắt bằng `APP_RATELIMIT_ENABLED` |

**Vì sao bộ đếm phải dùng chung:** nếu mỗi instance đếm trong bộ nhớ riêng, thì N instance sau nginx sẽ cho qua N × 20 request/giây. Đây đúng là lỗi khi rate limiter nằm trong RAM của từng instance.

**Vì sao fail-open:** rate limit bảo vệ dung lượng hệ thống, không bảo vệ tính đúng của tiền. Nếu fail-closed, Redis chết sẽ kéo theo việc từ chối *mọi* lệnh thanh toán, tức là biến một sự cố phụ thành sự cố toàn hệ thống. Ta chấp nhận rủi ro mất bảo vệ chống lạm dụng trong lúc Redis chết.

## 2. Cách kiểm chứng

| Mức | Bài kiểm tra |
| --- | --- |
| Unit (`RateLimitFilterTest`) | Vượt giới hạn trả `429` kèm `Retry-After` và request không đi tiếp; mỗi user một ngân sách riêng; giới hạn login theo IP chỉ tin `X-Real-IP` khi được cấu hình; giới hạn `0` thì tắt |
| Redis thật (`RedisRateLimitAdapterTest`) | **2 adapter (mô phỏng 2 instance) gửi song song 100 request, giới hạn 30: đúng 30 request được nhận**. Khóa luôn có TTL. Redis chết thì cho qua, và 100 lần gọi tiếp theo không chạm Redis (< 200 ms) |
| Circuit (`RedisCircuitTest`) | Lỗi đầu tiên mở circuit; hết thời gian chờ thì đóng lại |
| Stack thật (nginx + 2 app + Redis) | Gửi dồn 60 request từ một user; tắt Redis rồi gửi request và chạy Newman |
| Dưới tải | Bài `load` với `APP_RATELIMIT_ENABLED` tắt/bật, có và không có một user gửi 150 req/s |

## 3. Kết quả

### Chức năng (đã chạy)

| Kiểm tra | Kết quả |
| --- | --- |
| 60 request song song, 1 user, qua 2 instance | **20 × `200`, 40 × `429`** (giới hạn đúng trên toàn hệ thống) |
| 2 instance chung Redis, 100 request, giới hạn 30 | **Đúng 30** request được nhận |
| Redis bị dừng | Request vẫn `200`, mỗi request khoảng **6 ms**; Newman vẫn **60/60** |
| Redis chạy lại | Lettuce tự kết nối lại, giới hạn hoạt động trở lại |
| Client tôn trọng `Retry-After` (200 vòng nạp/rút rồi đọc số dư liên tục) | 12–14 lần nhận `429`, gửi lại sau 1 s, không mất request nào |

### Dưới tải *(đo trên Kaggle CPU, 2 instance sau nginx, 2 lượt xen kẽ `C1↔C2` lấy trung vị, `SEED=42`)*

| Bài | Tắt rate limit | Bật rate limit |
| --- | ---: | ---: |
| Load `v1`, không có kẻ lạm dụng: p95 (ms) / RPS | 47,39 ms / 92,02 RPS | 49,48 ms / 92,11 RPS |
| Load `v1`, không có kẻ lạm dụng: số `429` | 0 | **0** |
| Có 1 user gửi 150 req/s: p50 / p95 / p99 của user bình thường | 24,12 / 62,45 / 159,11 ms | **24,36 / 57,01 / 143,10 ms** |
| Có 1 user gửi 150 req/s: request của kẻ lạm dụng được xử lý | 45.001 **(150,00 req/s)** | **6.018 (20,06 req/s)** |
| Có 1 user gửi 150 req/s: số `429` | 0 | **38.984** *(86,6% bị chặn)* |

**Nhận xét:**
- **Chi phí rất thấp khi tải sạch:** Bật Redis rate limit chỉ làm p95 tăng **+2,1 ms** (`47,39 → 49,48 ms`), RPS giữ nguyên (`92,0 → 92,1`), và **0** request bình thường bị `429`.
- **Bảo vệ hiệu quả khi bị lạm dụng (`150 req/s` trong 5 phút):** Bộ đếm dùng chung trên Redis chặn chặt user lạm dụng về đúng **20,06 req/s** (`38.984` lỗi `429`), giúp **p95 của user bình thường giảm 8,7%** (`62,45 → 57,01 ms`), **p99 giảm 10,1%** (`159,11 → 143,10 ms`), đồng thời giảm CPU app (`108,4% → 98,3%`), CPU MySQL (`39,3% → 34,3%`) và truy vấn MySQL (`16,85 → 13,32` query/req). Dữ liệu thô: [results_phase2_arch](../stress-test/figures/results/results_phase2_arch/i7_summary.json).

## 4. Đánh đổi và hạn chế

- **Cửa sổ cố định** (fixed window) cho phép tối đa gấp đôi giới hạn ở ranh giới hai giây liền nhau. Sliding window hoặc token bucket chính xác hơn, nhưng tốn thêm thao tác trên Redis. Với mục tiêu chống lạm dụng thì độ chính xác này là đủ.
- **Thêm một round-trip Redis** cho mỗi request đã đăng nhập (khoảng dưới 1 ms trong cùng mạng). Chi phí thật đo ở bài C.
- Giới hạn login theo IP có thể chặn nhầm nhiều người dùng sau cùng một NAT. Load test phải đặt `APP_RATELIMIT_AUTH_PER_MINUTE=0`, vì k6 đăng ký mọi tài khoản từ cùng một IP.
