# Digital Wallet - Stress test

## 1. [Quy trình thực hiện](../digitalwallet-docs/stress-test/Planning.md)

## 2. Hướng dẫn sử dụng

Configuration: [config](./config)

Việc chạy test có thể được thực hiện với [notebook này](./notebooks/DigitalWallet_StressTest.ipynb). Trong đó sẽ hỗ trợ clone repo từ Github hoặc lấy mã nguồn trực tiếp từ Dataset.

**Lưu ý:** Notebook trên được thiết kế chỉ để chạy trên Kaggle (Ubuntu). Việc thực hiện trên máy chính chủ có thể sinh file rác và tiến trình chạy ngầm không đảm bảo.

Tiến trình cơ bản sẽ như sau:
    1. Clone mã nguồn về. Yêu cầu có đủ 2 folder [SUT](../digitalwallet-system) và [Test](../digitalwallet-stress-test/).
    2. Thực hiện chạy các `bash` tại thư mục [scripts](./scripts) lần lượt: tải dependencies (JDK, mysql,...), build SUT và khởi tạo DB.
    3. Cuối cùng, khởi chạy SUT và thực hiện stress test.

Version note:
    1. Phiên bản hiện tại đang chạy SUT và Test trên cùng một instance (cùng 1 máy), nên có thể xảy ra hiện tượng phần mềm Test chặn tài nguyên của SUT. Việc này thường không dẫn tới kịch bản DDOS, mà sẽ dẫn tới cả 2 hệ thống hoạt động cầm chừng, không theo kịch bản.

Thay đổi cho Pha 2 (đã xác minh đầy đủ trong [Report_v2.md](../digitalwallet-docs/stress-test/Report_v2.md): Smoke V2 tách 2 máy `939/939` pass; Load V1 tách 2 máy `29,242` req / `0` lỗi 409; Stress V1 `505,192` req / `0` lỗi 409; Stress V2 `636,156` req / `0` lỗi 409 / `0` violation ở cả k6 lẫn MySQL `full_dump.sql`):
    1. **Schema từ migration**: `10_mysql.sh` (DB trống) và `90_reset_db.sh` chạy 4 file trong `digitalwallet-database/` theo thứ tự (`MIGRATIONS` trong `_common.sh`); SUT chạy `ddl-auto=validate`. Gặp DB còn schema Pha 1 thì `10_mysql.sh` dừng và yêu cầu chạy `90_reset_db.sh`.
    2. **Idempotency-Key**: `api.js` gửi một UUID mới cho mỗi lệnh `topUp`/`transfer`/`withdraw` (sinh bằng `k6/crypto`, không dùng `Random` có seed nên chuỗi quyết định MDP giữ nguyên như Pha 1). Muốn mô phỏng client gửi lại, truyền key cũ ở tham số cuối; kết quả trả về có `replayed`.
    3. **Cột `state`** trong log của `register`/`login` và `topUp`/`transfer`/`withdraw` trước đây luôn rỗng do `api.js` bỏ qua tham số; nay đã được ghi.
    4. **Repo mặc định & cấu hình JVM/DB**: `SUT_REPO` và notebook trỏ về fork của nhóm Pha 2 (nhánh mặc định). `30_start_app.sh` tự sinh `APP_JWT_SECRET` nếu chưa đặt, đồng bộ cờ JVM (`G1GC`, `UTC`, `/dev/./urandom`) với Docker và hỗ trợ chỉnh `DB_POOL_SIZE` (mặc định `20`).
    5. **Workload V1 vs V2 & Tách 2 máy**:
       - `WORKLOAD=v1` (mặc định, `config/mdp.json`): giữ nguyên phân phối hành động Pha 1 để đối chứng công bằng giữa **Cấu hình B (Pha 1 tách máy)** và **Cấu hình C (Pha 2 tách máy)** khi dùng cùng `--seed`.
       - `WORKLOAD=v2` (`config/mdp_v2.json`): bổ sung `createWallet` (`USD`), `retryDuplicate` (UC1), `doubleSpend` (UC2 song song qua `http.batch`), retry `409` tối đa 3 lần cùng `Idempotency-Key`, và kiểm tra hội tụ `transient_mismatch` (500ms × 2).
       - **Tách SUT / LoadGen**: chạy `notebooks/DigitalWallet_SUT.ipynb` trên máy SUT và `notebooks/DigitalWallet_LoadGen.ipynb` trên máy LoadGen (hỗ trợ `--measure-baseline-rtt` đo 30 request nền), sau đó ghép log bằng `orchestrator/merge_results.py` và xuất bảng đối chứng bằng `orchestrator/compare.py`.

## 3. Folder structure

Hệ thống mock test được tổ chức như sau:

```plain
SAUETDigitalWallet/
├── digitalwallet-docs/                   # API specs
│
├── digitalwallet-system/                 # SUT, giữ nguyên
│
└── digitalwallet-stress-test/
    ├── README.md             
    ├── config/
    │   ├── mdp.json                      # mô hình MDP V1 (baseline đối chứng B/C)
    │   ├── mdp_v2.json                   # mô hình MDP V2 (multi-wallet, UC1, UC2)
    │   └── profiles/                     # số account, μ, think time, VU, thời lượng (mục 4)
    │       ├── smoke.json                
    │       ├── load.json
    │       └── stress.json
    ├── k6/
    │   ├── main.js                       # scenario, setup(), vòng lặp session
    │   └── lib/
    │       ├── config.js                 # nạp và kiểm tra profile
    │       ├── api.js                    # tạo request tới SUT
    │       ├── idempotency.js            # sinh UUID v4 cho Idempotency-Key
    │       ├── account.js                # quản lý trạng thái user phía client
    │       ├── mdp.js                    # mô phỏng hành vi người dùng (MDP)
    │       ├── data.js                   # sinh request body
    │       ├── random.js                 # utils
    │       └── metrics.js                # định nghĩa monitor phía client (response, timeout,...)
    │
    ├── scripts/                          # các bash để deploy application
    │   ├── 00_install.sh                 # JDK 21, MySQL, k6 
    │   ├── 10_mysql.sh
    │   ├── 20_build_sut.sh
    │   ├── 30_start_app.sh
    │   └── 90_reset_db.sh
    │
    ├── monitor/
    │   ├── sampler.py                    # định nghĩa monitor phía server (cpu, ram,...)
    │   └── requirements.txt
    │
    ├── orchestrator/
    │   ├── run.py                        # (--workload v1|v2, --seed, --measure-baseline-rtt, --base-url)
    │   ├── reconcile.py                  # tính p50/p95/p99, 409, transient_mismatch, UC1/UC2
    │   ├── merge_results.py              # ghép kết quả từ LoadGen + SUT (sampler, db dump)
    │   ├── compare.py                    # xuất bảng đối chứng A / B / C (JSON + Markdown)
    │   ├── test_orchestrator.py          # unit test cho reconcile / merge / compare
    │   └── visualize.py
    │
    ├── notebooks/
    │   ├── DigitalWallet_StressTest.ipynb
    │   ├── DigitalWallet_SUT.ipynb            # máy SUT (App + MySQL + sampler + Ngrok)
    │   ├── DigitalWallet_LoadGen.ipynb        # máy LoadGen (k6 trỏ vào SUT_BASE_URL)
    │   └── DigitalWallet_ArchBench_I6_I8.ipynb # benchmark A/B xen kẽ I6–I8 (Nginx + Redis)
    │
    └── results/                          # thư mục chứa kết quả (log trước khi visualize)
```
