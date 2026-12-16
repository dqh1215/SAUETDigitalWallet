package sa.uet.digitalwallet_system.adapter.out.redis;

import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class RedisCircuitTest {

    @Test
    void failureOpensCircuitSoLaterCallsSkipRedisUntilCoolDownEnds() throws Exception {
        RedisCircuit circuit = new RedisCircuit(100);
        AtomicInteger redisCalls = new AtomicInteger();

        assertEquals("fallback", circuit.call(() -> {
            redisCalls.incrementAndGet();
            throw new IllegalStateException("connection refused");
        }, () -> "fallback"));
        assertTrue(circuit.isOpen());

        assertEquals("fallback", circuit.call(() -> {
            redisCalls.incrementAndGet();
            return "redis";
        }, () -> "fallback"));
        assertEquals(1, redisCalls.get(), "open circuit must not call Redis");

        Thread.sleep(150);
        assertEquals("redis", circuit.call(() -> "redis", () -> "fallback"));
        assertFalse(circuit.isOpen());
    }
}
