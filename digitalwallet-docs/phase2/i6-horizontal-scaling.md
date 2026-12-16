# I6. Scale ngang: nginx cân bằng tải trước 2 instance

Ở Pha 1, toàn hệ thống chỉ có **một** tiến trình ứng dụng. Tiến trình đó chết hoặc đang khởi động lại thì toàn bộ dịch vụ ngừng. Muốn phục vụ nhiều hơn thì chỉ còn cách nâng cấu hình của một máy. Pha 2 đặt **nginx** làm load balancer trước **2 instance** giống hệt nhau.

Có thể làm vậy là vì các cải tiến trước đã làm ứng dụng trở nên **stateless**:
- Xác thực bằng JWT.
- Idempotency key, số dư và sổ cái đều nằm trong MySQL dùng chung.
- Bộ đếm rate limit và cache nằm trong Redis dùng chung (I7, I8).

Kết quả kiểm chứng chức năng: tắt một instance thì **20/20 request vẫn thành công** và bộ hồi quy end-to-end vẫn đạt **60/60 assertion**. Kết quả thông lượng: ⏳ *chờ load test (mục 3)*.

**Thuộc tính chất lượng:** tính sẵn sàng (availability), khả năng mở rộng (scalability).

**Pattern / tactic:** Load Balancer, Stateless Service, Redundancy (active-active), Health Check, Retry trên instance khác.

## 1. Thay đổi

| | Pha 1 | Pha 2 |
| --- | --- | --- |
| Số instance | 1 (`dw-app`, cổng 8080) | 2 (`dw-app1`, `dw-app2`) dùng chung một image. Client vẫn gọi `localhost:8080` (nginx) |
| Phân phối request | — | nginx `least_conn`: request mới vào instance đang ít kết nối nhất. Giữ kết nối tới upstream (`keepalive 64`) |
| Một instance chết | Ngừng dịch vụ | `max_fails=3 fail_timeout=10s` loại instance lỗi. `proxy_next_upstream error timeout http_502` thử lại request trên instance còn lại |
| Request ghi (POST) khi instance chết giữa chừng | — | nginx **không** gửi lại POST đã tới instance. Client gửi lại với cùng `Idempotency-Key`, nên không thể trừ tiền hai lần |
| `503` do quá tải DB | — | **Không** thử lại sang instance khác: cả hai dùng chung MySQL, thử lại chỉ làm tải tăng gấp đôi |
| Container được tạo lại (IP mới) | — | nginx phân giải lại tên `app1`/`app2` qua DNS của Docker (`resolver 127.0.0.11`, `server … resolve`), không cần khởi động lại nginx |
| Chạy chung trạng thái | — | Không cần sticky session: JWT không lưu phiên ở server; idempotency, số dư và sổ cái ở MySQL; rate limit và cache ở Redis |
| Kết nối DB | 1 pool, 20 kết nối | Mỗi instance một pool 20 kết nối, tổng 40, vẫn dưới `max_connections` 151 của MySQL |
| Job dọn idempotency key | 1 tiến trình | Chạy trên cả 2 instance mà không cần phối hợp: mỗi lần xóa theo lô các key đã hết hạn, nên chạy hai lần không gây sai |

Cấu hình: [`deploy/nginx/nginx.conf`](../../deploy/nginx/nginx.conf), [`docker-compose.yml`](../../docker-compose.yml). Mỗi response có header `X-Upstream` cho biết instance nào đã xử lý (để demo và gỡ lỗi).

```mermaid
flowchart LR
    C[Client / k6] --> N[nginx :8080<br/>least_conn, health, retry]
    N --> A1[app1]
    N --> A2[app2]
    A1 & A2 --> M[(MySQL<br/>số dư, sổ cái, idempotency)]
    A1 & A2 --> R[(Redis<br/>rate limit, cache)]
```

## 2. Cách kiểm chứng

| Kiểm tra | Cách làm |
| --- | --- |
| Phân phối tải | 20–30 request song song, đếm giá trị `X-Upstream` |
| Hồi quy end-to-end qua nginx | `make api-test` (Newman, 42 request, 60 assertion) |
| Một instance chết | `docker stop dw-app1`, gửi 20 request và chạy lại Newman |
| Tạo lại container | `docker compose up -d --force-recreate app2`, kiểm tra nginx vẫn chia tải đúng |
| Bộ k6 của P4 | Bài `smoke` `v2` (`--seed 42`) qua nginx |
| Thông lượng, failover dưới tải | Stress `v1` với 1 instance (`docker compose stop app2`) so với 2 instance; tắt `app1` 2 phút giữa bài `load` |

## 3. Kết quả

### Chức năng (đã chạy)

| Kiểm tra | Kết quả |
| --- | --- |
| 30 request song song | Chia cho cả 2 instance (17 / 13) |
| Newman qua nginx, 2 instance | **42 request, 60/60 assertion** |
| `app1` bị dừng: 20 request | **20/20 thành công** (`200`) |
| `app1` bị dừng: Newman | **60/60 assertion** |
| k6 `smoke` `v2` qua nginx (kèm I7, I8) | **973/973 check**, `unexpected_failure` 0%, 0 vi phạm số dư |
| Container `app2` được tạo lại | nginx chia tải đúng cho IP mới, không gọi nhầm IP cũ |

### Dưới tải (chờ load test)

| Bài | 1 instance | 2 instance |
| --- | ---: | ---: |
| Stress `v1`: tổng request | ⏳ | ⏳ |
| Stress `v1`: RPS trung bình | ⏳ | ⏳ |
| Stress `v1`: p50 / p95 / p99 (ms) | ⏳ | ⏳ |
| Stress `v1`: tỉ lệ lỗi / số `503` | ⏳ | ⏳ |
| Load + tắt `app1` 2 phút: tỉ lệ lỗi trong lúc sự cố | ⏳ | — |
| Load + tắt `app1` 2 phút: p95 trong lúc sự cố (ms) | ⏳ | — |
| CPU app / MySQL trung bình | ⏳ | ⏳ |

**Nhận xét:** ⏳ *(điền sau khi có số liệu. Gợi ý cách đọc:*
- *Nếu chạy cả hai instance trên cùng một máy có ít lõi CPU, thông lượng có thể không tăng, vì hai JVM tranh nhau cùng một CPU và cùng một MySQL. Lợi ích chính khi đó là tính sẵn sàng (bài failover), không phải thông lượng.*
- *Nếu nút thắt là MySQL (nhìn CPU của MySQL và số `503`), thêm instance cũng không giúp được.)*

## 4. Đánh đổi và hạn chế

- **MySQL vẫn là một điểm duy nhất** (single point of failure) và là nút thắt chung. Scale tầng ứng dụng không giúp được khi DB đã bão hòa. Bước tiếp theo sẽ là bản sao chỉ đọc (read replica) cho các truy vấn đọc, hoặc một DB có dự phòng.
- **nginx cũng là một điểm duy nhất** trong bản Compose này. Triển khai thật cần 2 load balancer, hoặc dùng load balancer của nhà cung cấp cloud.
- Tổng kết nối DB tăng theo số instance (instance × `DB_POOL_SIZE`), nên phải giữ con số này dưới `max_connections`.
