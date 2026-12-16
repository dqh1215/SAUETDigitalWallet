# I4. Nhiều ví cho một người dùng (VND + USD)

Ở Pha 1, quan hệ User–Wallet là 1:1 (`UNIQUE (user_id)`). Đây là gợi ý về nghiệp vụ từ nhóm Pha 1. Pha 2 cho mỗi người dùng một ví VND mặc định, và tạo thêm được tối đa một ví USD. Mọi API ví, liên kết ngân hàng và giao dịch nhận thêm tham số `walletId` để chọn ví. Ràng buộc quan trọng nằm ở **database**, không chỉ ở code: mỗi loại tiền một ví, đúng một ví mặc định, không chuyển tiền khác loại tiền.

Kết quả: bài stress `v2` chạy với 1.300 ví (700 VND và 600 USD) và 359.511 giao dịch. Kiểm toán DB cho **0** ví âm và **0** lệch sổ cái. Chuyển từ VND sang USD bị chặn **trước khi** đụng tới số dư.

**Thuộc tính chất lượng:** khả năng mở rộng tính năng (modifiability), tính toàn vẹn dữ liệu, bảo mật (kiểm soát quyền sở hữu).

**Pattern / tactic:** ràng buộc toàn vẹn ở tầng dữ liệu (CHECK, UNIQUE, cột sinh tự động), giữ tương thích ngược với API Pha 1.

## 1. Thay đổi

| | Pha 1 | Pha 2 |
| --- | --- | --- |
| Quan hệ | User 1 : 1 Wallet | User 1 : N Wallet. Ví VND được tạo khi đăng ký và là ví mặc định. Ví USD tạo qua `POST /wallets` |
| Đơn vị tiền | `balance` (đồng) | `balance` là số nguyên ở đơn vị nhỏ nhất (đồng / cent), thêm cột `currency` |
| Ràng buộc DB | `UNIQUE (user_id)` | `UNIQUE (user_id, currency)`. `CHECK currency IN ('VND','USD')`. `CHECK` ví VND là mặc định, ví USD thì không. Cột sinh `default_marker` + `UNIQUE` bảo đảm **đúng một** ví mặc định cho mỗi người dùng ([`digitalwallet_multiwallet.sql`](../../digitalwallet-database/digitalwallet_multiwallet.sql)) |
| Chọn ví | Luôn là ví duy nhất | `?walletId=` tùy chọn trên mọi API ví, ngân hàng và giao dịch. Không truyền thì dùng ví mặc định, nên client Pha 1 vẫn chạy. Ví không thuộc người gọi thì trả `404`, không lộ là ví đó có tồn tại |
| Chuyển tiền | Không có khái niệm loại tiền | Hai ví khác `currency` thì trả `400` (`CurrencyMismatchException`), kiểm tra trước mọi thay đổi số dư |
| Tạo ví song song | — | Trùng loại tiền thì trả `409`. Trùng số ví ngẫu nhiên thì thử lại với số mới (`WalletCreationRetry`) |
| API mới | — | `GET /wallets`, `POST /wallets`, `GET /wallets/{id}`. Giữ nguyên `GET /wallets/me` |

Có hướng dẫn chuyển dữ liệu Pha 1 đang chạy (backup, đối chiếu số dư trước và sau): [multiwallet-integration.md](../multiwallet-integration.md).

## 2. Cách kiểm chứng

| Mức | Bài kiểm tra |
| --- | --- |
| Endpoint | `WalletEndpointTest` (10 ca), `TransactionWalletSelectionEndpointTest` (8 ca), cùng các bộ test liên kết ngân hàng có `walletId` |
| Tích hợp MySQL thật | Chuyển VND→USD bị chặn và số dư hai ví không đổi (`TransactionConcurrencyIntegrationTest`). Ràng buộc DB ở tầng lưu trữ (`WalletBalancePersistenceTest`) |
| Tải (k6 `WORKLOAD=v2`) | Hành động `createWallet` (3%) tạo ví USD. Nạp, rút và chuyển chạy trên cả hai ví; k6 theo dõi số dư VND và USD tách riêng |
| Kiểm toán DB | Sau stress `v2`: 1.300 ví, mỗi ví đều khớp sổ cái |

## 3. Kết quả

| Kiểm tra | Kết quả |
| --- | --- |
| Stress `v2`: số ví / giao dịch | 1.300 (700 VND + 600 USD) / 359.511 |
| Ví âm, lệch sổ cái | **0 / 0** |
| `createWallet` trong stress | 600/600 thành công |
| Chuyển VND → USD | `400`, số dư không đổi |
| Truy cập ví của người khác | `404` |

## 4. Đánh đổi và hạn chế

- **Chưa có quy đổi tỉ giá.** Hai loại tiền tách biệt hoàn toàn. Đổi tiền giữa các loại cần nguồn tỉ giá và phí, đó là tính năng mới nằm ngoài phạm vi Pha 2.
- Danh sách loại tiền (`VND`, `USD`) được cố định ở `CHECK` trong DB và trong code. Muốn thêm loại tiền mới thì phải có migration.
