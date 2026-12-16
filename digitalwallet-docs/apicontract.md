# Hợp đồng API — Digital Wallet pha 2

Tài liệu này mô tả API sau Pha 2, đối chiếu với [OpenAPI 3.1 JSON](swaggerAPI/api-docs.json), controller và DTO trong `digitalwallet-system`. Các ví dụ thời gian và định danh chỉ nhằm minh họa.

Thay đổi so với Pha 1, tóm tắt:

| Nhóm | Thay đổi |
| --- | --- |
| Ví | Một người dùng có nhiều ví: ví VND mặc định và tối đa một ví USD. Thêm `GET/POST /wallets`, `GET /wallets/{id}`. |
| Chọn ví | Các API liên kết ngân hàng và giao dịch nhận query `walletId` tùy chọn; bỏ trống là ví mặc định. |
| Idempotency | `POST` topup/withdraw/transfer **bắt buộc** header `Idempotency-Key` (UUID). Gửi lại cùng key + cùng body trả lại đúng kết quả cũ, không trừ tiền lần nữa. |
| Đồng thời | Số dư được cập nhật nguyên tử; hai lệnh chi đồng thời vượt số dư thì đúng một lệnh thành công. |
| Lịch sử | `GET /transactions` phân trang bằng cursor; `data` đổi từ mảng sang `{items, nextCursor, hasMore}`. |
| Lỗi | Thêm `409` (đang xử lý / tranh chấp khóa, kèm `Retry-After`), `422` (dùng lại key cho request khác) và `503` (hết kết nối DB khi quá tải, kèm `Retry-After`). Lỗi 500 không còn lộ chi tiết nội bộ. |

## 1. Quy ước chung

- Base path: `/api/v1`. Request có body dùng `Content-Type: application/json`.
- `POST /auth/register` và `POST /auth/login` là public. Các API nghiệp vụ yêu cầu `Authorization: Bearer <access_token>`.
- Số tiền là số nguyên theo **đơn vị nhỏ nhất của loại tiền**: đồng với VND, cent với USD. Phải lớn hơn 0 và không quá 10¹² mỗi giao dịch. Không quy đổi tỷ giá.
- Trường `timestamp` và các trường `createdAt`/`updatedAt`/`linkedAt`/`unlinkedAt` do backend dùng `LocalDateTime`. Giá trị JSON không kèm múi giờ; client không nên mặc định hậu tố `Z` là UTC.
- Thông tin ngân hàng liên kết chỉ dùng để mô phỏng nạp/rút; chưa tích hợp ngân hàng thật.

### Chọn ví bằng `walletId`

Các endpoint dưới `/linked-banks` và `/transactions` nhận query `walletId` (số nguyên) tùy chọn:

- Không truyền: dùng ví mặc định (ví VND) của người gọi.
- Ví không tồn tại **hoặc không thuộc người gọi**: `404`. Backend không phân biệt hai trường hợp để không lộ ví của người khác.
- Không phải số: `400`.

### Idempotency-Key

Ba endpoint làm thay đổi số dư (`/transactions/topup`, `/withdraw`, `/transfer`) bắt buộc header:

```
Idempotency-Key: 3f1c2b8e-6a4d-4e7f-9b21-0c5d8a7e6f10
```

| Tình huống | Kết quả |
| --- | --- |
| Thiếu header hoặc không phải UUID | `400` |
| Lần đầu với key này | Thực thi, `200` |
| Gửi lại cùng key, cùng nội dung, lần đầu đã thành công | `200`, trả **đúng** giao dịch cũ (cùng `referenceCode`), kèm header `Idempotent-Replayed: true`. Không thay đổi số dư. |
| Gửi lại cùng key nhưng khác nội dung (khác số tiền, ví, đích, mô tả…) | `422` |
| Lần đầu thất bại do lỗi nghiệp vụ (thiếu tiền, ví không hoạt động…) | Không lưu key; client có thể gửi lại cùng key sau khi sửa nguyên nhân. |
| Request cùng key đang được xử lý, hoặc tranh chấp khóa DB sau khi backend đã tự thử lại | `409` kèm `Retry-After: 1`; client gửi lại **cùng key, cùng body**. |
| Server quá tải, không lấy được kết nối DB | `503` kèm `Retry-After: 1`; giao dịch chưa thực thi, key chưa được lưu; client gửi lại **cùng key, cùng body**. |

- Key có phạm vi theo người dùng: hai người dùng khác nhau dùng cùng một key không ảnh hưởng nhau.
- Backend giữ key **24 giờ**. Client không gửi lại một yêu cầu cũ sau thời hạn này.
- "Nội dung" được so sánh sau khi đã xác định ví, nên cùng body nhưng khác `walletId` cũng là request khác.

### Phản hồi thành công

HTTP status trùng với `status` trong body. `data` có dạng đối tượng hoặc mảng tùy endpoint; khi không có dữ liệu, trường `data` có thể bị lược bỏ.

```json
{
  "timestamp": "2026-12-14T10:00:00",
  "status": 200,
  "message": "Success",
  "data": {}
}
```

### Phản hồi lỗi

Mọi lỗi nghiệp vụ và lỗi request do `GlobalExceptionHandler` xử lý, cùng một cấu trúc; `errors` chỉ xuất hiện khi có chi tiết lỗi validation. Phản hồi `401`/`403` do lớp Spring Security tạo trực tiếp chỉ gồm `status`, `error` và `message`.

```json
{
  "timestamp": "2026-12-14T10:00:00",
  "status": 400,
  "error": "Bad Request",
  "message": "Validation failed",
  "path": "/api/v1/transactions/transfer",
  "errors": {
    "amount": "Amount must be greater than 0"
  }
}
```

| Status | Khi nào |
| --- | --- |
| `400` | Validation, body thiếu/sai JSON, tham số sai kiểu, thiếu/sai `Idempotency-Key`, thiếu tiền, ví/ngân hàng không hoạt động, chuyển khác loại tiền, chuyển vào chính ví mình, `limit`/`cursor` không hợp lệ, loại tiền không hỗ trợ |
| `401` | Thiếu/sai JWT, sai thông tin đăng nhập |
| `404` | Ví, ví đích hoặc liên kết ngân hàng không tồn tại hoặc không thuộc người gọi; URL không tồn tại |
| `405` | Sai HTTP method |
| `409` | Username/email trùng, đã có ví cùng loại tiền, vi phạm ràng buộc dữ liệu, request cùng key đang xử lý, tranh chấp khóa (có `Retry-After`) |
| `422` | `Idempotency-Key` đã dùng cho một request khác |
| `429` | Vượt giới hạn tần suất: quá 20 request/giây mỗi user, hoặc quá 60 lần login/register mỗi phút mỗi IP; có `Retry-After` |
| `503` | Server tạm quá tải (hết kết nối trong pool DB) hoặc DB không truy cập được; có `Retry-After: 1`, request chưa được thực thi |
| `500` | Lỗi không lường trước; `message` luôn là `Internal server error`, chi tiết chỉ ghi ở log server |

Body lỗi **không có trường `success` hoặc `errorCode`**; client phân loại bằng HTTP status.

## 2. Danh mục endpoint

| Method | Endpoint | Xác thực | Thành công | Lỗi chính |
| --- | --- | --- | --- | --- |
| `POST` | `/api/v1/auth/register` | Không | `201` | `400`, `409` |
| `POST` | `/api/v1/auth/login` | Không | `200` | `400`, `401` |
| `GET` | `/api/v1/wallets` | JWT | `200` | `401` |
| `POST` | `/api/v1/wallets` | JWT | `201` | `400`, `401`, `409` |
| `GET` | `/api/v1/wallets/{id}` | JWT | `200` | `400`, `401`, `404` |
| `GET` | `/api/v1/wallets/me` | JWT | `200` | `401`, `404` |
| `POST` | `/api/v1/linked-banks?walletId=` | JWT | `201` | `400`, `401`, `404` |
| `GET` | `/api/v1/linked-banks?walletId=` | JWT | `200` | `400`, `401`, `404` |
| `DELETE` | `/api/v1/linked-banks/{id}?walletId=` | JWT | `200` | `400`, `401`, `404` |
| `POST` | `/api/v1/transactions/topup?walletId=` | JWT + `Idempotency-Key` | `200` | `400`, `401`, `404`, `409`, `422` |
| `POST` | `/api/v1/transactions/withdraw?walletId=` | JWT + `Idempotency-Key` | `200` | `400`, `401`, `404`, `409`, `422` |
| `POST` | `/api/v1/transactions/transfer?walletId=` | JWT + `Idempotency-Key` | `200` | `400`, `401`, `404`, `409`, `422` |
| `GET` | `/api/v1/transactions?walletId=&limit=&cursor=` | JWT | `200` | `400`, `401`, `404` |

## 3. Xác thực

### `POST /api/v1/auth/register`

Tạo người dùng với vai trò `ROLE_USER` và **một ví VND mặc định** số dư 0. Body gồm bốn trường bắt buộc:

| Trường | Ràng buộc trong request DTO |
| --- | --- |
| `username` | Chuỗi không rỗng, tối đa 50 ký tự |
| `password` | Chuỗi không rỗng, từ 6 đến 100 ký tự |
| `fullName` | Chuỗi không rỗng, tối đa 100 ký tự |
| `email` | Email hợp lệ, không rỗng, tối đa 100 ký tự |

```json
{
  "username": "nguyenvana",
  "password": "Password123@",
  "fullName": "Nguyễn Văn A",
  "email": "vana@example.com"
}
```

Trả `201 Created` với `data` là `UserResponse`: `id`, `username`, `fullName`, `email`, `role`, `createdAt`. Phản hồi **không chứa ví**; client đăng nhập rồi gọi `GET /wallets`. Dữ liệu không hợp lệ trả `400`; username hoặc email trùng trả `409`.

### `POST /api/v1/auth/login`

Body gồm `username` và `password`, đều là chuỗi không rỗng. Thành công trả `200 OK`:

```json
{
  "timestamp": "2026-12-14T10:00:00",
  "status": 200,
  "message": "Login successful",
  "data": {
    "accessToken": "<JWT>",
    "tokenType": "Bearer",
    "expiresIn": 86400000
  }
}
```

`expiresIn` tính bằng **mili giây**. Dữ liệu thiếu/sai định dạng trả `400`; thông tin đăng nhập sai trả `401`.

## 4. Ví

`WalletResponse` gồm `id`, `userId`, `walletNumber`, `balance`, `currency` (`VND`/`USD`), `isDefault`, `status` (`ACTIVE`/`FROZEN`/`CLOSED`), `createdAt`, `updatedAt`.

### `GET /api/v1/wallets`

Trả mảng `WalletResponse` của người gọi, ví mặc định đứng đầu.

### `POST /api/v1/wallets`

```json
{ "currency": "USD" }
```

Tạo ví mới số dư 0, trả `201`. Loại tiền ngoài `VND`/`USD` trả `400`; người dùng đã có ví loại tiền đó trả `409`. Ví USD không bao giờ là ví mặc định.

### `GET /api/v1/wallets/{id}`

Trả ví theo ID nếu thuộc người gọi; ví của người khác hoặc không tồn tại trả `404`.

### `GET /api/v1/wallets/me`

Giữ lại để tương thích Pha 1: trả **ví mặc định** (VND).

## 5. Tài khoản ngân hàng liên kết

Mỗi liên kết thuộc về một ví; ba endpoint dưới đây thao tác trên ví chọn bằng `walletId` (mặc định là ví VND).

### `POST /api/v1/linked-banks`

| Trường | Ràng buộc trong request DTO |
| --- | --- |
| `bankCode` | Chuỗi không rỗng, tối đa 20 ký tự |
| `bankName` | Chuỗi không rỗng, tối đa 100 ký tự |
| `accountNumber` | Chuỗi không rỗng, tối đa 50 ký tự |
| `holderName` | Chuỗi không rỗng, tối đa 100 ký tự |

```json
{
  "bankCode": "VCB",
  "bankName": "Vietcombank",
  "accountNumber": "0123456789",
  "holderName": "NGUYEN VAN A"
}
```

Trả `201 Created` với `data` là `LinkedBankResponse`: `id`, `walletId`, `bankCode`, `bankName`, `accountNumberMasked`, `holderName`, `status`, `linkedAt`, `unlinkedAt`. Số tài khoản chỉ được lưu ở dạng che (`******6789`).

### `GET /api/v1/linked-banks`

Trả mảng `LinkedBankResponse` đang `ACTIVE` của ví; có thể rỗng.

### `DELETE /api/v1/linked-banks/{id}`

Hủy liên kết bằng cách đổi trạng thái sang `UNLINKED` (không xóa vật lý). Trả `200 OK`, không có `data`. Liên kết không tồn tại, đã hủy, hoặc không thuộc ví trả `404`.

## 6. Giao dịch

Ba endpoint `POST` dùng `amount` bắt buộc (số nguyên từ 1 đến 1 000 000 000 000, theo đơn vị nhỏ nhất của loại tiền của ví; vượt giới hạn trả `400`) và `description` tùy chọn (tối đa 255 ký tự). `referenceCode` do **server sinh**; client chống gửi trùng bằng `Idempotency-Key` (mục 1).

Thành công trả `200 OK` với `data` là `TransactionResponse`:

| Trường trong `data` | Ý nghĩa |
| --- | --- |
| `id`, `referenceCode`, `type` | ID, mã tham chiếu server sinh, loại `TOPUP`/`WITHDRAW`/`TRANSFER` |
| `sourceWalletId`, `targetWalletId` | ID ví nguồn/đích; phía không áp dụng là `null` |
| `linkedBankAccountId` | ID liên kết ngân hàng; `null` khi chuyển tiền nội bộ |
| `amount`, `description`, `createdAt` | Số tiền, mô tả và thời điểm tạo |

Phản hồi không có số dư mới; client gọi `GET /api/v1/wallets/{id}` nếu cần.

**Đảm bảo khi chạy đồng thời:** số dư được trừ/cộng bằng một câu `UPDATE` có điều kiện, không đọc rồi ghi lại. Nhiều lệnh chi đồng thời trên cùng ví không bao giờ làm số dư âm: lệnh nào vượt số dư còn lại nhận `400 Insufficient balance`. Chuyển tiền cập nhật hai ví theo thứ tự ID để tránh deadlock; số dư hai ví và bản ghi sổ cái được commit cùng nhau hoặc không có gì thay đổi.

### `POST /api/v1/transactions/topup`

```json
{
  "linkedBankAccountId": 1,
  "amount": 100000,
  "description": "Nap tien"
}
```

`linkedBankAccountId` phải thuộc ví được chọn và đang `ACTIVE`; liên kết đã hủy trả `400`, không tồn tại trả `404`. Ví không hoạt động trả `400`.

### `POST /api/v1/transactions/withdraw`

Body giống topup. Thiếu tiền, ví không hoạt động, liên kết đã hủy hoặc dữ liệu không hợp lệ trả `400`; ví/liên kết không tồn tại trả `404`.

### `POST /api/v1/transactions/transfer`

```json
{
  "targetWalletNumber": "482019375610",
  "amount": 20000,
  "description": "Chuyen tien"
}
```

`walletId` (nếu có) là **ví nguồn**. Ví đích xác định bằng `targetWalletNumber`. Hai ví phải cùng loại tiền; khác loại trả `400`. Chuyển vào chính ví mình, thiếu tiền hoặc ví không hoạt động trả `400`; không tìm thấy ví trả `404`.

### `GET /api/v1/transactions`

Lịch sử giao dịch của ví (cả tiền vào và tiền ra), mới nhất trước, phân trang bằng cursor:

| Query | Ý nghĩa |
| --- | --- |
| `walletId` | Ví cần xem; mặc định ví VND |
| `limit` | Số dòng mỗi trang, `1`–`100`, mặc định `20` |
| `cursor` | `nextCursor` của trang trước; bỏ trống để lấy trang đầu |

```json
{
  "timestamp": "2026-12-14T10:00:00",
  "status": 200,
  "message": "Success",
  "data": {
    "items": [ { "id": 103, "referenceCode": "…", "type": "TOPUP", "amount": 100000, "createdAt": "2026-12-14T09:58:12.345" } ],
    "nextCursor": "MjAyNi0xMi0xNFQwOTo1ODoxMi4zNDV8MTAz",
    "hasMore": true
  }
}
```

- `nextCursor` là chuỗi mờ (opaque); client không tự tạo hoặc sửa. Trang cuối có `hasMore: false` và `nextCursor: null`.
- Thứ tự là `createdAt` giảm dần, cùng thời điểm thì `id` giảm dần, nên đi hết các trang không bỏ sót hay lặp dòng nào, kể cả khi có giao dịch mới chen vào giữa chừng (giao dịch mới chỉ xuất hiện ở trang đầu của lần đọc sau).
- `limit` ngoài khoảng hoặc `cursor` sai định dạng trả `400`.

## 7. Tài liệu API

- Khi chạy backend: `GET /v3/api-docs` và giao diện `/swagger-ui.html`.
- Bản OpenAPI JSON đã lưu trong repo: [`swaggerAPI/api-docs.json`](swaggerAPI/api-docs.json).
- Bộ request mẫu chạy được bằng Postman/Newman: [`postman/`](postman/).
