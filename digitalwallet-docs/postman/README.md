# Postman / Newman — hồi quy Pha 2

[`DigitalWallet-Phase2.postman_collection.json`](DigitalWallet-Phase2.postman_collection.json) chạy toàn bộ luồng chính theo thứ tự, mỗi lần chạy tự đăng ký hai người dùng mới nên chạy lại bao nhiêu lần cũng được:

1. **Auth**: đăng ký, đăng nhập, trùng username (`409`), sai mật khẩu (`401`).
2. **Wallets**: ví VND mặc định, tạo ví USD, trùng loại tiền (`409`), loại tiền không hỗ trợ (`400`), đọc ví người khác (`404`).
3. **Linked banks**: liên kết, che số tài khoản, lọc theo `walletId`.
4. **Transactions**: UC1 (gửi lại cùng `Idempotency-Key` → cùng `referenceCode`, `Idempotent-Replayed: true`, số dư chỉ cộng một lần; khác body → `422`), thiếu/sai key (`400`), chuyển khác loại tiền (`400`), rút quá số dư (`400`), ngân hàng đã hủy (`400`), kiểm tra số dư cuối của cả hai người.
5. **History**: phân trang `limit` + `cursor`, cursor sai (`400`).

Chạy với stack đang chạy (`make up`):

```bash
make api-test
```

hoặc mở collection bằng Postman, đặt biến `baseUrl` (mặc định `http://localhost:8080`) và chạy cả collection theo thứ tự.
