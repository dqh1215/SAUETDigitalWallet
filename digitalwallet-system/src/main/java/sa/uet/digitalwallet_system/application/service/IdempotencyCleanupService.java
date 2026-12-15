package sa.uet.digitalwallet_system.application.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import sa.uet.digitalwallet_system.application.port.out.IdempotencyPort;

import java.time.LocalDateTime;
import java.time.ZoneOffset;

@Slf4j
@Service
public class IdempotencyCleanupService {

    private final IdempotencyPort idempotencyPort;
    private final TransactionTemplate transaction;
    private final int batchSize;

    public IdempotencyCleanupService(IdempotencyPort idempotencyPort,
                                     PlatformTransactionManager transactionManager,
                                     @Value("${app.idempotency.cleanup-batch-size:1000}") int batchSize) {
        if (batchSize < 1) {
            throw new IllegalArgumentException("batchSize must be >= 1");
        }
        this.idempotencyPort = idempotencyPort;
        this.transaction = new TransactionTemplate(transactionManager);
        this.batchSize = batchSize;
    }

    /** Mỗi giờ; chỉ xóa theo lô key đã hoàn thành và hết hạn, không đụng key đang xử lý. */
    @Scheduled(fixedDelayString = "${app.idempotency.cleanup-interval-ms:3600000}")
    public void cleanup() {
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        int totalDeleted = 0;
        int deleted;
        do {
            Integer count = transaction.execute(status -> idempotencyPort.deleteExpiredBatch(now, batchSize));
            deleted = count == null ? 0 : count;
            totalDeleted += deleted;
        } while (deleted == batchSize);
        if (totalDeleted > 0) {
            log.info("Deleted {} expired idempotency keys", totalDeleted);
        }
    }
}
