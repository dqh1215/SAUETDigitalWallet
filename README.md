# Digital Wallet System

Hệ thống Backend RESTful API cho dịch vụ Ví điện tử (môn **Kiến trúc phần mềm, UET**). Ứng dụng theo **Hexagonal Architecture**: lõi nghiệp vụ (`domain` và `application`) không phụ thuộc framework hay database.

Ở **Pha 2**, nhóm cải tiến hệ thống do một nhóm khác xây dựng ở Pha 1, theo hai hướng:
- **Tiền phải đúng dưới tải đồng thời (I1–I5):** idempotency, cập nhật số dư nguyên tử, phân trang lịch sử, nhiều ví, xử lý lỗi và bảo mật.
- **Kiến trúc triển khai (I6–I8):** nginx cân bằng tải trước 2 instance stateless, rate limiting với bộ đếm dùng chung trên Redis, và Redis cache-aside cho các API đọc mà không bao giờ hiển thị số dư cũ.

> **Kết quả chính:** lỗi `409 Conflict` **1.119 → 0**; thông lượng stress test 30 phút **+60%** trên cùng phần cứng; **0** lần trừ tiền hai lần và **0** lần chi vượt số dư trên **688.387** giao dịch (kiểm toán trực tiếp MySQL); truy vấn lịch sử **52 ms → 0,44 ms**; **280** test và **60** assertion end-to-end đều đạt; ứng dụng chạy 2 instance sau nginx, có rate limit và cache Redis.

---

## 1. Công nghệ sử dụng

- **Ngôn ngữ & nền tảng:** Java 21, Spring Boot 4.0.8, Gradle.
- **Lưu trữ:** MySQL 8.4 (Spring Data JPA / Hibernate, HikariCP); Redis 7 (rate limit, cache đọc; Lettuce).
- **Hạ tầng:** nginx 1.27 (load balancer), 2 instance ứng dụng.
- **Mapper, API & tiện ích:** MapStruct 1.6.3, Lombok, OpenAPI (`springdoc-openapi` 3.1.0), JJWT 0.12.6.
- **Kiểm thử:** JUnit 5, Mockito, MockMvc, tích hợp với MySQL thật, Postman/Newman (end-to-end), k6 (tải, chạy trên Kaggle CPU).
- **Đóng gói:** Docker (multi-stage build), Docker Compose, Makefile.

---

## 2. Kiến trúc hệ thống (Pha 2)

Giữ nguyên **Hexagonal Architecture (Ports & Adapters)**. Các thành phần mới của Pha 2 (in đậm trong sơ đồ) đều nằm sau port: tầng `application` không import JPA, JDBC, Redis hay Servlet. Redis cache là một *decorator* của outbound port, nên tầng `application` hoàn toàn không biết có cache.

**Triển khai (deployment view):**

```mermaid
flowchart LR
    C[Client / k6] --> N["<b>nginx :8080</b><br/>least_conn, health, retry"]
    N --> A1["app1"]
    N --> A2["app2"]
    A1 & A2 --> M[("MySQL 8.4<br/>số dư, sổ cái, idempotency<br/>nguồn sự thật duy nhất")]
    A1 & A2 --> R[("<b>Redis 7</b><br/>bộ đếm rate limit dùng chung<br/>cache đọc (generation keys)")]
```

**Bên trong một instance:**

- Tài liệu kiến trúc chi tiết: [digitalwallet-docs/architecture.md](digitalwallet-docs/architecture.md)
- Đọc thêm về Hexagonal Architecture: https://github.com/thombergs/buckpal | https://huynt.dev/products/kien-truc-ung-dung-web

```mermaid
flowchart LR
    Client[nginx] --> Jwt[JWT Filter]
    Jwt --> Throttle["<b>RateLimitFilter</b><br/>20 req/s/user → 429"]
    Throttle --> Controller[REST Controllers<br/>Idempotency-Key, walletId, cursor]
    Controller --> Handler[[GlobalExceptionHandler<br/>400 / 409 / 422 / 503 + Retry-After]]

    subgraph Core["Application & Domain Core"]
        direction TB
        Facade["<b>IdempotentTransactionFacade</b><br/>hash request, replay"] --> Retry["<b>RetryingExecutor</b><br/>backoff + jitter, chỉ lỗi khóa"]
        Retry --> Tx["<b>IdempotentTxExecutor</b><br/>@Transactional: key + số dư + sổ cái"]
        Tx --> Service[TransactionService<br/>khóa theo id tăng dần]
        Service --> OutPort[Outbound Ports]
    end

    Controller --> Facade

    subgraph Infra["Outbound Adapters"]
        direction TB
        Balance["<b>WalletBalanceAdapter</b><br/>UPDATE … WHERE balance >= :amt"]
        Idem["<b>IdempotencyPersistenceAdapter</b><br/>UNIQUE (user_id, key), TTL 24h"]
        History["TransactionPersistenceAdapter<br/><b>keyset UNION ALL</b>"]
        Sec[Security Adapter / JWT & BCrypt]
        Cache["<b>Caching*QueryAdapter</b><br/>decorator, cache-aside"]
        Inval["<b>ReadCacheInvalidator</b><br/>AFTER_COMMIT"]
    end

    OutPort --> Balance & Idem & History & Sec & Cache
    Balance -. WalletChangedEvent .-> Inval
    Balance & Idem & History --> MySQL[("MySQL 8.4<br/>pool 20, lock wait 5 s")]
    Cache --> MySQL
    Cache & Inval & Throttle --> Redis[("Redis")]
```

### Tóm tắt 8 cải tiến Pha 2 (I1–I8)

| Mã | Vấn đề ở Pha 1 | Giải pháp & pattern | Thuộc tính chất lượng |
| :-: | :--- | :--- | :--- |
| **I1** | Gửi lặp request (mất mạng, bấm hai lần) bị trừ tiền nhiều lần (**UC1**) | **Idempotent Receiver:** header `Idempotency-Key` bắt buộc, phạm vi theo người dùng, so khớp nội dung bằng SHA-256. Key, số dư và sổ cái commit trong **một** transaction. Request trùng đến cùng lúc vẫn nhận lại đúng giao dịch gốc | Độ tin cậy, nhất quán |
| **I2** | Đọc số dư → kiểm tra → ghi, dựa vào `@Version`: **1.119 lỗi `409`** trong stress test; nguy cơ chi vượt số dư (**UC2**) | **Atomic Compare-and-Set:** `UPDATE … WHERE balance >= :amt`. **Resource Ordering:** khóa ví theo id tăng dần, chống deadlock. **Retry + backoff/jitter**, timeout chờ khóa 5 s, pool 20, BCrypt ra ngoài transaction | Hiệu năng, sẵn sàng, nhất quán |
| **I3** | Lịch sử giao dịch trả **toàn bộ**; truy vấn `OR` quét cả bảng rồi sắp xếp | **Keyset pagination** (cursor mờ), tách `OR` thành `UNION ALL`, index `(wallet, created_at, id)` khớp thứ tự sắp xếp, điều kiện cursor dạng range | Hiệu năng, mở rộng theo dữ liệu |
| **I4** | User–Wallet 1:1 | **1:N** (VND mặc định + USD). Ràng buộc ở DB (`UNIQUE`, `CHECK`, cột sinh tự động), chặn chuyển khác loại tiền, kiểm tra quyền sở hữu ví, tương thích API Pha 1 | Khả năng mở rộng tính năng, toàn vẹn |
| **I5** | Lỗi đầu vào trả `500` kèm thông điệp nội bộ; giao dịch qua ngân hàng đã hủy liên kết; JWT secret mặc định; `ddl-auto=update` | **Centralized Exception Handling, Exception Shielding**, Load Shedding (`503` + `Retry-After`), fail-fast config (JWT secret bắt buộc, `ddl-auto=validate`), giới hạn số tiền, thống nhất UTC | Usability của API, bảo mật, sẵn sàng |
| **I6** | Chỉ một tiến trình ứng dụng: chết là ngừng dịch vụ, không scale ngang được | **Load Balancer + Stateless Service:** nginx `least_conn` trước 2 instance, health check, chuyển request sang instance còn lại, tự phân giải lại IP container. Không cần sticky session vì JWT, MySQL và Redis đều dùng chung | Sẵn sàng, khả năng mở rộng |
| **I7** | Không giới hạn request: một user chiếm tài nguyên của mọi người; không gì làm chậm dò mật khẩu | **Throttling:** 20 req/s mỗi user, 60 req/phút mỗi IP ở login/register, trả `429` + `Retry-After`. **Bộ đếm dùng chung trên Redis** (Lua `INCR`+`PEXPIRE`), đúng cả khi có nhiều instance. **Fail-open + circuit breaker** khi Redis chết | Sẵn sàng, bảo mật |
| **I8** | Mọi lượt xem số dư và ngân hàng đều truy vấn MySQL, tranh kết nối với lệnh chuyển tiền | **Cache-Aside** dạng **decorator** của outbound port. Vô hiệu hóa **sau khi commit** bằng sự kiện; **generation keys** chống race đọc–ghi; luồng chuyển tiền luôn đọc MySQL; Redis chết thì đọc thẳng DB | Hiệu năng, mở rộng (không đánh đổi nhất quán) |

---

## 3. Khởi chạy nhanh với Docker Compose

### 3.1. Chạy toàn bộ hệ thống

```bash
cp .env.example .env    # đổi mật khẩu và APP_JWT_SECRET trước khi dùng thật
make up                 # build image và chạy nginx + 2 app + MySQL + Redis
```

| Dịch vụ | Địa chỉ trên máy host | Ghi chú |
| :--- | :--- | :--- |
| **Wallet API (nginx)** | `http://localhost:8080` | Chia tải cho `dw-app1`, `dw-app2`; header `X-Upstream` cho biết instance nào xử lý. Swagger UI: `/swagger-ui.html` |
| **MySQL 8.4** | `localhost:3307` (`MYSQL_HOST_PORT`) | Container `dw-mysql`; tự chạy 4 migration khi volume còn trống |
| **Redis 7** | chỉ trong mạng Compose | Container `dw-redis`; bộ đếm rate limit và cache đọc, không lưu xuống đĩa |

Các lệnh khác: `make logs`, `make down`, `make clean` (**xóa toàn bộ dữ liệu**), `make api-test` (chạy bộ Postman bằng Newman trên stack đang chạy).

### 3.2. Migration database

MySQL chạy các file trong `digitalwallet-database/` theo thứ tự, **chỉ khi volume dữ liệu còn trống**:

| # | File | Nội dung |
| :-: | :--- | :--- |
| 1 | `digitalwallet_p1.sql` | Schema Pha 1 |
| 2 | `digitalwallet_multiwallet.sql` | Nhiều ví / loại tiền (I4) |
| 3 | `digitalwallet_p2_idempotency.sql` | Bảng `idempotency_keys` (I1) |
| 4 | `digitalwallet_p3_history_index.sql` | Index cho lịch sử phân trang (I3) |

App chạy với `ddl-auto=validate`: thiếu migration thì app **dừng ngay khi khởi động** thay vì tự sửa bảng. Với database Pha 1 đang có dữ liệu, xem [multiwallet-integration.md](digitalwallet-docs/multiwallet-integration.md) rồi chạy tiếp file 3 và 4.

### 3.3. Cấu hình

| Biến môi trường | Mặc định | Ý nghĩa |
| :--- | :---: | :--- |
| `APP_JWT_SECRET` | *(bắt buộc)* | Khóa ký JWT, tối thiểu 32 byte. Thiếu hoặc ngắn hơn thì app không khởi động |
| `APP_JWT_EXPIRATION_MS` | `86400000` | Thời hạn token (24 giờ) |
| `DB_POOL_SIZE` | `20` | Số kết nối tối đa của Hikari |
| `DB_CONNECTION_TIMEOUT_MS` | `5000` | Thời gian tối đa chờ một kết nối; quá hạn thì trả `503` kèm `Retry-After` |
| `APP_RATELIMIT_ENABLED` | `true` (Compose) | Bật rate limiting (I7) |
| `APP_RATELIMIT_USER_PER_SECOND` | `20` | Số request/giây tối đa mỗi user; `0` = tắt |
| `APP_RATELIMIT_AUTH_PER_MINUTE` | `60` | Số lần login/register mỗi IP mỗi phút; `0` = tắt (đặt `0` khi load test) |
| `APP_CACHE_ENABLED` | `true` (Compose) | Bật Redis cache đọc (I8) |
| `APP_CACHE_TTL_SECONDS` | `30` | Thời gian sống tối đa của một mục cache |
| `REDIS_HOST` / `REDIS_PORT` | `localhost` / `6379` | Redis dùng chung |

Test suite và script stress test (`30_start_app.sh`, một JVM không có Redis) mặc định **tắt** rate limit và cache, nên các số đo cũ vẫn so sánh được.

Cấu hình trong `application.properties`: `app.tx.retry.max-attempts=3`, `app.tx.retry.base-backoff-ms=20`, `app.idempotency.ttl-hours=24`; thời gian chờ khóa InnoDB 5 s.

### 3.4. Chạy test

Cần MySQL test ở cổng 3307 đã chạy đủ 4 migration (cấu hình trong `src/test/resources/application-test.properties`). Các test Redis dùng Redis ở cổng 6380 (`docker run -d --name dw-test-redis -p 6380:6379 redis:7-alpine`) và tự bỏ qua nếu không có:

```bash
cd digitalwallet-system && SPRING_PROFILES_ACTIVE=test ./gradlew test
```

---

## 4. Đặc tả chức năng & Danh mục API

Hệ thống gồm 4 nhóm nghiệp vụ chính:

```mermaid
flowchart LR
    A[Khách / Người dùng] --> B[1. Xác thực<br/>Register / Login]
    B --> C[2. Quản lý Ví<br/>VND / USD]
    C --> D[3. Liên kết Ngân hàng<br/>Link / Unlink]
    C --> E[4. Giao dịch Tài chính<br/>Topup / Withdraw / Transfer]
    E --> F[(Sổ cái Ledger<br/>Transactions)]
```

ERD Schema (Pha 2):

```mermaid
erDiagram
    USERS ||--|{ WALLETS : "owns (1:N, VND default + optional USD)"
    WALLETS ||--o{ LINKED_BANK_ACCOUNTS : "links (1:N)"
    WALLETS ||--o{ TRANSACTIONS : "source of (1:N)"
    WALLETS ||--o{ TRANSACTIONS : "target of (1:N)"
    LINKED_BANK_ACCOUNTS ||--o{ TRANSACTIONS : "funds via (1:N)"
    USERS ||--o{ IDEMPOTENCY_KEYS : "sends (1:N)"
    TRANSACTIONS |o--o| IDEMPOTENCY_KEYS : "result of"

    USERS {
        BIGINT id PK "AUTO_INCREMENT"
        VARCHAR(50) username UK "NOT NULL"
        VARCHAR(255) password_hash "BCrypt hash"
        VARCHAR(100) full_name "NOT NULL"
        VARCHAR(100) email UK "NOT NULL"
        VARCHAR(20) role "ROLE_USER"
        DATETIME(3) created_at "CURRENT_TIMESTAMP(3)"
    }

    WALLETS {
        BIGINT id PK "AUTO_INCREMENT"
        BIGINT user_id FK "NOT NULL"
        VARCHAR(30) wallet_number UK "NOT NULL"
        BIGINT balance ">= 0, minor unit (dong / cent)"
        VARCHAR(3) currency "VND, USD; UK (user_id, currency)"
        TINYINT is_default "1 only for VND; one default per user"
        VARCHAR(20) status "ACTIVE, FROZEN, CLOSED"
        BIGINT version "bumped by atomic UPDATE"
        DATETIME(3) created_at "CURRENT_TIMESTAMP(3)"
        DATETIME(3) updated_at "ON UPDATE CURRENT_TIMESTAMP(3)"
    }

    LINKED_BANK_ACCOUNTS {
        BIGINT id PK "AUTO_INCREMENT"
        BIGINT wallet_id FK "NOT NULL"
        VARCHAR(20) bank_code "NOT NULL (VD: VCB, TCB)"
        VARCHAR(100) bank_name "NOT NULL"
        VARCHAR(50) account_number_masked "NOT NULL (VD: ******6789)"
        VARCHAR(100) holder_name "NOT NULL"
        VARCHAR(20) status "ACTIVE, UNLINKED"
        DATETIME(3) linked_at "CURRENT_TIMESTAMP(3)"
        DATETIME(3) unlinked_at "NULL / DATETIME(3)"
    }

    TRANSACTIONS {
        BIGINT id PK "AUTO_INCREMENT"
        VARCHAR(36) reference_code UK "UUID v4, server-generated"
        VARCHAR(20) type "TRANSFER, TOPUP, WITHDRAW"
        BIGINT source_wallet_id FK "NULLable; idx (source, created_at, id)"
        BIGINT target_wallet_id FK "NULLable; idx (target, created_at, id)"
        BIGINT linked_bank_account_id FK "NULLable"
        BIGINT amount "> 0"
        VARCHAR(255) description "NULLable"
        DATETIME(3) created_at "CURRENT_TIMESTAMP(3)"
    }

    IDEMPOTENCY_KEYS {
        BIGINT id PK "AUTO_INCREMENT"
        BIGINT user_id "NOT NULL; UK (user_id, idem_key)"
        VARCHAR(64) idem_key "client UUID (Idempotency-Key)"
        CHAR(64) request_hash "SHA-256 of normalized request"
        BIGINT transaction_id FK "result to replay"
        DATETIME(3) created_at "CURRENT_TIMESTAMP(3)"
        DATETIME(3) expires_at "created_at + 24h; cleaned hourly"
    }
```

- SwaggerAPI: https://vllddlvh.github.io/SAUETDigitalWallet/digitalwallet-docs/swaggerAPI/
- API Contract (đầy đủ request/response, mã lỗi): [digitalwallet-docs/apicontract.md](digitalwallet-docs/apicontract.md)
- Business docs: [digitalwallet-docs/business.md](digitalwallet-docs/business.md)
- Database docs: [digitalwallet-docs/dbanalysis.md](digitalwallet-docs/dbanalysis.md)

### 4.1. Xác thực & Tài khoản (`/api/v1/auth`)

| Phương thức | Endpoint                | Quyền hạn | Mô tả                                                                                  |
| :---------- | :---------------------- | :-------- | :------------------------------------------------------------------------------------- |
| `POST`      | `/api/v1/auth/register` | Public    | Đăng ký tài khoản mới; tự động khởi tạo ví chính (số dư `0 VND`, trạng thái `ACTIVE`). |
| `POST`      | `/api/v1/auth/login`    | Public    | Đăng nhập bằng `username` / `password`, trả về JWT Access Token (Bearer).              |

### 4.2. Quản lý Ví điện tử (`/api/v1/wallets`)

| Phương thức | Endpoint               | Quyền hạn     | Mô tả                                                                 |
| :---------- | :--------------------- | :------------ | :-------------------------------------------------------------------- |
| `GET`       | `/api/v1/wallets`      | Authenticated | Danh sách ví của người dùng (ví mặc định VND đứng đầu).              |
| `POST`      | `/api/v1/wallets`      | Authenticated | Tạo ví mới theo `currency` (`VND`/`USD`), tối đa một ví mỗi loại tiền. |
| `GET`       | `/api/v1/wallets/{id}` | Authenticated | Chi tiết một ví của người dùng (`404` nếu không thuộc người dùng).    |
| `GET`       | `/api/v1/wallets/me`   | Authenticated | Ví mặc định (giữ tương thích Pha 1).                                  |

### 4.3. Liên kết Ngân hàng (`/api/v1/linked-banks`)

Cả ba endpoint nhận `?walletId=` tùy chọn để chọn ví (mặc định ví VND).

| Phương thức | Endpoint                    | Quyền hạn     | Mô tả                                                                          |
| :---------- | :-------------------------- | :------------ | :----------------------------------------------------------------------------- |
| `POST`      | `/api/v1/linked-banks`      | Authenticated | Liên kết tài khoản ngân hàng (chỉ lưu số tài khoản đã che `account_number_masked`). |
| `GET`       | `/api/v1/linked-banks`      | Authenticated | Lấy danh sách các tài khoản ngân hàng đang kích hoạt (`ACTIVE`) của ví.         |
| `DELETE`    | `/api/v1/linked-banks/{id}` | Authenticated | Hủy liên kết tài khoản ngân hàng (Soft-delete: cập nhật trạng thái `UNLINKED`). |

### 4.4. Giao dịch Tài chính (`/api/v1/transactions`)

Các endpoint nhận `?walletId=` tùy chọn. Ba lệnh `POST` **bắt buộc header `Idempotency-Key`** (UUID): gửi lại cùng key + cùng body trả lại đúng kết quả cũ (header `Idempotent-Replayed: true`) mà không trừ tiền lần nữa.

| Phương thức | Endpoint                         | Quyền hạn     | Mô tả                                                                      |
| :---------- | :------------------------------- | :------------ | :------------------------------------------------------------------------- |
| `POST`      | `/api/v1/transactions/topup`    | Authenticated | Nạp tiền từ tài khoản ngân hàng liên kết (đang `ACTIVE`) vào ví.           |
| `POST`      | `/api/v1/transactions/withdraw` | Authenticated | Rút tiền từ ví về tài khoản ngân hàng liên kết; không bao giờ để số dư âm. |
| `POST`      | `/api/v1/transactions/transfer` | Authenticated | Chuyển tiền sang ví khác cùng loại tiền theo `targetWalletNumber`.          |
| `GET`       | `/api/v1/transactions`          | Authenticated | Lịch sử giao dịch của ví, mới nhất trước, phân trang `?limit=&cursor=`.    |

### 4.5. Mã lỗi

Body lỗi có dạng `{timestamp, status, error, message, path, errors}`; client phân loại bằng HTTP status.

| Status | Khi nào | Client nên làm gì |
| :-: | :--- | :--- |
| `400` | Validation, JSON sai, thiếu hoặc sai `Idempotency-Key`, thiếu tiền, ví hoặc ngân hàng không hoạt động, khác loại tiền, `limit`/`cursor` sai | Sửa request |
| `401` | Thiếu hoặc sai JWT, sai mật khẩu | Đăng nhập lại |
| `404` | Ví, ví đích hoặc liên kết không tồn tại hay không thuộc người gọi | — |
| `409` | Trùng username, email hoặc loại ví; request cùng key đang xử lý; tranh chấp khóa sau khi đã tự thử lại | Có `Retry-After`: gửi lại **cùng key, cùng body** |
| `422` | `Idempotency-Key` đã dùng cho một request khác | Dùng key mới |
| `429` | Vượt giới hạn tần suất (20 req/s mỗi user; 60 login/register mỗi phút mỗi IP) | Chờ `Retry-After` rồi gửi lại |
| `503` | Server tạm quá tải (hết kết nối DB) | Có `Retry-After`: gửi lại **cùng key, cùng body** |
| `500` | Lỗi không lường trước; `message` luôn là `Internal server error` | Báo lỗi |

---

## 5. Kết quả & Đánh giá Pha 2

Mỗi cải tiến có một báo cáo riêng gồm: thay đổi so với Pha 1, cách đo, số liệu trước/sau, nhận xét, đánh đổi và hạn chế.

| Cải tiến | Nội dung đánh giá | Kết quả chính (Trước → Sau) | Báo cáo chi tiết |
| :-: | :--- | :--- | :--- |
| **I1** | Idempotency-Key (UC1) | 20 request song song cùng key: **20 → 1** giao dịch, 19 request nhận lại đúng giao dịch gốc (0 lỗi)<br/>Stress 30 phút: `duplicate_charged` **0**; giao dịch khớp 1:1 với key (688.387) | [i1-idempotency.md](digitalwallet-docs/phase2/i1-idempotency.md) |
| **I2** | Cập nhật số dư nguyên tử (UC2) | Lỗi `409`: **1.119 → 0**<br/>Tổng request trong 30 phút: **315.555 → 505.192 (+60,1%)**<br/>`double_spend` **0**; số dư 100, hai lệnh 60 song song → đúng 1 thành công | [i2-concurrency.md](digitalwallet-docs/phase2/i2-concurrency.md) |
| **I3** | Phân trang keyset & index | Lịch sử của ví có 20.000 giao dịch: **52,2 ms → 0,44 ms** trong MySQL; số dòng đọc **200.000 → 42**; trang sâu nhanh như trang đầu | [i3-history-pagination.md](digitalwallet-docs/phase2/i3-history-pagination.md) |
| **I4** | Nhiều ví VND/USD | Stress `v2`: 1.300 ví, 359.511 giao dịch, **0** ví âm, **0** lệch sổ cái; chuyển VND→USD bị chặn | [i4-multi-wallet.md](digitalwallet-docs/phase2/i4-multi-wallet.md) |
| **I5** | Xử lý lỗi, vận hành, bảo mật | 5/5 ca FAIL của baseline Pha 1 đã sửa (`500`/`200` → `400`); **280/280** test; Newman **60/60** assertion | [i5-reliability-security.md](digitalwallet-docs/phase2/i5-reliability-security.md) |
| **I6** | nginx + 2 instance | Tắt 1 instance: **20/20** request vẫn thành công, Newman **60/60**; k6 `smoke` `v2` qua nginx **973/973** check<br/>Thông lượng 1 vs 2 instance, lỗi khi failover dưới tải: ⏳ | [i6-horizontal-scaling.md](digitalwallet-docs/phase2/i6-horizontal-scaling.md) |
| **I7** | Rate limiting dùng chung | 60 request dồn từ 1 user qua 2 instance: **20 × `200` / 40 × `429`** (giới hạn đúng toàn hệ thống); Redis chết: request vẫn qua, khoảng 6 ms<br/>p95 của user bình thường khi có kẻ lạm dụng: ⏳ | [i7-rate-limiting.md](digitalwallet-docs/phase2/i7-rate-limiting.md) |
| **I8** | Redis cache đọc | 200 vòng ghi rồi đọc ngay qua 2 instance: **0** lần đọc ra số dư cũ; test race đọc–ghi đạt; khoảng 80% hit ở smoke<br/>p95 đọc và số truy vấn MySQL bật/tắt cache: ⏳ | [i8-read-cache.md](digitalwallet-docs/phase2/i8-read-cache.md) |

Các ô ⏳ được điền từ load test theo [loadtest-plan-i6-i8.md](digitalwallet-docs/phase2/loadtest-plan-i6-i8.md). Plan này đo A/B trên cùng một bản build, chỉ đổi cờ cấu hình hoặc số instance.

### 5.1. Stress test Pha 1 vs Pha 2

![Stress test 30 phút: Pha 1 vs Pha 2](digitalwallet-docs/phase2/figures/i2-stress.png)

Cùng kịch bản tăng tải 10 bậc trong 30 phút (tới 600 VU / 1.000 RPS), `--seed 42`, cùng loại máy Kaggle. `v1` là workload của Pha 1 (có thêm `Idempotency-Key`). `v2` thêm ví USD, gửi lặp (UC1) và chi song song (UC2).

| Phiên bản / Kịch bản | Hạ tầng | Tổng request | RPS | Thành công | `p50 / p95` (ms) | Lỗi `409` | Kiểm toán DB thực |
| :-- | :-- | --: | --: | --: | --: | --: | :-- |
| **Pha 1** (`stress`, `v1`) | 1 máy Kaggle | 315.555 | ~175 | 99,65% | - | **1.119** | 0 vi phạm *(báo cáo Pha 1)* |
| **Pha 2** (`smoke`, `v2`) | 2 máy (Ngrok) | 939 | 5,25 | **100%** | 92,8 / 152,8 | **0** | 0 vi phạm trên k6 |
| **Pha 2** (`load` 10 phút, `v1`) | 2 máy (Ngrok) | 29.242 | 48,82 | 98,64% *(397 lỗi kết nối Ngrok)* | 83,7 / 113,3 | **0** | 0 vi phạm trên k6 |
| **Pha 2** (`stress`, `v1`) | 1 máy Kaggle | **505.192** *(+60,1%)* | **280,20** | **99,998%** | 1.279 / 2.823 | **0** | **0** (328.876 GD, 700 ví) |
| **Pha 2** (`stress`, `v2`) | 1 máy Kaggle | **636.156** | **353,22** | **99,9994%** | 913,7 / 2.216 | **0** | **0** (359.511 GD, 1.300 ví) |

**Nhận xét:**
- **Lỗi 409 biến mất là nhờ thiết kế, không phải nhờ thêm phần cứng.** Pha 1 từ chối mọi request đến sau trên cùng một ví. Pha 2 cho chúng chờ khóa dòng rồi xử lý đúng.
- **Thông lượng tăng vì không còn làm lại.** Mỗi lệnh chỉ cần một câu `UPDATE`; không còn lượt bị `409` rồi client phải gửi lại.
- **Độ trễ cao ở đỉnh (p95 2,2–2,8 s) là do CPU bão hòa.** k6 và app chạy chung một máy (CPU tối đa 100%). Khi tách 2 máy ở bài `load`, p95 là 113 ms. Bài stress phải chạy trên 1 máy vì Ngrok Free cắt 59% kết nối ở tải cao.
- **9 + 4 request lỗi** ở đỉnh 1.000 RPS là do hết kết nối DB. Từ PR #33 các request này nhận `503` kèm `Retry-After` thay vì `500`.

Báo cáo tải đầy đủ (biểu đồ CPU, RAM, luồng MySQL, cách tái lập): [Report_v2.md](digitalwallet-docs/stress-test/Report_v2.md). Hướng dẫn chạy: [digitalwallet-stress-test/README.md](digitalwallet-stress-test/README.md).

### 5.2. Biểu đồ stress test Pha 2

![Pha 2 Stress V2 - Tổng quan kết quả|303](digitalwallet-docs/stress-test/figures/results/results_phase2/stress_v2/plots/pie_overall.png)
![Pha 2 Stress V2 - Thành công theo giây](digitalwallet-docs/stress-test/figures/results/results_phase2/stress_v2/plots/count_success.png)
![Pha 2 Stress V1 - Thất bại theo giây](digitalwallet-docs/stress-test/figures/results/results_phase2/stress_v1/plots/count_failure.png)
![Pha 2 Stress V1 - CPU](digitalwallet-docs/stress-test/figures/results/results_phase2/stress_v1/plots/system_cpu.png)
![Pha 2 Stress V2 - MySQL Threads](digitalwallet-docs/stress-test/figures/results/results_phase2/stress_v2/plots/system_mysql_threads.png)

### 5.3. Kiểm thử chức năng

| Bộ kiểm thử | Phạm vi | Kết quả |
| :--- | :--- | :--- |
| JUnit | Unit, endpoint (MockMvc), tích hợp MySQL thật (đồng thời UC1/UC2, phân trang, tầng lưu trữ), tích hợp Redis thật (rate limit dùng chung, cache, race đọc–ghi) | **280 / 280 PASS** |
| Newman | 42 request end-to-end trên Docker stack thật | **60 / 60 assertion** |
| Benchmark truy vấn lịch sử | `EXPLAIN ANALYZE`, 200.000 giao dịch | [digitalwallet-docs/phase2/bench/](digitalwallet-docs/phase2/bench/) |

Chi tiết từng ca: [endpoint-test-results.md](digitalwallet-docs/testing/endpoint-test-results.md).

### 5.4. Mốc Pha 1 (trước cải tiến)

Bài Stress Test Pha 1 chạy trong 30 phút, tăng tải qua 10 bậc (mỗi bậc thêm 200 tài khoản và 100 RPS) với tổng cộng **315,555 requests**.

| Chỉ số        | Số lượng | Tỷ lệ  | Nhận xét                                                   |
| :------------ | :------- | :----- | :--------------------------------------------------------- |
| Tổng request  | 315,555  | 100%   | 10 bậc tăng tải liên tục trong 30 phút                     |
| Thành công    | 314,436  | 99.65% | Hệ thống duy trì thông lượng ổn định                       |
| Thất bại      | 1,119    | 0.35%  | 100% là `409 Conflict` ở API `transfer` do tranh chấp khóa |
| Vi phạm số dư | 0        | 0.00%  | Toàn vẹn dữ liệu tuyệt đối, không xảy ra sai lệch số dư    |

**Biểu đồ Pha 1:**
![Phân bố kết quả tổng thể|303](digitalwallet-docs/stress-test/figures/results/results_final/stress/plots/pie_overall.png)
![Số lượng request thành công](digitalwallet-docs/stress-test/figures/results/results_final/stress/plots/count_success.png)
![Số lượng request thất bại](digitalwallet-docs/stress-test/figures/results/results_final/stress/plots/count_failure.png)
![Mức độ sử dụng CPU](digitalwallet-docs/stress-test/figures/results/results_final/stress/plots/system_cpu.png)
![Mức độ sử dụng RAM](digitalwallet-docs/stress-test/figures/results/results_final/stress/plots/system_ram.png)
![Luồng thực thi MySQL](digitalwallet-docs/stress-test/figures/results/results_final/stress/plots/system_mysql_threads.png)

---

## 6. Hạn chế & Hướng phát triển

| Hạn chế | Hướng xử lý |
| :--- | :--- |
| Bài stress chạy k6 chung máy với app, mỗi cấu hình chạy một lượt | Tách k6 sang máy hoặc lõi CPU riêng (ghim CPU), chạy nhiều lượt rồi lấy trung vị |
| Một ví "nóng" nhận rất nhiều lệnh cùng lúc vẫn bị xử lý tuần tự (khóa dòng là cố ý) | Hàng đợi theo ví (Queue-Based Load Leveling), chấp nhận xử lý bất đồng bộ và đổi hợp đồng API sang `202` + tra trạng thái |
| MySQL vẫn là một điểm duy nhất và là nút thắt chung của 2 instance | Read replica cho các truy vấn đọc, DB có dự phòng; nginx cũng cần dự phòng khi triển khai thật |
| Chưa có metrics và giám sát tập trung | Actuator + Prometheus/Grafana: theo dõi p95, số kết nối Hikari đang dùng, tỉ lệ `409`/`429`/`503`, tỉ lệ cache hit |
| Migration chạy bằng script init của MySQL | Flyway để quản lý phiên bản schema |
| Rate limit dùng cửa sổ cố định (cho phép tối đa gấp đôi giới hạn ở ranh giới hai cửa sổ) | Sliding window hoặc token bucket bằng Lua trên Redis |

---

## 7. Đề bài Pha 2 (gợi ý từ nhóm Pha 1)

- Phase 2 - suggestion: [digitalwallet-docs/phase2_suggestion](digitalwallet-docs/phase2_suggestion.md)
### 7.1. Về Business

- Thay đổi quan hệ giữa User và Wallet thành 1 - N để một User có thể quản lý nhiều ví (ví USD, VNĐ,...)
### 7.2. Về một số use-cases liên quan tới race condition

- Use-case 1: Khi yêu cầu data từ frontend được gửi nhiều lần, back-end trả về kết quả giống nhau cho những request này. Vậy vấn đề mình gợi ý để các bạn giải quyết là làm sao cho khi thanh toán được khởi tạo, hệ thống payment cần trừ tiền đúng 1 lần để sao cho một message với cùng một nội dung thì được gửi đúng 1 lần tới user.
- Use-case 2: Số dư hiện tại của User là N, User thực hiện cùng lúc hai request chuyển tiền với lần lượt số tiền là A và B (A + B > N). Cả hai request đều đọc số dư N trước khi bất kỳ request nào cập nhật dữ liệu ==> Cả hai đều nghĩ giao dịch hợp lệ. Vậy các bạn phải giải quyết vấn đề nếu một trong hai transaction thành công trước thì transaction còn lại phải bị từ chối.
