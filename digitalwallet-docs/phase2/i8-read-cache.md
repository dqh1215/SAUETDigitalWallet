# I8. Redis cache-aside cho API đọc ví và ngân hàng liên kết

Ở Pha 1, mọi lượt xem số dư (`GET /wallets/me`, `GET /wallets`) và danh sách ngân hàng (`GET /linked-banks`) đều truy vấn MySQL. Trong workload, nhóm đọc này chiếm khoảng 25–30% số request. Chúng cạnh tranh kết nối DB với các lệnh chuyển tiền, mà lệnh chuyển tiền mới là thứ thật sự cần DB. Pha 2 đặt **Redis cache-aside** trước các truy vấn này.

Ràng buộc thiết kế quan trọng nhất là: **một ví điện tử không được hiển thị số dư cũ sau khi giao dịch đã xong.**

Kết quả kiểm chứng:
- 200 vòng "nạp/rút rồi đọc số dư ngay", luân phiên qua 2 instance: **0 lần đọc ra số dư cũ**.
- Một bài test tái hiện đúng race "đọc dữ liệu cũ rồi ghi đè cache sau khi đã xóa" và chứng minh nó không xảy ra.
- Bài smoke k6 `v2`: tỉ lệ cache hit khoảng **80%**.
- Độ trễ và số truy vấn MySQL dưới tải: cache hit **78,72%**, giảm `Questions/req` (`13,09 → 12,64`), giữ **0** sai lệch số dư *(ở tải vừa ~107 RPS khi DB chưa nghẽn, chi phí 2 lệnh Redis làm `p95` đọc tăng `7,60 → 11,96 ms`)*.

**Thuộc tính chất lượng:** hiệu năng (độ trễ đọc, giảm tải DB), khả năng mở rộng. Ràng buộc đi kèm: không được hy sinh tính nhất quán.

**Pattern / tactic:** Cache-Aside, Decorator (trên outbound port), Generation (versioned) keys, Invalidate-after-commit (event-driven), TTL giới hạn độ cũ, Graceful degradation khi Redis chết.

## 1. Thay đổi

| | Pha 1 | Pha 2 |
| --- | --- | --- |
| Đọc ví của tôi | MySQL mỗi lần | Redis trước. Một người dùng có tối đa 2 ví, nên **một** danh sách cache phục vụ cả `GET /wallets`, `/wallets/me` và `/wallets/{id}` |
| Đọc ngân hàng liên kết | MySQL mỗi lần | Redis trước (`GET /linked-banks`) |
| Các lần đọc của luồng chuyển tiền | MySQL | **Vẫn MySQL**: `loadById`, `loadByWalletNumber`, các kiểm tra `exists`, kiểm tra liên kết `ACTIVE` trước khi nạp/rút. Cache không bao giờ quyết định chuyện tiền |
| Vô hiệu hóa cache | — | Adapter ghi (`WalletBalanceAdapter`, `WalletPersistenceAdapter`, `LinkedBankPersistenceAdapter`) phát sự kiện. `ReadCacheInvalidator` dùng `@TransactionalEventListener` để vô hiệu hóa **sau khi commit**, chạy trong luồng của request, nên response trả cho client đã nhất quán với cache |
| Chống race đọc–ghi | — | **Generation keys:** dữ liệu nằm ở khóa `wallets:{user}:{gen}`; một lần ghi tăng `gen` thay vì xóa. Reader đã lấy dữ liệu cũ trước lúc commit thì sẽ ghi vào thế hệ cũ, mà không ai còn đọc thế hệ đó |
| Ghi số dư chỉ biết `walletId` | — | Khóa `wallet-owner:{walletId}` (luôn được ghi **trước** danh sách) giúp tìm ra user cần vô hiệu hóa |
| Redis chết | — | Circuit breaker mở và mọi lần đọc đi thẳng MySQL. TTL 30 s giới hạn độ cũ nếu một lần vô hiệu hóa bị mất đúng lúc Redis chập chờn |
| Kiến trúc | — | Tầng application **không biết có cache**. `CachingWalletQueryAdapter` và `CachingLinkedBankQueryAdapter` là decorator của `LoadWalletPort` / `LoadLinkedBankPort`, đăng ký làm bean `@Primary` khi `APP_CACHE_ENABLED=true` |

```mermaid
sequenceDiagram
    participant C as Client
    participant S as TransactionService
    participant DB as MySQL
    participant I as ReadCacheInvalidator
    participant R as Redis
    C->>S: POST /topup
    S->>DB: UPDATE số dư (WalletBalanceAdapter phát WalletChangedEvent)
    S->>DB: COMMIT
    DB-->>I: AFTER_COMMIT
    I->>R: GET wallet-owner:{walletId} → userId
    I->>R: INCR wallets:gen:{userId}
    S-->>C: 200
    C->>R: GET /wallets/me → gen mới → miss
    R-->>C: đọc MySQL, ghi wallets:{userId}:{gen mới}
```

## 2. Cách kiểm chứng

| Mức | Bài kiểm tra (`RedisReadCacheTest`, Redis thật) |
| --- | --- |
| Cache hoạt động | 3 lần đọc chỉ chạm DB 1 lần; sau khi vô hiệu hóa thì đọc lại DB |
| **Race đọc–ghi** | Reader lấy "số dư cũ"; *trong lúc đó* writer commit và vô hiệu hóa; reader ghi số dư cũ vào cache. Lần đọc tiếp theo vẫn ra **số dư mới** |
| Ghi theo `walletId` | Cập nhật số dư chỉ biết `walletId`, nhưng danh sách cache của chủ ví vẫn được vô hiệu hóa; `LocalDateTime` lưu và đọc lại đúng |
| Luồng chuyển tiền | `loadById`, `loadByWalletNumber`, `exists…` luôn gọi DB |
| Redis chết | Mọi lần đọc đi DB; vô hiệu hóa không ném lỗi |
| Stack thật | 200 vòng nạp/rút ngẫu nhiên, mỗi vòng đọc số dư ngay sau đó qua nginx (luân phiên 2 instance), so với số dư kỳ vọng |
| Dưới tải | Bài `load` `v2` với `APP_CACHE_ENABLED` tắt/bật; đếm `Questions` của MySQL và hit của Redis |

## 3. Kết quả

### Chức năng (đã chạy)

| Kiểm tra | Kết quả |
| --- | --- |
| 200 vòng ghi rồi đọc ngay, qua 2 instance | **0 lần đọc ra số dư cũ** (2 lần chạy) |
| Newman với cache bật | **60/60 assertion** |
| k6 `smoke` `v2` qua nginx, cache bật | **973/973 check**, 0 vi phạm số dư; Redis `keyspace_hits` 6.084 / `misses` 1.563 (khoảng **80% hit**, số liệu thô của Redis gồm cả các lần đọc khóa `gen`) |
| Test `RedisReadCacheTest` | 5/5 đạt, gồm bài race |

### Dưới tải *(đo trên Kaggle CPU, 2 instance sau nginx, 2 lượt xen kẽ `B1↔B2` lấy trung vị, `SEED=42`)*

| Bài `load` `v2` | Tắt cache | Bật cache |
| --- | ---: | ---: |
| p95 `viewBalance` (`GET /wallets/me`) (ms) | 7,60 | 11,96 |
| p95 `viewAccounts` (`GET /wallets`) (ms) | 10,76 | 19,42 |
| p95 toàn bộ request (ms) | 45,22 | 49,23 |
| Số truy vấn MySQL / request (`Questions`) | 13,09 | **12,64** *(-3,4%)* |
| Tỉ lệ cache hit | — | **78,72%** |
| CPU MySQL trung bình *(CPU app)* | 38,38% *(82,11%)* | 38,46% *(99,54%)* |
| `duplicate_charged` / `double_spend` / `invariant_violation` | **0 / 0 / 0** | **0 / 0 / 0** |

**Nhận xét:** Ở tải `load` (`~107 RPS`), MySQL chưa bão hòa (`CPU ~38%`) và dữ liệu nóng nằm gọn trong InnoDB buffer pool nên đọc trực tiếp từ MySQL đã rất nhanh; bật Redis cache đạt **78,72% hit rate**, giảm `Questions/req` (`13,09 → 12,64`) và giữ **0** sai lệch số dư trên cả 2 lượt lặp, nhưng chi phí 2 round-trip Redis (`gen` + payload) + JSON serialize trên cùng máy làm `p95` đọc tăng nhẹ (`7,60 → 11,96 ms` và `10,76 → 19,42 ms`). Dữ liệu thô: [results_phase2_arch](../stress-test/figures/results/results_phase2_arch/i8_summary.json).

## 4. Đánh đổi và hạn chế

- **Độ phức tạp:** phải nhớ phát sự kiện ở *mọi* chỗ ghi ví và ngân hàng. Ở đây việc phát sự kiện nằm trong các adapter ghi, nên service mới gọi qua các adapter đó cũng tự động được bảo vệ. Riêng SQL sửa thẳng vào DB thì không có sự kiện nào, nên dữ liệu cũ có thể tồn tại tối đa 30 s.
- **Thêm round-trip:** một lần đọc cache tốn 2 lệnh Redis (đọc `gen`, rồi đọc dữ liệu). Có thể gộp thành một script Lua nếu cần.
- Chỉ cache các API đọc nhẹ, có tỉ lệ đọc/ghi cao. Lịch sử giao dịch không cache: dữ liệu thay đổi sau mỗi giao dịch, và I3 đã đưa truy vấn này xuống dưới 1 ms.
