# I1. Idempotency-Key: gửi lặp chỉ trừ tiền một lần (UC1)

Ở Pha 1, server tự sinh `reference_code` cho mọi request. Server không phân biệt được "client gửi lại vì mất phản hồi" với "một thanh toán mới", nên mỗi lần gửi lại đều trừ tiền thêm. Pha 2 bắt buộc client gửi header `Idempotency-Key`. Server lưu key cùng một transaction với số dư và sổ cái.

Kết quả: 20 request song song cùng key chỉ tạo **1** giao dịch. Cả 19 request còn lại nhận **đúng** giao dịch đó, không nhận lỗi. Hai bài stress 30 phút với 688.387 giao dịch có **0** lần trừ tiền hai lần.

**Thuộc tính chất lượng:** độ tin cậy, tính nhất quán dữ liệu (reliability, consistency). Không nhằm cải thiện hiệu năng.

**Pattern / tactic:** Idempotent Receiver, Request Fingerprint (băm nội dung request).

## 1. Thay đổi

| | Pha 1 | Pha 2 |
| --- | --- | --- |
| Nhận diện request lặp | Không có. `reference_code` là UUID ngẫu nhiên do server sinh. | Header `Idempotency-Key` (UUID) **bắt buộc** với `topup`, `withdraw`, `transfer`. Thiếu hoặc sai định dạng thì trả `400`. |
| Phạm vi của key | — | Theo người dùng: `UNIQUE (user_id, idem_key)`. Hai người dùng trùng key không ảnh hưởng nhau và không biết key của nhau. |
| So khớp nội dung | — | SHA-256 trên các trường của request (loại lệnh, ví, số tiền, đích, mô tả…), có tiền tố độ dài từng trường để không thể ghép chuỗi giả. Cùng key nhưng khác nội dung thì trả `422`. |
| Ranh giới transaction | — | Ghi key, cập nhật số dư và ghi sổ cái commit **trong cùng một transaction**. Không có trạng thái "đã trừ tiền nhưng chưa lưu key". |
| Request trùng đến cùng lúc | — | Request thứ hai bị ràng buộc `UNIQUE` chặn và chờ request đầu commit. Sau đó nó đọc lại kết quả trong một transaction mới rồi trả về giao dịch gốc, kèm header `Idempotent-Replayed: true`. Nếu request đầu chưa xong thì trả `409` kèm `Retry-After: 1`. |
| Lỗi nghiệp vụ (thiếu tiền…) | — | Transaction rollback nên key không được lưu. Client có thể gửi lại cùng key sau khi đã sửa nguyên nhân. |
| Vòng đời key | — | Giữ 24 giờ (`app.idempotency.ttl-hours`). Một job dọn key hết hạn mỗi giờ, xóa theo lô 1.000 dòng để không khóa bảng lâu. |

Bảng mới `idempotency_keys`: [`digitalwallet_p2_idempotency.sql`](../../digitalwallet-database/digitalwallet_p2_idempotency.sql).

```mermaid
sequenceDiagram
    participant C as Client
    participant F as IdempotentTransactionFacade
    participant X as IdempotentTxExecutor (@Transactional)
    participant DB as MySQL
    C->>F: POST /transfer + Idempotency-Key
    F->>X: execute (qua RetryingExecutor)
    X->>DB: INSERT idempotency_keys (user, key, hash)
    alt key mới
        X->>DB: UPDATE số dư có điều kiện + INSERT transactions
        X->>DB: gắn transaction_id vào key, COMMIT
        F-->>C: 200 (giao dịch mới)
    else trùng key (UNIQUE)
        X-->>F: rollback
        F->>DB: đọc key ở transaction mới (IdempotencyReplayReader)
        alt khác hash
            F-->>C: 422
        else đã hoàn tất
            F-->>C: 200 + Idempotent-Replayed: true (giao dịch cũ)
        else chưa hoàn tất
            F-->>C: 409 + Retry-After: 1
        end
    end
```

## 2. Cách kiểm chứng

| Mức | Bài kiểm tra | Ở đâu |
| --- | --- | --- |
| Unit | Hash ổn định và phân biệt từng trường; facade xử lý đủ các nhánh replay, 422, 409 | `RequestHasherTest`, `IdempotentTransactionFacadeTest`, `IdempotencyReplayReaderTest` |
| Endpoint | Thiếu hoặc sai key trả 400; replay có header `Idempotent-Replayed` | `IdempotencyHeaderEndpointTest` |
| Tích hợp MySQL thật | **20 request song song cùng key** | `TransactionConcurrencyIntegrationTest` |
| Tải (k6 `WORKLOAD=v2`) | Hành động `retryDuplicate` chiếm 8% workload: gửi lại cùng key và body, kiểm tra `referenceCode` trùng và số dư chỉ đổi một lần. Chỉ số `duplicate_charged` | [Report_v2.md](../stress-test/Report_v2.md) |
| Kiểm toán DB sau tải | Mỗi giao dịch khớp đúng một `idempotency_keys`; số dư khớp sổ cái | `full_dump.sql` của 2 bài stress |

## 3. Kết quả

| Kiểm tra | Pha 1 | Pha 2 |
| --- | --- | --- |
| 20 request song song cùng key: số giao dịch tạo ra | 20 (key không tồn tại) | **1** |
| 20 request song song cùng key: số request nhận lỗi | — | **0** (19 request nhận lại giao dịch gốc) |
| Stress `v2` 30 phút: `duplicate_charged` | không đo được | **0** |
| Kiểm toán DB `stress_v1`: giao dịch / key | — | 328.876 / 328.876 (khớp 1:1) |
| Kiểm toán DB `stress_v2`: giao dịch / key | — | 359.511 / 359.511 (khớp 1:1) |

**Nhận xét:**
- **Request trùng đến cùng lúc vẫn nhận được kết quả đúng, không nhận lỗi.** Nhiều cách làm đơn giản chỉ dựa vào `UNIQUE` trên `reference_code`. Với cách đó, bản sao đến sau bị rollback và client nhận lỗi, dù tiền không sai. Đọc lại kết quả trong một transaction mới giúp client luôn nhận được giao dịch gốc.
- **Không gọi ra ngoài trong transaction.** Topup và withdraw chỉ ghi DB, nên rollback là đủ để đảm bảo nguyên tử. Không có tình huống "ngân hàng đã trừ tiền nhưng ví chưa cộng".

## 4. Đánh đổi và hạn chế

- **Bắt buộc có key** đổi hợp đồng API. Client cũ không gửi header sẽ nhận `400`. Đây là chủ đích: một key tùy chọn thì không bảo vệ được client quên gửi.
- **Thêm một lần ghi** (`INSERT idempotency_keys`) trên mỗi lệnh ghi. Chi phí này nhỏ so với UPDATE số dư và INSERT sổ cái, và các bài tải không cho thấy thông lượng giảm.
- Sau 24 giờ key bị xóa. Gửi lại một request cũ hơn thời hạn đó sẽ được coi là request mới. Hợp đồng API đã ghi rõ điều này.
