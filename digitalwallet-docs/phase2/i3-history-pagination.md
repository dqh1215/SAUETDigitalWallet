# I3. Lịch sử giao dịch: phân trang keyset và index đúng thứ tự sắp xếp

Ở Pha 1, `GET /transactions` trả **toàn bộ** lịch sử của ví trong một lần gọi. Câu truy vấn dùng `source_wallet_id = ? OR target_wallet_id = ?`, nên MySQL không dùng được index nào: nó quét cả bảng, lọc, rồi sắp xếp. Ví càng nhiều giao dịch, và bảng càng lớn, thì request càng chậm và payload càng nặng. Pha 2 trả từng trang bằng **cursor** (keyset pagination). Mỗi trang chỉ đọc đúng số dòng cần trả.

Kết quả với một ví có 20.000 giao dịch trong bảng 200.000 dòng: thời gian truy vấn trong MySQL giảm từ **52,2 ms → 0,44 ms** (khoảng 120 lần). Số dòng phải đọc giảm từ 200.000 → 42. Trang sâu (dòng thứ ~10.000) **nhanh như trang đầu**.

**Thuộc tính chất lượng:** hiệu năng (độ trễ đọc), khả năng mở rộng theo kích thước dữ liệu.

**Pattern / tactic:** Keyset (Seek) Pagination, Covering Sort Index, tách `OR` thành `UNION ALL` để mỗi nhánh dùng index riêng.

## 1. Thay đổi

| | Pha 1 | Pha 2 |
| --- | --- | --- |
| API | `GET /transactions` trả mảng toàn bộ lịch sử | `GET /transactions?limit=20&cursor=…` trả `{items, nextCursor, hasMore}`. `limit` từ 1 đến 100, mặc định 20. `nextCursor` là `null` ở trang cuối |
| Cursor | — | Chuỗi base64url mờ, mã hóa `(createdAt, id)` của dòng cuối trang. Client không cần hiểu, chỉ gửi lại. Cursor sai định dạng thì trả `400` |
| Truy vấn | `WHERE source = ? OR target = ? ORDER BY created_at DESC`: quét cả bảng và sắp xếp toàn bộ | Hai nhánh `UNION ALL` (ví là nguồn / ví là đích). Mỗi nhánh `ORDER BY created_at DESC, id DESC LIMIT n+1` trên index riêng, sau đó gộp và lấy `n+1` dòng. Dòng thừa cho biết còn trang sau hay không |
| Index | `(source_wallet_id, created_at DESC)`, `(target_wallet_id, created_at DESC)` | `(source_wallet_id, created_at, id)`, `(target_wallet_id, created_at, id)`. Có thêm `id` nên khớp đúng thứ tự `ORDER BY created_at DESC, id DESC`, và MySQL quét ngược index rồi dừng sau `n` dòng ([`digitalwallet_p3_history_index.sql`](../../digitalwallet-database/digitalwallet_p3_history_index.sql)) |
| Điều kiện cursor | — | `created_at < :t OR (created_at = :t AND id < :id)`. Xem mục 3 về lý do không dùng dạng `(created_at, id) < (:t, :id)` |
| Hai giao dịch cùng `created_at` | — | `id` phân định thứ tự, nên không bỏ sót và không lặp dòng giữa các trang |

## 2. Cách đo

- **Dữ liệu:** 100 ví, 200.000 giao dịch chuyển tiền. Ví số 1 tham gia 20.000 giao dịch (một nửa là nguồn, một nửa là đích), mỗi giao dịch cách nhau 1 giây ([`bench/history_seed.sql`](bench/history_seed.sql)).
- **Hai database giống hệt dữ liệu** trên cùng một MySQL 8.4: `bench_p1` có migration 1–3 (index Pha 1), `bench_p2` có migration 1–4 (index Pha 2) ([`bench/history_setup.sh`](bench/history_setup.sh)).
- **Chỉ số:** thời gian thực thi trong MySQL, đo bằng `EXPLAIN ANALYZE`, nên không lẫn độ trễ mạng hay driver. Mỗi trường hợp chạy 2 lần làm nóng, rồi lấy trung vị của 7 lần ([`bench/history_run.sh`](bench/history_run.sh), kết quả gốc [`bench/history_result.txt`](bench/history_result.txt)).
- **Kiểm tra tính đúng:** `TransactionHistoryPagingPersistenceTest` (MySQL thật) đi hết các trang, kể cả khi nhiều giao dịch trùng `created_at`, và so với danh sách đầy đủ. `GetTransactionsEndpointTest` kiểm tra `limit`, `cursor`, trang cuối và lỗi `400`. Bộ Postman kiểm tra trang cuối trả `nextCursor: null`.

## 3. Kết quả

![Thời gian truy vấn lịch sử giao dịch](figures/i3-history-latency.png)

| Trường hợp | Index | Dòng trả về | Thời gian trong MySQL (trung vị) |
| --- | --- | ---: | ---: |
| **Pha 1:** cả lịch sử, lọc bằng `OR` | Pha 1 | 20.000 | **52,2 ms** |
| Query mới, trang đầu | Pha 1 | 21 | 19,8 ms |
| **Pha 2:** query mới, trang đầu | Pha 2 | 21 | **0,44 ms** |
| Trang ở dòng ~10.000, cursor dạng `(created_at, id) < (…)` | Pha 2 | 21 | 8,41 ms |
| **Pha 2:** trang ở dòng ~10.000, cursor dạng range | Pha 2 | 21 | **0,43 ms** |

Kế hoạch thực thi (`EXPLAIN ANALYZE`):

| | Pha 1 | Pha 2 |
| --- | --- | --- |
| Cách đọc | `Table scan on transactions` → `Filter (source = 1 OR target = 1)` → `Sort` | Mỗi nhánh: `Index range scan … (reverse)` → `Limit 21` |
| Số dòng đọc | 200.000 (cả bảng) | 21 + 21 = 42 |
| Sắp xếp | filesort 20.000 dòng | chỉ gộp 42 dòng đã có sẵn thứ tự |

**Nhận xét:**
- **Cả query lẫn index đều cần đổi.** Chỉ đổi query mà giữ index Pha 1 thì vẫn mất 19,8 ms. Index cũ thiếu `id`, nên MySQL vẫn phải đọc hết 10.000 dòng của mỗi nhánh rồi sắp xếp lại. Thêm `id` vào index thì MySQL dừng ngay sau 21 dòng.
- **Phát hiện khi đo: cursor dạng row constructor không dùng được index.** Bản đầu tiên của Pha 2 viết điều kiện là `(created_at, id) < (:t, :id)`. Nó đúng về logic, nhưng MySQL không biến điều kiện này thành một khoảng quét index. MySQL đọc ngược từ dòng mới nhất và **bỏ qua từng dòng một** cho tới vị trí cursor: ở trang thứ ~500, nó đọc 5.021 dòng để trả 21. Viết lại thành `created_at < :t OR (created_at = :t AND id < :id)` thì MySQL dùng `Index range scan` và chỉ đọc 21 dòng (PR #34). Nhờ vậy chi phí mỗi trang **không phụ thuộc vào độ sâu**. Đây chính là ưu điểm của keyset so với `OFFSET`.
- **Payload cũng nhỏ đi:** mỗi trang 20 giao dịch thay vì 20.000 giao dịch trong một response JSON.

## 4. Đánh đổi và hạn chế

- **Không nhảy được tới trang bất kỳ.** Keyset chỉ cho đi tiếp từ cursor, không có "trang 37". Với lịch sử giao dịch, người dùng cuộn từ mới tới cũ, nên đây là đánh đổi hợp lý.
- **Đổi hợp đồng API:** response đổi từ mảng sang object `{items, nextCursor, hasMore}`. Tài liệu API và bộ Postman đã cập nhật.
- Số liệu trên đo thời gian truy vấn trong MySQL, không phải độ trễ end-to-end. Bài stress (`viewHistory` chiếm khoảng 6% request) không tách riêng được tác động của I3, vì ở đỉnh tải độ trễ bị CPU bão hòa chi phối.
