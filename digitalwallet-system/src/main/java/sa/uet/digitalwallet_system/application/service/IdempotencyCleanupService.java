package sa.uet.digitalwallet_system.application.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import sa.uet.digitalwallet_system.application.port.out.IdempotencyPort;

import java.time.LocalDateTime;
import java.time.ZoneOffset;

@Slf4j
@Service
@RequiredArgsConstructor
public class IdempotencyCleanupService {

    private final IdempotencyPort idempotencyPort;

    /** Mỗi giờ; chỉ xóa key đã hoàn thành và hết hạn, không đụng key đang xử lý. */
    @Scheduled(fixedDelayString = "${app.idempotency.cleanup-interval-ms:3600000}")
    @Transactional
    public void cleanup() {
        int deleted = idempotencyPort.deleteExpired(LocalDateTime.now(ZoneOffset.UTC));
        if (deleted > 0) {
            log.info("Deleted {} expired idempotency keys", deleted);
        }
    }
}
