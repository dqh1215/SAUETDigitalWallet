package sa.uet.digitalwallet_system.application.port.out;

import sa.uet.digitalwallet_system.domain.model.IdempotencyRecord;

import java.time.LocalDateTime;
import java.util.Optional;

/**
 * Quy ước: mọi phương thức join transaction của caller (P3), KHÔNG tự mở transaction mới.
 */
public interface IdempotencyPort {

    /** INSERT + flush. Ném DuplicateIdempotencyKeyException nếu trùng (userId, idemKey). */
    IdempotencyRecord insert(Long userId, String idemKey, String requestHash, LocalDateTime expiresAt);

    Optional<IdempotencyRecord> findByUserIdAndKey(Long userId, String idemKey);

    /** Gắn giao dịch vào key. Trả false nếu không có dòng nào được cập nhật. */
    boolean attachTransaction(Long idempotencyId, Long transactionId);

    /** Xóa key đã hoàn thành (transaction_id NOT NULL) và expires_at < now. Trả số dòng xóa. */
    int deleteExpired(LocalDateTime now);

    /** Xóa tối đa batchSize key đã hoàn thành và hết hạn. Trả số dòng xóa. */
    int deleteExpiredBatch(LocalDateTime now, int batchSize);
}
