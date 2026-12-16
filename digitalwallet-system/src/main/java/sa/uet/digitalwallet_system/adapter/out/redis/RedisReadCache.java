package sa.uet.digitalwallet_system.adapter.out.redis;

import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

import java.time.Duration;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Cache-aside with <b>generation keys</b>. Each cached owner (a user's wallets, a wallet's banks)
 * has a counter {@code gen}; data lives under {@code <name>:<id>:<gen>}. A write bumps the counter
 * after commit instead of deleting the data key.
 *
 * <p>Why not a plain delete: a reader that loaded the old row just before the commit could write
 * it back right after the delete and serve a stale balance until the TTL. With generations that
 * late write lands under the old generation, which nobody reads any more.
 *
 * <p>Redis is never the source of truth: on any Redis error the circuit opens and reads go
 * straight to MySQL.
 */
@Slf4j
public class RedisReadCache {

    private static final Duration GEN_TTL = Duration.ofDays(1);

    private final StringRedisTemplate redis;
    private final RedisCircuit circuit;
    private final JsonMapper json = JsonMapper.builder().build();
    private final Duration ttl;

    public RedisReadCache(StringRedisTemplate redis, RedisCircuit circuit, Duration ttl) {
        this.redis = redis;
        this.circuit = circuit;
        this.ttl = ttl;
    }

    /** Returns the cached list for {@code name/id}, or loads it, stores it and returns it. */
    public <T> List<T> getOrLoad(String name, Long id, TypeReference<List<T>> type, Supplier<List<T>> loader,
                                 Consumer<List<T>> beforeStore) {
        String gen = circuit.call(() -> redis.opsForValue().get(genKey(name, id)), () -> null);
        if (circuit.isOpen()) {
            return loader.get();
        }
        String dataKey = dataKey(name, id, gen == null ? "0" : gen);
        String cached = circuit.call(() -> redis.opsForValue().get(dataKey), () -> null);
        if (cached != null) {
            try {
                return json.readValue(cached, type);
            } catch (RuntimeException e) {
                log.warn("Dropping unreadable cache entry {}: {}", dataKey, e.getMessage());
            }
        }
        List<T> fresh = loader.get();
        circuit.run(() -> {
            beforeStore.accept(fresh);
            redis.opsForValue().set(dataKey, json.writeValueAsString(fresh), ttl);
        });
        return fresh;
    }

    /** Makes every cached copy of {@code name/id} unreachable (called after commit). */
    public void invalidate(String name, Long id) {
        circuit.run(() -> {
            String key = genKey(name, id);
            redis.opsForValue().increment(key);
            redis.expire(key, GEN_TTL);
        });
    }

    public void put(String key, String value, Duration keyTtl) {
        redis.opsForValue().set(key, value, keyTtl);
    }

    public String get(String key) {
        return circuit.call(() -> redis.opsForValue().get(key), () -> null);
    }

    private static String genKey(String name, Long id) {
        return "dw:c:" + name + ":gen:" + id;
    }

    private static String dataKey(String name, Long id, String gen) {
        return "dw:c:" + name + ":" + id + ":" + gen;
    }
}
