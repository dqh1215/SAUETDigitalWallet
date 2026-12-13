package sa.uet.digitalwallet_system.domain.model;

import lombok.Builder;
import lombok.Value;
import lombok.With;

import java.time.LocalDateTime;

@Value
@Builder
@With
public class IdempotencyRecord {
    Long id;
    Long userId;
    String idemKey;
    String requestHash;
    Long transactionId;     // null = request đang xử lý
    LocalDateTime createdAt;
    LocalDateTime expiresAt;

    public boolean isCompleted() {
        return transactionId != null;
    }
}
