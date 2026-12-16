import matplotlib
matplotlib.use("Agg")
import matplotlib.pyplot as plt
out = "/out/"
plt.rcParams.update({"font.size": 11})
C1, C2, C3 = "#9aa5b1", "#2f6fdf", "#1a9c6b"

# I2: stress 30 min, Phase 1 vs Phase 2
fig, (a, b) = plt.subplots(1, 2, figsize=(10, 4))
names = ["Pha 1\n(v1)", "Pha 2\n(v1)", "Pha 2\n(v2)"]
req = [315555, 505192, 636156]
bars = a.bar(names, req, color=[C1, C2, C3])
a.set_title("Tổng request xử lý trong 30 phút")
a.bar_label(bars, labels=[f"{v:,}".replace(",", ".") for v in req], padding=3)
a.set_ylim(0, 760000); a.set_yticks([])
conf = [1119, 0, 0]
bars = b.bar(names, conf, color=[C1, C2, C3])
b.set_title("Lỗi 409 Conflict")
b.bar_label(bars, labels=["1.119", "0", "0"], padding=3)
b.set_ylim(0, 1300); b.set_yticks([])
for ax in (a, b):
    for s in ("top", "right", "left"): ax.spines[s].set_visible(False)
fig.suptitle("Stress test 30 phút, cùng loại máy Kaggle, --seed 42")
fig.tight_layout(); fig.savefig(out + "i2-stress.png", dpi=130)

# I3: history query latency (EXPLAIN ANALYZE, median of 7)
fig, ax = plt.subplots(figsize=(10, 4.2))
labels = ["Pha 1: cả lịch sử\n(20.000 dòng)", "Query mới\n+ index Pha 1", "Query mới + index mới\ntrang đầu",
          "Trang ~10.000\ncursor dạng (a,b)<(x,y)", "Trang ~10.000\ncursor dạng range"]
vals = [52.2, 19.8, 0.442, 8.41, 0.429]
bars = ax.barh(labels[::-1], vals[::-1], color=[C1, "#c9d0d6", C3, "#c9d0d6", C3][::-1])
ax.set_xscale("log"); ax.set_xlabel("ms (thang log) — thời gian trong MySQL, trung vị 7 lần")
ax.bar_label(bars, labels=[f"{v:g} ms".replace(".", ",") for v in vals[::-1]], padding=4)
ax.set_xlim(0.1, 400)
for s in ("top", "right"): ax.spines[s].set_visible(False)
ax.set_title("Lịch sử giao dịch của 1 ví có 20.000 giao dịch (bảng 200.000 dòng)")
fig.tight_layout(); fig.savefig(out + "i3-history-latency.png", dpi=130)
print("ok")
