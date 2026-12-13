package sa.uet.digitalwallet_system.application.service.idempotency;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.stereotype.Component;

import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Supplier;

/**
 * Retries a unit of work that failed on recoverable DB contention (deadlock, lock wait timeout,
 * optimistic lock). Each attempt must open its own transaction, so this bean must NOT be
 * {@code @Transactional} and must wrap a call to another transactional bean.
 * Business exceptions are never retried.
 */
@Slf4j
@Component
public class RetryingExecutor {

    private final int maxAttempts;
    private final long baseBackoffMs;

    public RetryingExecutor(@Value("${app.tx.retry.max-attempts:3}") int maxAttempts,
                            @Value("${app.tx.retry.base-backoff-ms:20}") long baseBackoffMs) {
        if (maxAttempts < 1) {
            throw new IllegalArgumentException("maxAttempts must be >= 1");
        }
        this.maxAttempts = maxAttempts;
        this.baseBackoffMs = baseBackoffMs;
    }

    public <T> T run(Supplier<T> work) {
        for (int attempt = 1; ; attempt++) {
            try {
                return work.get();
            } catch (PessimisticLockingFailureException | OptimisticLockingFailureException ex) {
                if (attempt >= maxAttempts) {
                    log.warn("Giving up after {} attempts: {}", attempt, ex.getClass().getSimpleName());
                    throw ex;
                }
                log.debug("Retrying after contention (attempt {}): {}", attempt, ex.getClass().getSimpleName());
                sleep(backoff(attempt));
            }
        }
    }

    /** Exponential backoff with full jitter: random in [base, base * 2^attempt]. */
    long backoff(int attempt) {
        long cap = baseBackoffMs << attempt;
        return baseBackoffMs + ThreadLocalRandom.current().nextLong(Math.max(1, cap - baseBackoffMs));
    }

    private void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while waiting to retry", e);
        }
    }
}
