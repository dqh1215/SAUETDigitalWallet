# Digital Wallet System

Hệ thống Backend RESTful API cho dịch vụ Ví điện tử. Ứng dụng triển khai theo Hexagonal Architecture, đảm bảo tính độc lập giữa Business và Infrastructure.

---

## 1. Công nghệ sử dụng

- **Ngôn ngữ & Nền tảng:** Java, Spring Boot.
- **Lưu trữ & ORM:** MySQL, Spring Data JPA, Hibernate.
- **Mapper & Utilities:** MapStruct, Lombok.
- **API:** OpenAPI.
- **Kiểm thử:** JUnit, Mockito.
- **Đóng gói:** Docker.

---

## 2. Kiến trúc hệ thống

Dự án áp dụng Hexagonal Architecture: Business core (`Domain` & `Application`) nằm ở trung tâm, không phụ thuộc vào Framework hay Database. Mọi giao tiếp của Business và Infrastructure đều thông qua Ports và Adapters.
- Architecture docs: [digitalwallet-docs/architecture](digitalwallet-docs/architecture.md)
- Đọc thêm về Hexagonal Architecture: https://github.com/thombergs/buckpal | https://huynt.dev/products/kien-truc-ung-dung-web

```mermaid
flowchart LR
    subgraph DrivingAdapters["Inbound Adapters (Web / REST)"]
        Client[HTTP Client / Swagger] --> Controller[REST Controllers]
        Controller --> InPort[Inbound Ports / UseCases]
    end

    subgraph ApplicationCore["Core"]
        direction TB
        InPort --> AppService[Application Services]
        AppService --> DomainModel[Domain Models & Rules]
        AppService --> OutPort[Outbound Ports / SPI]
    end

    subgraph DrivenAdapters["Outbound Adapters (Hạ tầng)"]
        OutPort --> PersistenceAdapter[Persistence Adapter / JPA]
        OutPort --> SecurityAdapter[Security Adapter / JWT]
        PersistenceAdapter --> Database[(MySQL Database)]
    end
```

---

## 3. Đặc tả chức năng & Danh mục API

Hệ thống tập trung vào 4 nhóm nghiệp vụ chính:

```mermaid
flowchart LR
    A[Khách / Người dùng] --> B[1. Xác thực<br/>Register / Login]
    B --> C[2. Quản lý Ví<br/>Số dư / Trạng thái]
    C --> D[3. Liên kết Ngân hàng<br/>Link / Unlink]
    C --> E[4. Giao dịch Tài chính<br/>Topup / Withdraw / Transfer]
    E --> F[(Sổ cái Ledger<br/>Transactions)]
```

ERD Schema:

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
- API-Contract: [digitalwallet-docs/apicontract](digitalwallet-docs/apicontract.md)
- Business docs: [digitalwallet-docs/business](digitalwallet-docs/business.md)
- Database docs: [digitalwallet-docs/dbanalysis](digitalwallet-docs/dbanalysis.md)

### 3.1. Xác thực & Tài khoản (`/api/v1/auth`)

| Phương thức | Endpoint                | Quyền hạn | Mô tả                                                                                  |
| :---------- | :---------------------- | :-------- | :------------------------------------------------------------------------------------- |
| `POST`      | `/api/v1/auth/register` | Public    | Đăng ký tài khoản mới; tự động khởi tạo ví chính (số dư `0 VND`, trạng thái `ACTIVE`). |
| `POST`      | `/api/v1/auth/login`    | Public    | Đăng nhập bằng `username` / `password`, trả về JWT Access Token (Bearer).              |

### 3.2. Quản lý Ví điện tử (`/api/v1/wallets`)

| Phương thức | Endpoint               | Quyền hạn     | Mô tả                                                                 |
| :---------- | :--------------------- | :------------ | :-------------------------------------------------------------------- |
| `GET`       | `/api/v1/wallets`      | Authenticated | Danh sách ví của người dùng (ví mặc định VND đứng đầu).              |
| `POST`      | `/api/v1/wallets`      | Authenticated | Tạo ví mới theo `currency` (`VND`/`USD`), tối đa một ví mỗi loại tiền. |
| `GET`       | `/api/v1/wallets/{id}` | Authenticated | Chi tiết một ví của người dùng (`404` nếu không thuộc người dùng).    |
| `GET`       | `/api/v1/wallets/me`   | Authenticated | Ví mặc định (giữ tương thích Pha 1).                                  |

### 3.3. Liên kết Ngân hàng (`/api/v1/linked-banks`)

Cả ba endpoint nhận `?walletId=` tùy chọn để chọn ví (mặc định ví VND).

| Phương thức | Endpoint                    | Quyền hạn     | Mô tả                                                                          |
| :---------- | :-------------------------- | :------------ | :----------------------------------------------------------------------------- |
| `POST`      | `/api/v1/linked-banks`      | Authenticated | Liên kết tài khoản ngân hàng (chỉ lưu số tài khoản đã che `account_number_masked`). |
| `GET`       | `/api/v1/linked-banks`      | Authenticated | Lấy danh sách các tài khoản ngân hàng đang kích hoạt (`ACTIVE`) của ví.         |
| `DELETE`    | `/api/v1/linked-banks/{id}` | Authenticated | Hủy liên kết tài khoản ngân hàng (Soft-delete: cập nhật trạng thái `UNLINKED`). |

### 3.4. Giao dịch Tài chính (`/api/v1/transactions`)

Các endpoint nhận `?walletId=` tùy chọn. Ba lệnh `POST` **bắt buộc header `Idempotency-Key`** (UUID): gửi lại cùng key + cùng body trả lại đúng kết quả cũ (header `Idempotent-Replayed: true`) mà không trừ tiền lần nữa.

| Phương thức | Endpoint                         | Quyền hạn     | Mô tả                                                                      |
| :---------- | :------------------------------- | :------------ | :------------------------------------------------------------------------- |
| `POST`      | `/api/v1/transactions/topup`    | Authenticated | Nạp tiền từ tài khoản ngân hàng liên kết (đang `ACTIVE`) vào ví.           |
| `POST`      | `/api/v1/transactions/withdraw` | Authenticated | Rút tiền từ ví về tài khoản ngân hàng liên kết; không bao giờ để số dư âm. |
| `POST`      | `/api/v1/transactions/transfer` | Authenticated | Chuyển tiền sang ví khác cùng loại tiền theo `targetWalletNumber`.          |
| `GET`       | `/api/v1/transactions`          | Authenticated | Lịch sử giao dịch của ví, mới nhất trước, phân trang `?limit=&cursor=`.    |


---
## 4. Kiểm thử tải

- **Báo cáo Pha 2 (Stress Test V2):** [digitalwallet-docs/stress-test/Report_v2.md](digitalwallet-docs/stress-test/Report_v2.md)
- **Báo cáo Pha 1 (mốc đối chứng):** [digitalwallet-docs/stress-test/Report.md](digitalwallet-docs/stress-test/Report.md)
- **Hướng dẫn thiết lập:** [digitalwallet-stress-test/README.md](digitalwallet-stress-test/README.md)

### 4.1. So sánh kết quả kiểm thử tải Pha 1 vs Pha 2 (`--seed 42`)

| Phiên bản / Kịch bản | Hạ tầng | Tổng request | RPS | Thành công | `p50 / p95` (ms) | Lỗi `409` | Kiểm toán DB thực (`full_dump.sql`) |
| :-- | :-- | --: | --: | --: | --: | --: | :-- |
| **Pha 1** (`stress`, `v1`) | 1 máy Kaggle | 315,555 | ~175 | 99.65% | - | **1,119** | 0 vi phạm *(báo cáo Pha 1)* |
| **Pha 2** (`smoke`, `v2`) | 2 máy (Ngrok) | 939 | 5.25 | **100%** | 92.8 / 152.8 | **0** | `0` violation trên k6 |
| **Pha 2** (`load` 10p, `v1`) | 2 máy (Ngrok) | 29,242 | 48.82 | 98.64% *(397 lỗi kết nối Ngrok)* | 83.7 / 113.3 | **0** | `0` violation trên k6 |
| **Pha 2** (`stress`, `v1`) | 1 máy Kaggle | **505,192** *(+60.1%)* | **280.20** | **99.998%** *(9 timeout Hikari `500`)* | 1,279 / 2,823 | **0** | **0** k6 & DB thực (`328,876` GD, `700` ví) |
| **Pha 2** (`stress`, `v2`) | 1 máy Kaggle | **636,156** | **353.22** | **99.9994%** *(4 timeout Hikari `500`)* | 913.7 / 2,216 | **0** | **0** k6 & DB thực (`359,511` GD, `1,300` ví) |

- **Xóa bỏ tranh chấp khóa:** Lỗi `409 Conflict` giảm từ **`1,119` (Pha 1)** xuống **`0`** ở cả `stress v1` và `stress v2`.
- **Tăng thông lượng & toàn vẹn sổ cái:** Ở cùng phần cứng 1 máy Kaggle (`v1`), tổng request tăng **+60.1%** (`315,555 → 505,192`); tổng cộng **`688,387` giao dịch** qua 2 bài Stress 30 phút đạt **`0` ví âm, `0` lệch sổ cái, `0` duplicate_charged, `0` double_spend**.
- **Lưu ý hạ tầng:** Đã chạy tách 2 máy qua Ngrok ở `smoke` & `load`; lên bài `stress` 30 phút (600 VU / 1.000 RPS), Ngrok Free giới hạn băng thông/kết nối (`59.17%` `EOF` tại edge), nên `stress` được chạy trên 1 máy Kaggle để đối chứng 1:1 với Pha 1.

### 4.2. Biểu đồ kết quả Pha 2 (`stress_v1` & `stress_v2`, 30 phút)

![Pha 2 Stress V1 - Thành công theo giây](digitalwallet-docs/stress-test/figures/results/results_phase2/stress_v1/plots/count_success.png)
![Pha 2 Stress V1 - Thất bại theo giây](digitalwallet-docs/stress-test/figures/results/results_phase2/stress_v1/plots/count_failure.png)
![Pha 2 Stress V1 - CPU](digitalwallet-docs/stress-test/figures/results/results_phase2/stress_v1/plots/system_cpu.png)
![Pha 2 Stress V1 - RAM](digitalwallet-docs/stress-test/figures/results/results_phase2/stress_v1/plots/system_ram.png)
![Pha 2 Stress V1 - MySQL Threads](digitalwallet-docs/stress-test/figures/results/results_phase2/stress_v1/plots/system_mysql_threads.png)
![Pha 2 Stress V2 - Tổng quan kết quả|303](digitalwallet-docs/stress-test/figures/results/results_phase2/stress_v2/plots/pie_overall.png)
![Pha 2 Stress V2 - Thành công theo giây](digitalwallet-docs/stress-test/figures/results/results_phase2/stress_v2/plots/count_success.png)
![Pha 2 Stress V2 - MySQL Threads](digitalwallet-docs/stress-test/figures/results/results_phase2/stress_v2/plots/system_mysql_threads.png)

### 4.3. Chi tiết Pha 1 (mốc lịch sử trước cải tiến)

Bài Stress Test Pha 1 chạy trong 30 phút, tăng tải qua 10 bậc (mỗi bậc thêm 200 tài khoản và 100 RPS) với tổng cộng **315,555 requests**.

| Chỉ số        | Số lượng | Tỷ lệ  | Nhận xét                                                   |
| :------------ | :------- | :----- | :--------------------------------------------------------- |
| Tổng request  | 315,555  | 100%   | 10 bậc tăng tải liên tục trong 30 phút                     |
| Thành công    | 314,436  | 99.65% | Hệ thống duy trì thông lượng ổn định                       |
| Thất bại      | 1,119    | 0.35%  | 100% là `409 Conflict` ở API `transfer` do tranh chấp khóa |
| Vi phạm số dư | 0        | 0.00%  | Toàn vẹn dữ liệu tuyệt đối, không xảy ra sai lệch số dư    |

### 4.4. Biểu đồ kết quả Pha 1 & Phân tích
![Phân bố kết quả tổng thể|303](digitalwallet-docs/stress-test/figures/results/results_final/stress/plots/pie_overall.png)
![Số lượng request thành công](digitalwallet-docs/stress-test/figures/results/results_final/stress/plots/count_success.png)
![Số lượng request thất bại](digitalwallet-docs/stress-test/figures/results/results_final/stress/plots/count_failure.png)
![Mức độ sử dụng CPU](digitalwallet-docs/stress-test/figures/results/results_final/stress/plots/system_cpu.png)
![Mức độ sử dụng RAM](digitalwallet-docs/stress-test/figures/results/results_final/stress/plots/system_ram.png)
![Luồng thực thi MySQL](digitalwallet-docs/stress-test/figures/results/results_final/stress/plots/system_mysql_threads.png)

---
## 5. Chạy dự án

```bash
cp .env.example .env    # đổi mật khẩu và APP_JWT_SECRET trước khi dùng thật
make up                 # build + chạy MySQL và app; Swagger UI: http://localhost:8080/swagger-ui.html
```

MySQL chạy các file migration trong `digitalwallet-database/` theo thứ tự **chỉ khi volume dữ liệu còn trống**:

1. `digitalwallet_p1.sql` — schema Pha 1
2. `digitalwallet_multiwallet.sql` — nhiều ví / loại tiền
3. `digitalwallet_p2_idempotency.sql` — bảng `idempotency_keys`
4. `digitalwallet_p3_history_index.sql` — index cho lịch sử phân trang

App chạy với `ddl-auto=validate`: nếu schema thiếu migration, app dừng ngay khi khởi động thay vì tự sửa bảng. Muốn dựng lại từ đầu (**xóa toàn bộ dữ liệu**): `make clean && make up`. Với database đang có dữ liệu Pha 1, làm theo [multiwallet-integration](digitalwallet-docs/multiwallet-integration.md) rồi chạy tiếp file 3 và 4.

Chạy test (cần MySQL test ở cổng 3307 với đủ 4 migration, cấu hình trong `src/test/resources/application-test.properties`):

```bash
cd digitalwallet-system && SPRING_PROFILES_ACTIVE=test ./gradlew test
```

---
## 6. Pha 2 — Các cải tiến đã thực hiện

Đề bài Pha 2: [digitalwallet-docs/phase2_suggestion](digitalwallet-docs/phase2_suggestion.md). Chi tiết hành vi API: [apicontract](digitalwallet-docs/apicontract.md).

| Vấn đề ở Pha 1 | Cải tiến |
| :-- | :-- |
| User–Wallet 1:1 | 1:N: ví VND mặc định + tối đa một ví USD; chọn ví bằng `walletId`, kiểm tra quyền sở hữu; chặn chuyển khác loại tiền. |
| **UC1** — gửi lại request có thể trừ tiền nhiều lần | Header `Idempotency-Key` theo người dùng: key, số dư và sổ cái commit trong **cùng một transaction**; request trùng chờ request đầu commit rồi nhận lại đúng kết quả; cùng key khác nội dung trả `422`. |
| **UC2** — đọc số dư rồi ghi lại, phụ thuộc `@Version`, 1.119 lỗi `409` trong stress test | Trừ/cộng bằng một câu `UPDATE … WHERE balance >= :amount`; chuyển tiền khóa hai ví theo thứ tự ID để tránh deadlock; tự thử lại tối đa 3 lần khi tranh chấp khóa; giới hạn thời gian chờ khóa 5 giây. |
| Lỗi nhỏ | Không còn nạp/rút qua ngân hàng đã hủy liên kết; body sai / tham số sai kiểu trả `400` thay vì `500`; lỗi `500` không lộ SQL. |
| Lịch sử giao dịch trả toàn bộ | Phân trang keyset bằng cursor; query `UNION ALL` + index `(wallet, created_at, id)` đọc đúng `limit` dòng thay vì quét cả lịch sử. |

Kiểm chứng: 235 test (unit, endpoint, tích hợp MySQL). Trên MySQL thật: 20 request cùng `Idempotency-Key` chỉ tạo **1** giao dịch; số dư 100 với hai lệnh 60 đồng thời → đúng 1 thành công, còn 40; 10 lệnh rút 20 đồng thời → đúng 5 thành công; 40 lệnh chuyển chéo A↔B không lỗi và bảo toàn tổng tiền.

---
## 7. Gợi ý cải tiến cho Pha 2 (từ nhóm Pha 1)

- Phase 2 - suggestion: [digitalwallet-docs/phase2_suggestion](digitalwallet-docs/phase2_suggestion.md)
### 7.1. Về Business

- Thay đổi quan hệ giữa User và Wallet thành 1 - N để một User có thể quản lý nhiều ví (ví USD, VNĐ,...)
### 7.2. Về một số use-cases liên quan tới race condition

- Use-case 1: Khi yêu cầu data từ frontend được gửi nhiều lần, back-end trả về kết quả giống nhau cho những request này. Vậy vấn đề mình gợi ý để các bạn giải quyết là làm sao cho khi thanh toán được khởi tạo, hệ thống payment cần trừ tiền đúng 1 lần để sao cho một message với cùng một nội dung thì được gửi đúng 1 lần tới user.
- Use-case 2: Số dư hiện tại của User là N, User thực hiện cùng lúc hai request chuyển tiền với lần lượt số tiền là A và B (A + B > N). Cả hai request đều đọc số dư N trước khi bất kỳ request nào cập nhật dữ liệu ==> Cả hai đều nghĩ giao dịch hợp lệ. Vậy các bạn phải giải quyết vấn đề nếu một trong hai transaction thành công trước thì transaction còn lại phải bị từ chối.
