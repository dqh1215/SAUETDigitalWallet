package sa.uet.digitalwallet_system.adapter.out.redis;

import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class RedisRateLimitAdapterTest {

    @Test
    void twoInstancesSharingRedisAcceptExactlyTheLimitTogether() throws Exception {
        StringRedisTemplate redis = RedisTestSupport.template();
        // Two adapters = two app instances behind nginx, one shared counter.
        RedisRateLimitAdapter instanceA = new RedisRateLimitAdapter(redis, new RedisCircuit(5000));
        RedisRateLimitAdapter instanceB = new RedisRateLimitAdapter(redis, new RedisCircuit(5000));
        String key = "test:" + UUID.randomUUID();

        ExecutorService pool = Executors.newFixedThreadPool(16);
        List<Future<Boolean>> results = new ArrayList<>();
        for (int i = 0; i < 100; i++) {
            RedisRateLimitAdapter target = i % 2 == 0 ? instanceA : instanceB;
            results.add(pool.submit(() -> target.tryAcquire(key, 30, Duration.ofSeconds(10))));
        }
        int allowed = 0;
        for (Future<Boolean> f : results) {
            if (f.get()) allowed++;
        }
        pool.shutdown();
        assertTrue(pool.awaitTermination(5, TimeUnit.SECONDS));
        assertEquals(30, allowed);
    }

    @Test
    void windowKeyAlwaysGetsAnExpiry() {
        StringRedisTemplate redis = RedisTestSupport.template();
        RedisRateLimitAdapter adapter = new RedisRateLimitAdapter(redis, new RedisCircuit(5000));
        String key = "test:" + UUID.randomUUID();
        adapter.tryAcquire(key, 5, Duration.ofSeconds(10));
        long slot = System.currentTimeMillis() / 10_000;
        Long ttl = redis.getExpire("dw:rl:" + key + ":" + slot);
        assertNotNull(ttl);
        assertTrue(ttl > 0 && ttl <= 10, "ttl=" + ttl);
    }

    @Test
    void redisDownFailsOpenWithoutWaitingOnEveryRequest() {
        LettuceConnectionFactory dead = new LettuceConnectionFactory(new RedisStandaloneConfiguration("localhost", 1));
        dead.afterPropertiesSet();
        StringRedisTemplate redis = new StringRedisTemplate(dead);
        redis.afterPropertiesSet();
        RedisCircuit circuit = new RedisCircuit(60_000);
        RedisRateLimitAdapter adapter = new RedisRateLimitAdapter(redis, circuit);

        assertTrue(adapter.tryAcquire("k", 1, Duration.ofSeconds(1)));
        assertTrue(circuit.isOpen());
        long start = System.nanoTime();
        for (int i = 0; i < 100; i++) {
            assertTrue(adapter.tryAcquire("k", 1, Duration.ofSeconds(1)));
        }
        assertTrue((System.nanoTime() - start) / 1_000_000 < 200, "open circuit must skip Redis");
        dead.destroy();
    }
}
