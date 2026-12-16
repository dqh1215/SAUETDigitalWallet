package sa.uet.digitalwallet_system.application.port.out;

import java.time.Duration;

/**
 * Shared request counter used to throttle callers. Implementations must be shared by every
 * application instance (a per-instance counter lets N instances accept N times the limit).
 */
public interface RateLimitPort {

    /**
     * Counts one request for {@code key} in the current fixed window.
     *
     * @return {@code true} if the request is within {@code limit} for that window
     */
    boolean tryAcquire(String key, int limit, Duration window);
}
