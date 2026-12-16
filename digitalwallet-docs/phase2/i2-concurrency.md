# I2. Cập nhật số dư nguyên tử: hết lỗi 409, không chi vượt số dư (UC2)

Ở Pha 1, giao dịch đọc số dư vào Java, kiểm tra, rồi ghi lại, và dựa vào `@Version` (optimistic lock) để phát hiện ghi chồng. Khi hai request cùng sửa một ví, request sau bị từ chối bằng `409 Conflict`. Kết quả là 1.119 lệnh chuyển tiền hợp lệ thất bại trong bài stress 30 phút. Pha 2 chuyển phần kiểm tra và ghi vào **một câu `UPDATE` có điều kiện** để MySQL tự xếp hàng các lệnh trên cùng một dòng.

Kết quả trên cùng phần cứng và cùng workload: lỗi `409` giảm từ **1.119 → 0**, tổng request xử lý trong 30 phút tăng **+60,1%** (315.555 → 505.192), và **0** lần chi vượt số dư.

**Thuộc tính chất lượng:** hiệu năng (thông lượng), tính sẵn sàng (không từ chối request hợp lệ), tính nhất quán.

**Pattern / tactic:** Atomic Compare-and-Set (conditional update), Resource Ordering (chống deadlock), Retry with Exponential Backoff + Jitter, Bounded Wait (timeout chờ khóa), Bounded Resource Pool.

## 1. Thay đổi

| | Pha 1 | Pha 2 |
| --- | --- | --- |
| Trừ và cộng tiền | `SELECT` số dư → kiểm tra trong Java → `UPDATE` cả entity. `@Version` lệch thì trả `409`. | `UPDATE wallets SET balance = balance - :amt, version = version + 1, updated_at = :now WHERE id = :id AND status = 'ACTIVE' AND balance >= :amt`. MySQL khóa dòng, nên các lệnh chạy lần lượt. Câu lệnh trả về 0 dòng nghĩa là không đủ tiền hoặc ví không hoạt động, và service đọc lại ví để báo đúng lỗi (`400` hoặc `404`). Cộng tiền có chặn tràn `BIGINT`. |
| Chuyển tiền giữa hai ví | Không có thứ tự khóa cố định. Hai lệnh chuyển chéo A→B và B→A có thể khóa chéo nhau. | Luôn khóa ví có **id nhỏ hơn trước**. Nếu ví nguồn đã không đủ tiền thì từ chối luôn, không khóa ví đích. |
| Deadlock hoặc hết thời gian chờ khóa | Trả lỗi cho client. | `RetryingExecutor` thử lại, tổng cộng tối đa 3 lần chạy (chờ ngẫu nhiên trong khoảng 20 ms … 20 ms × 2ⁿ, gọi là full jitter). Chỉ thử lại lỗi khóa, không bao giờ thử lại lỗi nghiệp vụ. Hết lượt thì trả `409` kèm `Retry-After: 1`. |
| Thời gian chờ khóa | Mặc định của InnoDB là 50 s. | 5 s (`innodb_lock_wait_timeout`, đặt qua Hikari `connection-init-sql`). |
| Pool kết nối | Mặc định 10, đi kèm `open-in-view` giữ kết nối suốt request. | 20 (`DB_POOL_SIZE`), tắt `open-in-view`, timeout lấy kết nối 5 s. Hết kết nối thì trả `503` kèm `Retry-After` thay vì `500` (PR #33). |
| BCrypt khi đăng ký và đăng nhập | Băm mật khẩu trong lúc đang giữ transaction và kết nối DB. | Băm **trước** khi mở transaction, và chỉ băm một lần kể cả khi phải thử lại do trùng số ví. |

Code: `WalletBalancePort` / `WalletBalanceAdapter` (persistence), `TransactionService` (thứ tự khóa), `RetryingExecutor` (application).

## 2. Cách kiểm chứng

| Mức | Bài kiểm tra |
| --- | --- |
| Unit | Thứ tự khóa theo id (`InOrder`); khác loại tiền thì không đụng số dư; trừ tiền lỗi thì đọc lại ví và báo đúng lỗi; retry chỉ chạy với lỗi khóa (`TransactionServiceTest`, `RetryingExecutorTest`) |
| Tích hợp MySQL thật (`TransactionConcurrencyIntegrationTest`) | Số dư 100, hai lệnh rút 60 song song. 10 lệnh rút 20 song song từ ví có 100. 40 lệnh chuyển chéo A↔B song song. Hai lệnh chuyển 60 song song từ ví có 100. 10 lệnh nạp và 10 lệnh rút song song |
| Tải (k6, `--seed 42`) | Stress 30 phút, 10 bậc tải tới 600 VU / 1.000 RPS, so với mốc Pha 1 trên cùng loại máy Kaggle. `WORKLOAD=v2` thêm hành động `doubleSpend`: hai lệnh chi `A + B > N` gửi song song qua `http.batch` |
| Kiểm toán DB sau tải | Không ví nào âm; số dư mỗi ví bằng tổng nạp vào trừ tổng chi ra trong sổ cái |

## 3. Kết quả

### Tính đúng (MySQL thật)

| Kịch bản | Kỳ vọng | Kết quả |
| --- | --- | --- |
| Số dư 100, hai lệnh rút 60 song song | 1 thành công, 1 báo thiếu tiền, còn 40 | **Đúng** |
| Số dư 100, 10 lệnh rút 20 song song | 5 thành công, 5 báo thiếu tiền, còn 0 | **Đúng** |
| 40 lệnh chuyển chéo A↔B song song | 40 thành công, không deadlock, tổng tiền không đổi | **Đúng** |
| Số dư 100, chuyển 60 sang B và 60 sang C song song | 1 thành công, còn 40 | **Đúng** |

### Dưới tải (stress 30 phút)

| | Pha 1 | Pha 2 `v1` | Pha 2 `v2` |
| --- | ---: | ---: | ---: |
| Tổng request | 315.555 | **505.192** (+60,1%) | **636.156** |
| Thông lượng trung bình | ~175 req/s | **280,2 req/s** | **353,2 req/s** |
| Lỗi `409` | 1.119 (1,22% số lệnh chuyển) | **0** | **0** |
| Tỉ lệ thành công | 99,65% | 99,998% | 99,9994% |
| `double_spend` (UC2) | không đo được | — | **0** |
| Ví âm / lệch sổ cái (kiểm toán DB) | 0 / — | **0 / 0** | **0 / 0** |

Chi tiết, biểu đồ CPU, RAM và luồng MySQL: [Report_v2.md](../stress-test/Report_v2.md).

**Nhận xét:**
- **Lỗi 409 ở Pha 1 không phải do quá tải mà do thiết kế.** Optimistic lock từ chối mọi request đến sau trên cùng một ví, kể cả khi số dư vẫn đủ. UPDATE có điều kiện cho các request này **chờ lượt rồi xử lý đúng**. Chúng chỉ bị từ chối khi thật sự không đủ tiền.
- **Thông lượng tăng vì không còn phải làm lại.** Ở Pha 1, mỗi lệnh bị 409 là một lượt công cốc, và client phải gửi lại. Ở Pha 2, mỗi lệnh chỉ cần một câu UPDATE, không cần đọc trước.
- **Thứ tự khóa theo id loại bỏ deadlock.** 40 lệnh chuyển chéo song song đều thành công ngay, không phải dùng đến retry.

## 4. Đánh đổi và hạn chế

- **Độ trễ cao ở đỉnh tải** (p95 2,2–2,8 s) là do **máy bị bão hòa CPU**: k6 và ứng dụng chạy chung một máy Kaggle, CPU tối đa 100%. Không phải do khóa. Ở các bậc tải nhỏ hơn (2 máy, `load` 10 phút), p95 là 113 ms.
- **Một ví "nóng"** nhận rất nhiều lệnh cùng lúc vẫn phải xử lý tuần tự, vì khóa dòng là cố ý. Muốn vượt giới hạn này phải chia nhỏ số dư hoặc dùng hàng đợi theo ví, và chấp nhận xử lý bất đồng bộ. Hiện nhóm chưa làm (xem README, mục Hướng phát triển).
- Ở đỉnh 1.000 RPS có 9 + 4 request hết thời gian chờ kết nối DB. Từ PR #33, các request này nhận `503` kèm `Retry-After` thay vì `500`.
