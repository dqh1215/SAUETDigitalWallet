package sa.uet.digitalwallet_system.application.port.out;

/**
 * Cập nhật số dư nguyên tử bằng một câu UPDATE có điều kiện (không read-modify-write).
 * Join transaction của caller (P3), không tự mở transaction mới.
 *
 * Quy ước trả về: true = đúng 1 dòng được cập nhật.
 * false = 0 dòng được cập nhật: ví không tồn tại, không ACTIVE, hoặc (debit) không đủ tiền.
 * Port KHÔNG phân biệt các nguyên nhân này; caller tự đọc lại ví khi cần.
 * amount <= 0 ném IllegalArgumentException.
 */
public interface WalletBalancePort {
    boolean debit(Long walletId, long amount);
    boolean credit(Long walletId, long amount);
}
