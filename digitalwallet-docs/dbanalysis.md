# TÀI LIỆU PHÂN TÍCH VÀ THIẾT KẾ CƠ SỞ DỮ LIỆU
## HỆ THỐNG VÍ ĐIỆN TỬ (DIGITAL WALLET) - PHA 2

---

## 1. TỔNG QUAN HỆ THỐNG & NGUYÊN TẮC THIẾT KẾ NỀN TẢNG

### 1.1. Phạm vi nghiệp vụ (Scope)
Hệ thống Cơ sở dữ liệu (CSDL) Ví điện tử Digital Wallet (Pha 1) được thiết kế tập trung vào các nghiệp vụ cốt lõi:
1. **Quản lý danh tính người dùng (Users):** Đăng ký, xác thực đăng nhập, phân quyền cơ bản (`ROLE_USER`).
2. **Quản lý ví tài khoản (Wallets):** Mỗi người dùng có ví VND mặc định và tối đa một ví USD, mỗi ví có số dư và trạng thái riêng (`ACTIVE`, `FROZEN`, `CLOSED`).
3. **Liên kết tài khoản ngân hàng (Linked Bank Accounts):** Quản lý liên kết/hủy liên kết tài khoản ngân hàng (xóa mềm).
4. **Sổ cái giao dịch bất biến (Transactions Ledger):** Xử lý 3 nghiệp vụ tài chính nền tảng:
   - **Nạp tiền (TOPUP):** Ngân hàng liên kết $\rightarrow$ Ví.
   - **Rút tiền (WITHDRAW):** Ví $\rightarrow$ Ngân hàng liên kết.
   - **Chuyển tiền (TRANSFER):** Ví $\rightarrow$ Ví khác.

### 1.2. Thông số kỹ thuật môi trường
- **Hệ quản trị CSDL:** MySQL 8.0+ / 9.x.
- **Storage Engine:** `InnoDB` (bắt buộc: hỗ trợ chuẩn giao dịch ACID, Row-level Locking, Foreign Keys, hồi phục khi sự cố Crash Recovery).
- **Bộ mã ký tự (Charset & Collation):** `utf8mb4` kết hợp `utf8mb4_unicode_ci` (hỗ trợ đầy đủ tiếng Việt có dấu, ký tự quốc tế, emoji và bảo đảm độ chính xác khi so khớp văn bản).

### 1.3. Các nguyên lý thiết kế tài chính tối quan trọng
1. **Nguyên tắc tiền tệ nguyên số (Integer Currency Representation):**
   - Số dư dùng kiểu `BIGINT`. Đơn vị là đồng cho VND và cent cho USD.
   - **Tuyệt đối không dùng `FLOAT` hoặc `DOUBLE`:** Tránh hoàn toàn lỗi sai số làm tròn dấu phẩy động (IEEE 754 floating-point rounding errors). `BIGINT` có giá trị tối đa lên tới $9 \times 10^{18}$, hoàn toàn đáp ứng quy mô giao dịch tài chính hàng ngàn tỷ đồng mà không bao giờ lo tràn số.
2. **Nguyên tắc không xóa lan truyền (Zero Cascade Policy):**
   - Toàn bộ các khóa ngoại (Foreign Keys) sử dụng hành vi mặc định `RESTRICT` (hoặc `NO ACTION`), **không sử dụng `ON DELETE CASCADE` hay `ON UPDATE CASCADE`**.
   - *Lý do kỹ thuật:*
     - MySQL không cho phép ràng buộc `CHECK` trên các cột có cấu hình cascade foreign key.
     - Trong hệ thống tài chính, dữ liệu lịch sử kế toán/giao dịch không bao giờ được phép tự động bị xóa theo cascading delete khi user hay wallet bị xóa.
3. **Nguyên tắc sổ cái bất biến (Immutable / Append-only Ledger):**
   - Bảng `transactions` đóng vai trò là sổ cái ghi nhận biến động dòng tiền: **Chỉ ghi mới (`INSERT`), không bao giờ cập nhật (`UPDATE`) hoặc xóa (`DELETE`)**.
4. **Độ phân giải thời gian mili-giây (`DATETIME(3)`):**
   - Tất cả dấu thời gian (`created_at`, `updated_at`, `linked_at`) đều dùng `DATETIME(3)` để phân biệt chính xác thứ tự giao dịch phát sinh gần như đồng thời trong cùng một giây.

---

## 2. MÔ HÌNH THỰC THỂ - MỐI QUAN HỆ (ERD)

```mermaid
erDiagram
    USERS ||--|{ WALLETS : "owns one VND and optionally one USD"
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
        VARCHAR(20) role "ROLE_USER, ROLE_ADMIN"
        DATETIME(3) created_at "CURRENT_TIMESTAMP(3)"
    }

    WALLETS {
        BIGINT id PK "AUTO_INCREMENT"
        BIGINT user_id FK "UNIQUE with currency"
        VARCHAR(30) wallet_number UK "NOT NULL"
        BIGINT balance ">= 0, VND dong or USD cent"
        VARCHAR(3) currency "VND, USD"
        TINYINT is_default "1 for VND, 0 for USD"
        BIGINT default_marker UK "generated"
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
        BIGINT source_wallet_id FK "NULLable"
        BIGINT target_wallet_id FK "NULLable"
        BIGINT linked_bank_account_id FK "NULLable"
        BIGINT amount "> 0"
        VARCHAR(255) description "NULLable"
        DATETIME(3) created_at "CURRENT_TIMESTAMP(3)"
    }

    IDEMPOTENCY_KEYS {
        BIGINT id PK "AUTO_INCREMENT"
        BIGINT user_id "NOT NULL"
        VARCHAR(64) idem_key "UK (user_id, idem_key)"
        CHAR(64) request_hash "SHA-256"
        BIGINT transaction_id FK "NULLable"
        DATETIME(3) created_at "CURRENT_TIMESTAMP(3)"
        DATETIME(3) expires_at "NOT NULL"
    }
```

---

## 3. TỪ ĐIỂN DỮ LIỆU & PHÂN TÍCH CHI TIẾT CÁC BẢNG

### 3.1. Bảng `users` (Danh tính & Đăng nhập)
Lưu trữ thông tin tài khoản người dùng, chứng thực danh tính và phân quyền truy cập.

| Tên cột         | Kiểu dữ liệu   | Nullable | Mặc định               | Khóa / Ràng buộc               | Ý nghĩa nghiệp vụ                                                      |
| :-------------- | :------------- | :------: | :--------------------- | :----------------------------- | :--------------------------------------------------------------------- |
| `id`            | `BIGINT`       |    NO    | `AUTO_INCREMENT`       | `PRIMARY KEY`                  | Định danh duy nhất của người dùng.                                     |
| `username`      | `VARCHAR(50)`  |    NO    | Không                  | `UNIQUE (uq_users_username)`   | Tên đăng nhập người dùng (duy nhất trên toàn hệ thống).                |
| `password_hash` | `VARCHAR(255)` |    NO    | Không                  | Không                          | Mật khẩu băm (Khuyến nghị chuẩn BCrypt/Argon2id, độ dài 60-128 ký tự). |
| `full_name`     | `VARCHAR(100)` |    NO    | Không                  | Không                          | Họ và tên đầy đủ của chủ tài khoản.                                    |
| `email`         | `VARCHAR(100)` |    NO    | Không                  | `UNIQUE (uq_users_email)`      | Email đăng ký và nhận thông báo biến động số dư.                       |
| `role`          | `VARCHAR(20)`  |    NO    | `'ROLE_USER'`          | `CHECK (role IN ('ROLE_USER', 'ROLE_ADMIN'))` | Vai trò hệ thống để kiểm soát truy cập (RBAC).                         |
| `created_at`    | `DATETIME(3)`  |    NO    | `CURRENT_TIMESTAMP(3)` | Không                          | Thời điểm tạo tài khoản (chính xác đến mili-giây).                     |

#### Chi tiết Ràng buộc & Chỉ mục:
- **`uq_users_username` & `uq_users_email`:** Đảm bảo tính độc nhất tuyệt đối, ngăn ngừa việc 1 email hoặc username được đăng ký nhiều lần; đồng thời MySQL tự động tạo B-Tree Index giúp tăng tốc tối đa tác vụ tìm kiếm khi đăng nhập.
- **`chk_users_role`:** Kiểm soát giá trị hợp lệ của cột `role` trực tiếp tại tầng CSDL, ngăn chặn dữ liệu bẩn từ lỗi code backend.

---

### 3.2. Bảng `wallets` (Ví điện tử & Số dư tức thời)
Quản lý tài khoản ví điện tử của từng khách hàng, nắm giữ số dư hiện tại và cơ chế khóa phiên làm việc chống xung đột dữ liệu.

| Tên cột | Kiểu dữ liệu | Nullable | Mặc định | Khóa / Ràng buộc | Ý nghĩa nghiệp vụ |
| :--- | :--- | :---: | :--- | :--- | :--- |
| `id` | `BIGINT` | NO | `AUTO_INCREMENT` | `PRIMARY KEY` | Định danh duy nhất của ví. |
| `user_id` | `BIGINT` | NO | Không | `FK -> users(id)`, `UNIQUE (user_id, currency)` | Chủ sở hữu ví. |
| `wallet_number` | `VARCHAR(30)` | NO | Không | `UNIQUE (uq_wallets_number)` | Mã định danh số ví công khai để nhận chuyển tiền (VD: 10-12 số ngẫu nhiên/số điện thoại). |
| `balance` | `BIGINT` | NO | `0` | `CHECK (balance >= 0)` | Số dư khả dụng theo đồng hoặc cent tùy `currency`. |
| `currency` | `VARCHAR(3)` | NO | `'VND'` | `chk_wallets_currency` | Mã tiền tệ VND hoặc USD, phân biệt chữ hoa và chữ thường. |
| `is_default` | `TINYINT(1)` | NO | `1` | `chk_wallets_default_currency` | Ví VND có giá trị `1`, ví USD có giá trị `0`. |
| `default_marker` | `BIGINT` | YES | Cột sinh tự động | `UNIQUE (uq_wallets_one_default)` | Nhận `user_id` với ví mặc định và `NULL` với ví USD. |
| `status` | `VARCHAR(20)` | NO | `'ACTIVE'` | `CHECK (status IN ('ACTIVE', 'FROZEN', 'CLOSED'))` | Trạng thái hoạt động của ví. |
| `version` | `BIGINT` | NO | `0` | Không | Bộ đếm phiên bản tăng ở mỗi lần cập nhật số dư bằng atomic `UPDATE` (Pha 2). |
| `created_at` | `DATETIME(3)` | NO | `CURRENT_TIMESTAMP(3)` | Không | Thời điểm tạo ví. |
| `updated_at` | `DATETIME(3)` | NO | `CURRENT_TIMESTAMP(3) ON UPDATE` | Không | Thời điểm có biến động số dư hoặc trạng thái ví gần nhất. |

#### Chi tiết Ràng buộc & Chỉ mục:
- `uq_wallets_user_currency` thay thế `uq_wallets_user`, vừa giới hạn một ví mỗi loại cho mỗi người dùng, vừa hỗ trợ khóa ngoại `fk_wallets_user`.
- `uq_wallets_number` duy trì tính duy nhất của số ví toàn hệ thống. Khi MySQL báo trùng chỉ mục này lúc tạo ví, backend sinh số khác và thử lại tối đa ba lần tính cả lần đầu.
- `chk_wallets_currency` giới hạn hai loại tiền tệ. `chk_wallets_default_currency` và `uq_wallets_one_default` kiểm tra cờ và tính duy nhất của ví mặc định. Luồng đăng ký tạo ví VND cùng tài khoản.
- Migration cập nhật bảng `wallets` qua một lệnh `ALTER TABLE`, gán các giá trị mặc định `VND` và `1` cho ví cũ. ID, số ví, số dư, phiên bản và thời gian được giữ nguyên, cùng các khóa ngoại từ liên kết ngân hàng và lịch sử giao dịch.
- **`chk_wallets_balance (balance >= 0)`:** **Ràng buộc an toàn phòng thủ tối thượng.** Bất kỳ giao dịch chuyển tiền hoặc rút tiền nào nếu tầng ứng dụng tính toán sai sót dẫn đến số dư bị âm, MySQL Engine sẽ chủ động hủy bỏ (Abort) câu lệnh và Rollback transaction ngay lập tức.
- **`chk_wallets_status`:** Đảm bảo chỉ nhận 3 trạng thái chuẩn:
  - `ACTIVE`: Hoạt động bình thường.
  - `FROZEN`: Bị đóng băng (tạm ngưng nạp/rút/chuyển khi phát hiện gian lận hoặc yêu cầu của người dùng).
  - `CLOSED`: Đã đóng vĩnh viễn.

---

### 3.3. Bảng `linked_bank_accounts` (Tài khoản ngân hàng liên kết)
Lưu trữ thông tin liên kết ngân hàng theo từng `wallet_id`. Truy vấn danh sách lọc theo ví và trạng thái `ACTIVE`. Hủy liên kết tra cứu theo cả ID liên kết và ID ví, sau đó cập nhật trạng thái và thời gian hủy.

| Tên cột | Kiểu dữ liệu | Nullable | Mặc định | Khóa / Ràng buộc | Ý nghĩa nghiệp vụ |
| :--- | :--- | :---: | :--- | :--- | :--- |
| `id` | `BIGINT` | NO | `AUTO_INCREMENT` | `PRIMARY KEY` | Định danh bản ghi liên kết. |
| `wallet_id` | `BIGINT` | NO | Không | `FK -> wallets(id)` | Ví liên kết với tài khoản ngân hàng này. |
| `bank_code` | `VARCHAR(20)` | NO | Không | Không | Mã định danh ngân hàng theo chuẩn Napas/VietQR (VD: `VCB`, `TCB`, `MB`, `VIB`). |
| `bank_name` | `VARCHAR(100)` | NO | Không | Không | Tên hiển thị của ngân hàng (VD: "Ngân hàng Ngoại thương Việt Nam"). |
| `account_number_masked` | `VARCHAR(50)` | NO | Không | Không | Số tài khoản ngân hàng đã được che một phần (VD: `******6789`) để bảo vệ dữ liệu nhạy cảm. |
| `holder_name` | `VARCHAR(100)` | NO | Không | Không | Họ tên chủ tài khoản ngân hàng (viết hoa không dấu). |
| `status` | `VARCHAR(20)` | NO | `'ACTIVE'` | `CHECK (status IN ('ACTIVE', 'UNLINKED'))` | Trạng thái liên kết. |
| `linked_at` | `DATETIME(3)` | NO | `CURRENT_TIMESTAMP(3)` | Không | Thời điểm liên kết thành công. |
| `unlinked_at` | `DATETIME(3)` | YES | `NULL` | Không | Thời điểm hủy liên kết ngân hàng. |

#### Chi tiết Ràng buộc & Chỉ mục:
- **Ràng buộc vòng đời xóa mềm (`chk_linked_unlinked_at`):**
  $$\text{CHECK } \big( (\text{status} = \text{'ACTIVE'} \land \text{unlinked\_at IS NULL}) \lor (\text{status} = \text{'UNLINKED'} \land \text{unlinked\_at IS NOT NULL}) \big)$$
  Ngăn chặn trạng thái mâu thuẫn: Không thể có trường hợp tài khoản đã hủy liên kết (`UNLINKED`) mà `unlinked_at` lại là `NULL`, hoặc tài khoản đang kích hoạt (`ACTIVE`) mà lại có ngày hủy.
- **Chỉ mục kết hợp (`idx_linked_wallet_status` on `(wallet_id, status)`):**
  Tối ưu hóa tức thì câu truy vấn thường dùng nhất: `SELECT * FROM linked_bank_accounts WHERE wallet_id = ? AND status = 'ACTIVE'`.

---

### 3.4. Bảng `transactions` (Sổ cái giao dịch bất biến)
Bảng trung tâm của toàn bộ hệ thống tài chính. Mỗi dòng đại diện cho một sự kiện biến động tài sản và **không bao giờ bị thay đổi hay xóa bỏ**.

| Tên cột | Kiểu dữ liệu | Nullable | Mặc định | Khóa / Ràng buộc | Ý nghĩa nghiệp vụ |
| :--- | :--- | :---: | :--- | :--- | :--- |
| `id` | `BIGINT` | NO | `AUTO_INCREMENT` | `PRIMARY KEY` | Khóa chính tự tăng của giao dịch. |
| `reference_code` | `VARCHAR(36)` | NO | Không | `UNIQUE (uq_tx_reference)` | Mã tham chiếu nghiệp vụ duy nhất (UUID v4) do server sinh. Chống gửi trùng dùng bảng `idempotency_keys` (mục 3.5). |
| `type` | `VARCHAR(20)` | NO | Không | `CHECK (type IN (...))` | Loại giao dịch: `TRANSFER`, `TOPUP`, `WITHDRAW`. |
| `source_wallet_id` | `BIGINT` | YES | `NULL` | `FK -> wallets(id)`, `KEY idx_tx_source_created (source_wallet_id, created_at, id)` | Ví nguồn (người chuyển/rút tiền). |
| `target_wallet_id` | `BIGINT` | YES | `NULL` | `FK -> wallets(id)`, `KEY idx_tx_target_created (target_wallet_id, created_at, id)` | Ví đích (người nhận/nạp tiền). |
| `linked_bank_account_id` | `BIGINT` | YES | `NULL` | `FK -> linked_bank_accounts(id)` | Tài khoản ngân hàng nguồn/đích trong giao dịch nạp/rút. |
| `amount` | `BIGINT` | NO | Không | `CHECK (amount > 0)` | Số tiền giao dịch (luôn là số nguyên dương $> 0$). |
| `description` | `VARCHAR(255)` | YES | `NULL` | Không | Nội dung ghi chú lời nhắn giao dịch. |
| `created_at` | `DATETIME(3)` | NO | `CURRENT_TIMESTAMP(3)` | `KEY` | Thời điểm phát sinh giao dịch. |

#### Chỉ mục cho lịch sử phân trang (Pha 2)
* Lịch sử ví được đọc theo `ORDER BY created_at DESC, id DESC` với cursor `(created_at, id)`. Hai index `(source_wallet_id, created_at, id)` và `(target_wallet_id, created_at, id)` (migration `digitalwallet_p3_history_index.sql`) cho phép MySQL quét ngược index và dừng sau `limit` dòng (`EXPLAIN`: `Backward index scan`, không `filesort`). Index Pha 1 `(…, created_at DESC)` ngầm chứa `id` tăng dần nên vẫn phải đọc toàn bộ lịch sử của ví rồi sắp xếp.
* Truy vấn tách hai nhánh `UNION ALL` (ví ở phía nguồn / phía đích) thay cho điều kiện `OR`, để mỗi nhánh dùng index riêng.

### 3.5. Bảng `idempotency_keys` (Chống thực thi trùng — Pha 2)
Lưu mỗi `Idempotency-Key` mà client gửi kèm lệnh nạp/rút/chuyển, cùng kết quả của lần thực thi đầu để trả lại khi client gửi lại.

| Tên cột | Kiểu dữ liệu | Nullable | Mặc định | Khóa / Ràng buộc | Ý nghĩa nghiệp vụ |
| :--- | :--- | :---: | :--- | :--- | :--- |
| `id` | `BIGINT` | NO | `AUTO_INCREMENT` | `PRIMARY KEY` | Khóa chính. |
| `user_id` | `BIGINT` | NO | Không | `UNIQUE (uq_idem_user_key)` cùng `idem_key` | Người gửi; key có phạm vi theo người dùng. |
| `idem_key` | `VARCHAR(64)` | NO | Không | `UNIQUE (uq_idem_user_key)` | Giá trị header `Idempotency-Key` (UUID do client sinh). |
| `request_hash` | `CHAR(64)` | NO | Không | Không | SHA-256 của nội dung request đã chuẩn hóa (loại lệnh, ví đã chọn, ngân hàng/ví đích, số tiền, mô tả). Cùng key khác hash → `422`. |
| `transaction_id` | `BIGINT` | YES | `NULL` | `FK -> transactions(id)` | Giao dịch đã tạo, dùng để trả lại kết quả cũ. |
| `created_at` | `DATETIME(3)` | NO | `CURRENT_TIMESTAMP(3)` | Không | Thời điểm nhận request. |
| `expires_at` | `DATETIME(3)` | NO | Không | `KEY idx_idem_expires` | `created_at + 24h`; job dọn dẹp chạy mỗi giờ xóa key đã hết hạn. |

#### Cách dùng trong một giao dịch
* `INSERT` key (flush ngay) → trừ/cộng số dư → ghi sổ cái → gắn `transaction_id` → `COMMIT`, **tất cả trong một transaction**. Nếu nghiệp vụ lỗi (thiếu tiền…), mọi thứ rollback, kể cả key, nên client được dùng lại key.
* Request thứ hai cùng `(user_id, idem_key)` bị InnoDB chặn trên unique index đến khi request đầu commit, sau đó gặp lỗi trùng khóa; backend đọc lại key ở transaction mới và trả kết quả cũ (`Idempotent-Replayed: true`). Thời gian chờ khóa giới hạn 5 giây (`innodb_lock_wait_timeout`); quá hạn trả `409` kèm `Retry-After`.
