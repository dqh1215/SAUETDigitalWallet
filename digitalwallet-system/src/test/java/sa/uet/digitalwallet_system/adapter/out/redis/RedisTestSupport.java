package sa.uet.digitalwallet_system.adapter.out.redis;

import org.junit.jupiter.api.Assumptions;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;

/**
 * Connects to the test Redis (default localhost:6380, override with TEST_REDIS_HOST / TEST_REDIS_PORT).
 * Tests are skipped, not failed, when no Redis is running.
 */
final class RedisTestSupport {

    private RedisTestSupport() {
    }

    static StringRedisTemplate template() {
        String host = System.getenv().getOrDefault("TEST_REDIS_HOST", "localhost");
        int port = Integer.parseInt(System.getenv().getOrDefault("TEST_REDIS_PORT", "6380"));
        LettuceConnectionFactory factory = new LettuceConnectionFactory(new RedisStandaloneConfiguration(host, port));
        factory.afterPropertiesSet();
        StringRedisTemplate template = new StringRedisTemplate(factory);
        template.afterPropertiesSet();
        try {
            template.execute((org.springframework.data.redis.core.RedisCallback<String>) c -> c.ping());
        } catch (RuntimeException e) {
            factory.destroy();
            Assumptions.abort("No test Redis at " + host + ":" + port);
        }
        return template;
    }
}
