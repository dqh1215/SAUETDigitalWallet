package sa.uet.digitalwallet_system.adapter.out.redis;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;

/**
 * Minimal circuit breaker around Redis calls. Redis is an optimisation here (rate limiting,
 * read cache), never the source of truth, so when it fails we skip it for a short cool-down
 * instead of making every request wait for a Redis timeout.
 */
@Slf4j
@Component
public class RedisCircuit {

    private final long openMillis;
    private final AtomicLong openUntil = new AtomicLong();

    public RedisCircuit(@Value("${app.redis.circuit-open-ms:5000}") long openMillis) {
        this.openMillis = openMillis;
    }

    public boolean isOpen() {
        return System.currentTimeMillis() < openUntil.get();
    }

    /** Runs {@code call}; on any Redis error opens the circuit and returns {@code fallback}. */
    public <T> T call(Supplier<T> call, Supplier<T> fallback) {
        if (isOpen()) {
            return fallback.get();
        }
        try {
            return call.get();
        } catch (RuntimeException e) {
            if (openUntil.getAndSet(System.currentTimeMillis() + openMillis) < System.currentTimeMillis()) {
                log.warn("Redis unavailable, bypassing it for {} ms: {}", openMillis, e.getMessage());
            }
            return fallback.get();
        }
    }

    public void run(Runnable call) {
        call(() -> {
            call.run();
            return null;
        }, () -> null);
    }
}
