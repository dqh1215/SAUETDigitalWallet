# I5. Xử lý lỗi, độ bền vận hành và bảo mật

Pha 1 có nhiều lỗi nhỏ nhưng ảnh hưởng tới người dùng và người vận hành:
- Body JSON sai thì trả `500` kèm thông điệp nội bộ.
- Vẫn nạp và rút được qua tài khoản ngân hàng đã hủy liên kết.
- App chạy được với JWT secret mặc định viết sẵn trong code.
- Schema bị Hibernate tự sửa khi khởi động.
- Quá tải thì trả `500`, không cho client biết có nên gửi lại hay không.

Pha 2 gom xử lý lỗi về một chỗ, phân loại đúng mã HTTP và siết lại cấu hình.

Kết quả: cả 5 ca FAIL của bộ test baseline Pha 1 đều đã sửa. Toàn bộ test suite là **280/280 PASS**. Bộ hồi quy end-to-end Newman: **42 request, 60 assertion, 0 lỗi**.

**Thuộc tính chất lượng:** tính khả dụng (usability của API: mã lỗi đúng, có hướng dẫn thử lại), tính sẵn sàng (fail-fast, load shedding), bảo mật, khả năng kiểm thử.

**Pattern / tactic:** Centralized Exception Handling, Exception Shielding (không lộ chi tiết nội bộ), Fail-fast Configuration, Load Shedding kèm `Retry-After`, Input Validation, Schema Validation.

## 1. Thay đổi

### Phân loại lỗi (một `GlobalExceptionHandler` duy nhất)

| Tình huống | Pha 1 | Pha 2 |
| --- | --- | --- |
| Body thiếu hoặc JSON sai cú pháp | `500` | `400` |
| Tham số đường dẫn sai kiểu (`/linked-banks/abc`) | `500` | `400` |
| Thiếu header hoặc tham số bắt buộc | `500` | `400`, có ghi rõ tên header hoặc tham số |
| Vi phạm ràng buộc dữ liệu (trùng username…) | `500` lộ tên constraint | `409`, không lộ chi tiết |
| Tranh chấp khóa sau khi đã tự thử lại | `409` | `409` kèm `Retry-After: 1` |
| Hết kết nối DB (quá tải) | `500` | `503` kèm `Retry-After: 1` |
| Lỗi không lường trước | `500` kèm thông điệp exception | `500` với `message` cố định `Internal server error`; chi tiết chỉ ghi vào log |
| URL hoặc method không tồn tại | `500` | `404` / `405` |

Các handler cục bộ trong `WalletController` và `LinkedBankController` được gộp vào handler chung, nên mọi endpoint có cùng định dạng lỗi.

### Nghiệp vụ và dữ liệu

| Vấn đề | Pha 2 |
| --- | --- |
| Nạp và rút qua liên kết ngân hàng `UNLINKED` vẫn thành công | Kiểm tra liên kết đang `ACTIVE`, nếu không thì trả `400` |
| Số tiền không giới hạn trên, có thể tràn `BIGINT` | `@Max` 10¹² cho mỗi lệnh; cộng tiền có chặn tràn số |
| Đăng ký song song trùng username hoặc email ra lỗi `500` | Trả `409` |
| Giờ lưu theo múi giờ của máy chủ | Thống nhất UTC cho cả ứng dụng và JVM |
| Schema do Hibernate tự sửa (`ddl-auto=update`) | `ddl-auto=validate`: thiếu migration thì app **dừng ngay khi khởi động**. Docker Compose tự chạy đủ 4 migration theo thứ tự |

### Bảo mật và cấu hình

| Vấn đề | Pha 2 |
| --- | --- |
| JWT secret có giá trị mặc định viết sẵn trong code | `APP_JWT_SECRET` **bắt buộc** và dài ít nhất 32 byte; thiếu hoặc quá ngắn thì app không khởi động. Khóa được dựng một lần (`JwtKeys`) |
| `expiresIn` của API đăng nhập viết cứng | Đọc từ `app.jwt.expiration-ms`; giá trị không dương thì app không khởi động |
| Số tài khoản ngắn bị lộ khi che | Che đúng cả với số ngắn |
| Kết nối DB bị giữ suốt request (`open-in-view`) | Tắt. Pool có cấu hình kích thước (`DB_POOL_SIZE`), timeout và tắt máy mềm (graceful shutdown) |

## 2. Cách kiểm chứng

| Mức | Bài kiểm tra |
| --- | --- |
| Unit | `GlobalExceptionHandlerTest` (không lộ SQL, 404/405, 409/503 kèm `Retry-After`), `JwtKeysTest`, `LoginEndpointTest` |
| Endpoint | Các ca baseline LB-28, LB-29, ULB-09, TU-12, WD-11; các ca vượt số tiền tối đa |
| End-to-end | Bộ Postman chạy bằng Newman trên Docker stack thật: `make up && make api-test` ([collection](../postman/)) |
| Khởi động | Thiếu hoặc ngắn `APP_JWT_SECRET` thì app dừng. Schema thiếu migration thì app dừng (`validate`) |

## 3. Kết quả

| Ca baseline | Pha 1 | Pha 2 |
| --- | --- | --- |
| LB-28: có JWT nhưng không gửi body | `500` | **`400`** |
| LB-29: JSON sai cú pháp | `500` | **`400`** |
| ULB-09: ID đường dẫn không phải số | `500` | **`400`** |
| TU-12: nạp qua liên kết `UNLINKED` | `200` | **`400`** |
| WD-11: rút qua liên kết `UNLINKED` | `200` | **`400`** |

| Bộ kiểm thử | Kết quả |
| --- | --- |
| JUnit (unit, endpoint, tích hợp MySQL) | **280 / 280 PASS** |
| Newman end-to-end | **42 request, 60 assertion, 0 lỗi** |

Chi tiết từng bộ test: [endpoint-test-results.md](../testing/endpoint-test-results.md).

## 4. Đánh đổi và hạn chế

- **Fail-fast làm việc khởi động khắt khe hơn.** Quên đặt `APP_JWT_SECRET` hoặc quên chạy migration thì app không lên. Đây là chủ đích: một lỗi cấu hình lộ ra ngay lúc triển khai thì tốt hơn chạy với khóa yếu hoặc schema lệch.
- **Chưa có giới hạn tần suất request (rate limiting)** và chưa có metrics hay giám sát tập trung. Xem README, mục Hướng phát triển.
