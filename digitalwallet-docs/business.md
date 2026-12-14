# TÀI LIỆU ĐẶC TẢ YÊU CẦU NGHIỆP VỤ (BUSINESS REQUIREMENTS)
## HỆ THỐNG VÍ ĐIỆN TỬ (DIGITAL WALLET) - PHA 1

---

## 1. GIỚI THIỆU & MỤC TIÊU PHA 1

### 1.1. Bối cảnh & Nghiệp vụ lựa chọn
Hệ thống được xây dựng phục vụ nghiệp vụ **Ví điện tử (Digital Wallet)**, cho phép người dùng mở tài khoản ví, quản lý số dư, liên kết tài khoản ngân hàng và thực hiện các giao dịch nạp tiền, rút tiền, chuyển tiền nội bộ nhanh chóng, an toàn.

### 1.2. Mục tiêu triển khai Pha 1
Đáp ứng đầy đủ các tiêu chí kỹ thuật và nghiệp vụ cốt lõi của Pha 1:
- **Chuẩn giao tiếp:** RESTful API chuẩn hóa, trao đổi dữ liệu định dạng JSON.
- **Tập phương thức HTTP:** Cung cấp đầy đủ các method bắt buộc: `POST`, `GET`, `DELETE`.
- **Tài liệu hóa API:** Tích hợp OpenAPI / Swagger UI tự động (`/swagger-ui.html`).
- **Kiến trúc phân tầng sạch (Hexagonal / Clean Architecture):**
  - Tách bạch: `API / Web Adapter` $\rightarrow$ `Application Core (Nghiệp vụ)` $\rightarrow$ `Persistence Adapter (Truy cập dữ liệu)`.
  - Tầng nghiệp vụ độc lập, không phụ thuộc framework web hay thư viện CSDL.
  - Truy cập dữ liệu qua Repository / Data Mapper.
- **Bảo mật & Phân quyền:**
  - Hỗ trợ đăng ký và đăng nhập xác thực bằng JWT Token.
  - Bảo vệ các endpoint nhạy cảm (ít nhất 1 GET, 1 POST cần xác thực).
  - Cơ chế xác thực tập trung qua Security Filter Middleware, không viết lặp tại controller.
- **Đóng gói & Kiểm thử:**
  - Cung cấp `Dockerfile` chuẩn đa tầng (Multi-stage build).
  - Hệ thống nhẹ, sẵn sàng chạy và kiểm thử tải trên môi trường Kaggle CPU.

---

## 2. CÁC TÁC NHÂN HỆ THỐNG (ACTORS)

Trong Pha 1, hệ thống tập trung vào nghiệp vụ người dùng cơ bản và **chưa cần vai trò Admin**, chỉ gồm 2 tác nhân chính:

| Tác nhân | Quyền hạn | Mô tả vai trò |
| :--- | :--- | :--- |
| **Guest (Khách vãng lai)** | Chưa xác thực | Có thể thực hiện đăng ký tài khoản (`register`) và đăng nhập hệ thống (`login`). |
| **User (Người dùng ví)** | Đã xác thực (JWT) | Chủ sở hữu ví: xem thông tin ví & số dư, liên kết/hủy ngân hàng, nạp/rút/chuyển tiền và tra cứu lịch sử giao dịch của chính mình. |

*(Lưu ý: Trường `role` trong CSDL mặc định gán `ROLE_USER` để đảm bảo tính mở rộng cho các pha sau mà không cần triển khai logic phân quyền Admin phức tạp ở Pha 1).*

---

## 3. CÁC CHỨC NĂNG NGHIỆP VỤ CỐT LÕI

Hệ thống tập trung vào 4 nhóm nghiệp vụ chính tương ứng với mô hình CSDL trong [dbanalysis.md](file:///Users/dllv/Documents/GitHub/SAUETDigitalWallet/digitalwallet-docs/dbanalysis.md):

```mermaid
flowchart LR
    A[Khách / Người dùng] --> B[1. Xác thực<br/>Register / Login]
    B --> C[2. Quản lý Ví<br/>Số dư / Trạng thái]
    C --> D[3. Liên kết Ngân hàng<br/>Link / Unlink]
    C --> E[4. Giao dịch Tài chính<br/>Topup / Withdraw / Transfer]
    E --> F[(Sổ cái Ledger<br/>Transactions)]
```

### 3.1. Nghiệp vụ Xác thực & Đăng nhập (Authentication)
- **Đăng ký tài khoản (`POST /api/v1/auth/register`):**
  - Người dùng cung cấp `username`, `password`, `full_name`, `email`.
  - Hệ thống kiểm tra trùng lặp `username` hoặc `email`.
  - Mật khẩu được mã hóa an toàn (BCrypt).
  - Tạo tài khoản và ví VND mặc định trong cùng một giao dịch CSDL. Ví bắt đầu với số dư `0`, trạng thái `ACTIVE`.
- **Đăng nhập (`POST /api/v1/auth/login`):**
  - Xác thực thông tin đăng nhập, trả về JWT Access Token để người dùng gắn vào Header `Authorization: Bearer <token>` cho các yêu cầu kế tiếp.

### 3.2. Nghiệp vụ Quản lý Ví điện tử (Wallet Management)
Các API ví yêu cầu JWT. Mỗi người dùng có một ví VND mặc định và có thể mở thêm một ví USD.

- `GET /api/v1/wallets/me` trả về ví VND mặc định, kể cả khi người dùng đã có ví USD.
- `GET /api/v1/wallets` liệt kê ví thuộc người dùng hiện tại, với ví mặc định ở đầu danh sách.
- `GET /api/v1/wallets/{id}` trả về chi tiết ví thuộc người dùng hiện tại. Ví của người khác và ví không tồn tại đều trả `404`.
- `POST /api/v1/wallets` nhận trường `currency` với giá trị `VND` hoặc `USD`. Ví tạo thành công trả `201` với số dư `0`. Trùng loại tiền tệ trả `409`. Giá trị ngoài danh sách trả `400`.
- Dữ liệu ví gồm `walletNumber` duy nhất, `balance`, `currency`, `isDefault` và `status`.

### 3.3. Nghiệp vụ Liên kết Tài khoản Ngân hàng (Linked Bank Accounts)
Ba API dưới đây nhận tham số truy vấn tùy chọn `walletId`. Khi bỏ qua tham số, hệ thống dùng ví VND mặc định. Chỉ chủ ví được thao tác. Khi hủy liên kết, bản ghi ngân hàng phải thuộc đúng ví đã chọn, kể cả khi hai ví cùng chủ.

- **Liên kết tài khoản ngân hàng (`POST /api/v1/linked-banks`):**
  - **Yêu cầu xác thực (Authenticated).**
  - Người dùng khai báo mã ngân hàng (`bank_code`), tên ngân hàng (`bank_name`), số tài khoản và tên chủ thẻ (`holder_name`).
  - Hệ thống lưu trữ số tài khoản dưới dạng mặt nạ che số (`account_number_masked`, ví dụ: `******6789`) để bảo vệ dữ liệu nhạy cảm. Trạng thái mặc định: `ACTIVE`.
- **Lấy danh sách ngân hàng liên kết (`GET /api/v1/linked-banks`):**
  - **Yêu cầu xác thực (Authenticated).**
  - Trả về danh sách tài khoản ngân hàng đang kích hoạt (`status = 'ACTIVE'`) của ví người dùng hiện tại.
- **Hủy liên kết tài khoản ngân hàng (`DELETE /api/v1/linked-banks/{id}`):**
  - **Yêu cầu xác thực (Authenticated).**
  - Đáp ứng yêu cầu có phương thức `DELETE` của Pha 1.
  - Sử dụng cơ chế xóa mềm (Soft Delete): Đổi trạng thái sang `UNLINKED` và cập nhật dấu thời gian `unlinked_at`, không xóa vật lý khỏi CSDL để bảo toàn liên kết với các giao dịch trong quá khứ.

### 3.4. Nghiệp vụ Giao dịch Tài chính (Financial Transactions)
Hệ thống ghi nhận mọi biến động vào sổ cái bất biến `transactions` (chỉ thêm mới, không sửa/xóa):
- **Nạp tiền vào ví (`POST /api/v1/transactions/topup`):**
  - Nguồn tiền: Tài khoản ngân hàng liên kết (`linked_bank_account_id`).
  - Đích: Ví người dùng (`target_wallet_id`).
  - Cộng số dư ví, tạo bản ghi giao dịch loại `TOPUP`.
- **Rút tiền về ngân hàng (`POST /api/v1/transactions/withdraw`):**
  - Nguồn tiền: Ví người dùng (`source_wallet_id`).
  - Đích: Tài khoản ngân hàng liên kết (`linked_bank_account_id`).
  - Kiểm tra điều kiện: Ví ở trạng thái `ACTIVE` và số dư $\ge$ số tiền rút.
  - Trừ số dư ví, tạo bản ghi giao dịch loại `WITHDRAW`.
- **Chuyển tiền ví - ví (`POST /api/v1/transactions/transfer`):**
  - Nguồn tiền: Ví người chuyển (`source_wallet_id`).
  - Đích: Ví người nhận qua số ví (`target_wallet_id`).
  - Kiểm tra điều kiện: Ví gửi và ví nhận đều `ACTIVE`, ví gửi khác ví nhận, số dư ví gửi $\ge$ số tiền chuyển.
  - Thực thi atomic transaction: Trừ số dư ví nguồn, cộng số dư ví đích, tạo bản ghi giao dịch loại `TRANSFER`.
- **Xem lịch sử giao dịch (`GET /api/v1/transactions`):**
  - **Yêu cầu xác thực (Authenticated).**
  - Truy vấn danh sách các giao dịch phát sinh liên quan đến ví (nguồn hoặc đích), sắp xếp thời gian mới nhất.

---

## 4. QUY TẮC NGHIỆP VỤ & TÍNH TOÀN VẸN TÀI CHÍNH (BUSINESS RULES)

| Mã quy tắc | Quy tắc nghiệp vụ | Giải thích & Triển khai kỹ thuật |
| :--- | :--- | :--- |
| **BR-01** | **Tiền tệ nguyên số (Integer Currency)** | Số dư dùng `BIGINT`, tính theo đồng với ví VND và cent với ví USD. Ví USD có `balance = 725` tương ứng 7,25 USD. Số tiền giao dịch phải $> 0$. |
| **BR-02** | **Không cho phép số dư âm** | Ràng buộc số dư ví `balance >= 0`. Mọi hành vi rút/chuyển vượt quá số dư sẽ bị chặn ngay tại tầng nghiệp vụ và bảo vệ bởi CSDL `chk_wallets_balance`. |
| **BR-03** | **Sổ cái bất biến (Append-only Ledger)** | Bảng `transactions` là lịch sử đối soát bất biến. Không cung cấp API hay thao tác `UPDATE` / `DELETE` trên bảng giao dịch. |
| **BR-04** | **Bảo toàn dữ liệu (Zero Cascade)** | Khóa ngoại giữa bảng không dùng `CASCADE DELETE`. Khi xóa liên kết ngân hàng, chỉ chuyển trạng thái `UNLINKED` (xóa mềm). |
| **BR-05** | **Chống xung đột đồng thời** | Số dư chỉ được thay đổi bằng một câu `UPDATE` có điều kiện (`balance = balance - :amount WHERE balance >= :amount AND status = 'ACTIVE'`), không đọc rồi ghi lại. Hai lệnh chi đồng thời vượt số dư thì đúng một lệnh thành công, lệnh còn lại bị từ chối. Chuyển tiền cập nhật hai ví theo thứ tự ID để tránh deadlock; tranh chấp khóa được tự thử lại tối đa 3 lần. |
| **BR-06** | **Chống trùng lặp lệnh (Idempotency)** | Lệnh nạp/rút/chuyển bắt buộc header `Idempotency-Key` (UUID do client sinh, phạm vi theo người dùng, giữ 24 giờ). Cùng key + cùng nội dung chỉ thực thi một lần; các lần gửi lại nhận đúng kết quả cũ. Cùng key khác nội dung bị từ chối (`422`). `reference_code` vẫn là mã tham chiếu do server sinh. |

---

## 5. ĐẶC TẢ TẬP REST API (PHA 2)

Danh mục API sau Pha 2. Hành vi chi tiết (`walletId`, `Idempotency-Key`, phân trang, mã lỗi) xem [apicontract](apicontract.md).

| STT | Phương thức | Endpoint | Yêu cầu Auth | Mô tả chức năng |
| :---: | :---: | :--- | :---: | :--- |
| 1 | `POST` | `/api/v1/auth/register` | Public | Đăng ký tài khoản người dùng và tự động tạo ví |
| 2 | `POST` | `/api/v1/auth/login` | Public | Đăng nhập hệ thống, trả về JWT Access Token |
| 3 | `GET` | `/api/v1/wallets/me` | **Bearer JWT** | Xem ví VND mặc định |
| 4 | `POST` | `/api/v1/linked-banks` | **Bearer JWT** | Thêm liên kết cho ví chọn qua `walletId` hoặc ví mặc định |
| 5 | `GET` | `/api/v1/linked-banks` | **Bearer JWT** | Liệt kê liên kết đang hoạt động theo ví |
| 6 | `DELETE` | `/api/v1/linked-banks/{id}` | **Bearer JWT** | Hủy liên kết theo ID liên kết và ví |
| 7 | `POST` | `/api/v1/transactions/topup` | **Bearer JWT** + `Idempotency-Key` | Nạp tiền từ ngân hàng vào ví |
| 8 | `POST` | `/api/v1/transactions/withdraw` | **Bearer JWT** + `Idempotency-Key` | Rút tiền từ ví về ngân hàng liên kết |
| 9 | `POST` | `/api/v1/transactions/transfer` | **Bearer JWT** + `Idempotency-Key` | Chuyển tiền sang ví khác cùng loại tiền |
| 10 | `GET` | `/api/v1/transactions` | **Bearer JWT** | Lịch sử giao dịch của ví, phân trang bằng cursor |
| 11 | `GET` | `/v3/api-docs`, `/swagger-ui.html` | Public | Tài liệu kỹ thuật API trực quan (OpenAPI/Swagger) |
| 12 | `POST` | `/api/v1/wallets` | **Bearer JWT** | Tạo ví theo loại tiền tệ |
| 13 | `GET` | `/api/v1/wallets` | **Bearer JWT** | Liệt kê các ví của người dùng |
| 14 | `GET` | `/api/v1/wallets/{id}` | **Bearer JWT** | Xem một ví theo ID |

---
