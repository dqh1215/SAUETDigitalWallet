# Tích hợp Multi-Wallet

Multi-Wallet giữ tiền theo đơn vị nhỏ nhất trong `balance` kiểu số nguyên. Ví VND dùng đồng, ví USD dùng cent. Đăng ký tạo ví VND mặc định với số dư 0. Mỗi người dùng có thể tạo thêm một ví USD.

## Kiểm tra schema và cập nhật Docker

Chạy các lệnh PowerShell tại thư mục chứa `docker-compose.yml`. Xem trạng thái container và schema hiện tại trước khi thay đổi database.

```powershell
docker compose ps
@'
SELECT DATABASE(), VERSION();
SHOW CREATE TABLE wallets\G
SELECT COUNT(*) AS wallets_before, COALESCE(SUM(balance), 0) AS vnd_balance_before FROM wallets;
'@ | docker exec -i dw-mysql sh -c 'MYSQL_PWD=$MYSQL_ROOT_PASSWORD mysql -uroot digitalwallet_db'
```

Schema cũ có `uq_wallets_user` và chưa có `currency`, `is_default` hay `default_marker`. Schema đã migrate có ba cột mới và các chỉ mục `uq_wallets_user_currency`, `uq_wallets_one_default`. Nếu đã migrate đầy đủ, bỏ qua bước chạy SQL. Nếu schema chỉ có một phần thay đổi hoặc kết quả kiểm tra có lỗi, dừng để xác minh trạng thái trước khi tiếp tục.

Sau khi đã xác nhận thời điểm cập nhật, build image mới trước rồi dừng app để ngừng ghi dữ liệu trong lúc backup và chuyển schema. Trong thời gian này, dừng cả các tác vụ có thể ghi trực tiếp vào database.

```powershell
docker compose build app
if ($LASTEXITCODE -ne 0) { throw 'Build failed' }
docker compose stop app
if ($LASTEXITCODE -ne 0) { throw 'Could not stop the app' }

$stamp = Get-Date -Format 'yyyyMMdd-HHmmss'
$remoteBackup = "/tmp/dw-before-multiwallet-$stamp.sql"
$localBackup = Join-Path $env:USERPROFILE "dw-before-multiwallet-$stamp.sql"
docker exec dw-mysql sh -c 'umask 077; set -C; MYSQL_PWD=$MYSQL_ROOT_PASSWORD mysqldump -uroot --single-transaction --no-tablespaces --set-gtid-purged=OFF --routines --events --triggers digitalwallet_db > $1' sh $remoteBackup
if ($LASTEXITCODE -ne 0) { throw 'Backup failed' }
docker cp "dw-mysql:${remoteBackup}" "$localBackup"
if ($LASTEXITCODE -ne 0 -or !(Test-Path -LiteralPath $localBackup)) { throw 'Backup copy failed' }
if ((Get-Item -LiteralPath $localBackup).Length -eq 0) { throw 'Backup is empty' }
```

Giữ bản sao SQL ở nơi chỉ người vận hành có quyền đọc. Vì các API cũ vẫn có thể ghi ví, hãy lấy lại số lượng và tổng số dư sau khi dừng ghi để làm mốc đối chiếu ngay trước migration.

```powershell
'SELECT COUNT(*) AS wallets_before, COALESCE(SUM(balance), 0) AS vnd_balance_before FROM wallets;' |
  docker exec -i dw-mysql sh -c 'MYSQL_PWD=$MYSQL_ROOT_PASSWORD mysql -uroot digitalwallet_db'
if ($LASTEXITCODE -ne 0) { throw 'Pre-migration check failed' }

Get-Content -Raw -Encoding UTF8 .\digitalwallet-database\digitalwallet_multiwallet.sql |
  docker exec -i dw-mysql sh -c 'MYSQL_PWD=$MYSQL_ROOT_PASSWORD mysql -uroot digitalwallet_db'
if ($LASTEXITCODE -ne 0) { throw 'Migration failed. Check the schema before restarting the app.' }

@'
SHOW CREATE TABLE wallets\G
SELECT currency, is_default, COUNT(*) AS wallets, COALESCE(SUM(balance), 0) AS total_balance
FROM wallets GROUP BY currency, is_default;
'@ | docker exec -i dw-mysql sh -c 'MYSQL_PWD=$MYSQL_ROOT_PASSWORD mysql -uroot digitalwallet_db'
if ($LASTEXITCODE -ne 0) { throw 'Post-migration check failed' }
```

Ngay sau migration, các ví cũ đều thuộc nhóm `VND / 1`. So sánh số lượng và tổng số dư nhóm này với mốc trước migration. Sau khi đối chiếu khớp, khởi động app bằng image đã build.

```powershell
docker compose up -d --no-deps --no-build app
if ($LASTEXITCODE -ne 0) { throw 'Could not start the app' }
docker compose ps
docker compose logs --tail 100 app
Invoke-WebRequest -UseBasicParsing http://localhost:8080/v3/api-docs
```

Migration thay đổi bảng `wallets` bằng một lệnh `ALTER TABLE`. Tệp SQL khởi tạo là schema cũ và có lệnh `DROP TABLE`. Nếu cần khôi phục, giữ app dừng và kiểm tra bản backup bằng cách phục hồi vào một MySQL độc lập trước khi quyết định phương án cho database đang sử dụng.

## Kiểm thử Swagger

Mở Swagger UI và chọn **Try it out** cho từng API. Dùng hai tài khoản kiểm thử mới với email khác nhau. Đăng nhập và dán `data.accessToken` của tài khoản đang dùng vào **Authorize**, Swagger sẽ tự thêm tiền tố `Bearer`. [Swagger UI trên Docker](http://localhost:8080/swagger-ui.html)

| Bước | API | Dữ liệu và kết quả cần kiểm tra |
| --- | --- | --- |
| 1 | `POST /api/v1/auth/register` | Gửi `{"username":"multiwallet_demo_a","password":"demo-test-123","fullName":"Demo A","email":"multiwallet-a@example.test"}`. Mong đợi `201`. Tạo tài khoản B với username và email riêng. |
| 2 | `POST /api/v1/auth/login` | Gửi `{"username":"multiwallet_demo_a","password":"demo-test-123"}`. Mong đợi `200`. Dùng token A cho các bước tiếp theo. |
| 3 | `GET /api/v1/wallets/me` | Mong đợi `200`, `currency = VND`, `isDefault = true`, `balance = 0`. Ghi lại `data.id` của ví VND. |
| 4 | `POST /api/v1/wallets` | Gửi `{"currency":"USD"}`. Mong đợi `201`, `balance = 0`, `isDefault = false`. Ghi lại ID ví USD và kiểm tra `walletNumber` khác ví VND. Gửi lại USD và gửi VND đều phải trả `409`. Gửi EUR phải trả `400`. |
| 5 | `GET /api/v1/wallets` | Mong đợi `200`, chỉ có hai ví của A với VND ở đầu. Gọi lại `GET /api/v1/wallets/me` để xác nhận ID VND vẫn như bước 3. |
| 6 | `GET /api/v1/wallets/{id}` | Dùng ID ví USD của A. Token A nhận `200`. Đăng nhập B và thay token, cùng ID phải trả `404`. |
| 7 | `POST /api/v1/linked-banks` | Dùng lại token A, chọn `walletId` bằng ID ví USD. Gửi body mẫu bên dưới. Mong đợi `201`, `data.walletId` là ID ví USD và `accountNumberMasked = "******6789"`. Ghi lại ID liên kết. Lặp lại với `walletId` bỏ trống để tạo liên kết trên VND. |
| 8 | `GET /api/v1/linked-banks` | Truy vấn với `walletId` của USD, rồi bỏ trống tham số. Mỗi kết quả `200` chỉ gồm liên kết `ACTIVE` của ví tương ứng. Token B truy vấn ID ví của A phải nhận `404`. |
| 9 | `DELETE /api/v1/linked-banks/{id}` | `id` là ID liên kết USD ở bước 7. Với token A và `walletId` của VND, mong đợi `404`. Với token A và `walletId` của USD, mong đợi `200`; truy vấn lại danh sách USD để xác nhận liên kết đã được gỡ. Thử xóa liên kết VND bằng cách bỏ trống `walletId`, mong đợi `200`. |

Body mẫu ở bước 7

```json
{
  "bankCode": "VCB",
  "bankName": "Vietcombank",
  "accountNumber": "0123456789",
  "holderName": "DEMO A"
}
```

Phạm vi tích hợp gồm API ví và liên kết ngân hàng. API giao dịch cũ chọn ví mặc định cho các thao tác của người gọi. Luồng chuyển tiền cũ tra ví đích theo số ví và hiện thiếu kiểm tra đồng tiền. Giới hạn kiểm thử Swagger ở các API trong bảng và xử lý điều kiện đồng tiền trước khi mở giao dịch với ví USD.

## Kiểm thử migration độc lập

Chạy từ PowerShell với Git Bash và Docker CLI có trong PATH của Git Bash.

```powershell
bash ./digitalwallet-database/test_multiwallet_migration.sh
```

Script mặc định tạo một container MySQL 8.4 mới với dữ liệu tạm. Trên Windows có thể đặt `MYSQL_TEST_BIN` thành thư mục chứa `mysqld.exe`, `mysql.exe` và `mysqladmin.exe` để chạy MySQL cài sẵn trên một instance tạm qua named pipe. Script kiểm tra dữ liệu ví, thời gian cập nhật, liên kết ngân hàng, giao dịch hiện hữu và các ràng buộc Multi-Wallet.
