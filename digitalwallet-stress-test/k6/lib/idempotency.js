// k6/lib/idempotency.js
//
// Sinh Idempotency-Key (UUID v4) cho các lệnh nạp/rút/chuyển của API Pha 2.
// Dùng k6/crypto (ngẫu nhiên thật) thay vì Random có seed của MDP: nếu lấy số từ
// Random có seed, chuỗi quyết định của MDP bị lệch và workload không còn tương
// đương với lần chạy Pha 1 dùng để so sánh.

import { randomBytes } from 'k6/crypto';

const HEX = [];
for (let i = 0; i < 256; i++) HEX.push((i + 0x100).toString(16).slice(1));

export function newIdempotencyKey() {
  const b = new Uint8Array(randomBytes(16));
  b[6] = (b[6] & 0x0f) | 0x40; // version 4
  b[8] = (b[8] & 0x3f) | 0x80; // variant 10xx
  return (
    HEX[b[0]] + HEX[b[1]] + HEX[b[2]] + HEX[b[3]] + '-' +
    HEX[b[4]] + HEX[b[5]] + '-' +
    HEX[b[6]] + HEX[b[7]] + '-' +
    HEX[b[8]] + HEX[b[9]] + '-' +
    HEX[b[10]] + HEX[b[11]] + HEX[b[12]] + HEX[b[13]] + HEX[b[14]] + HEX[b[15]]
  );
}
