package sa.uet.digitalwallet_system.adapter.out.redis;

import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.script.RedisScript;
import sa.uet.digitalwallet_system.application.port.out.RateLimitPort;

import java.time.Duration;
import java.util.List;

/**
 * Fixed-window counter in Redis, shared by all app instances. INCR and PEXPIRE run in one Lua
 * script so a window can never be left without an expiry.
 *
 * <p>Fails open: if Redis is down the request is allowed. Throttling protects capacity; refusing
 * every payment because the counter store is down would turn a Redis outage into a full outage.
 */
@RequiredArgsConstructor
public class RedisRateLimitAdapter implements RateLimitPort {

    private static final RedisScript<Long> INCR_WITH_TTL = new DefaultRedisScript<>("""
            local n = redis.call('INCR', KEYS[1])
            if n == 1 then redis.call('PEXPIRE', KEYS[1], ARGV[1]) end
            return n
            """, Long.class);

    private final StringRedisTemplate redis;
    private final RedisCircuit circuit;

    @Override
    public boolean tryAcquire(String key, int limit, Duration window) {
        long windowMs = window.toMillis();
        long slot = System.currentTimeMillis() / windowMs;
        String redisKey = "dw:rl:" + key + ":" + slot;
        Long count = circuit.call(
                () -> redis.execute(INCR_WITH_TTL, List.of(redisKey), String.valueOf(windowMs)),
                () -> null);
        return count == null || count <= limit;
    }
}
