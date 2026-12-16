package sa.uet.digitalwallet_system.adapter.out.redis;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.data.redis.core.StringRedisTemplate;
import sa.uet.digitalwallet_system.adapter.out.persistence.LinkedBankPersistenceAdapter;
import sa.uet.digitalwallet_system.adapter.out.persistence.WalletPersistenceAdapter;
import sa.uet.digitalwallet_system.application.port.out.LoadLinkedBankPort;
import sa.uet.digitalwallet_system.application.port.out.LoadWalletPort;

import java.time.Duration;

/**
 * Turns the read cache on with {@code app.cache.enabled=true}. The application layer is unaware of
 * it: the caching decorators simply become the primary {@link LoadWalletPort} and
 * {@link LoadLinkedBankPort} beans.
 */
@Configuration
@ConditionalOnProperty(name = "app.cache.enabled", havingValue = "true")
public class ReadCacheConfig {

    @Bean
    RedisReadCache redisReadCache(StringRedisTemplate redis, RedisCircuit circuit,
                                  @Value("${app.cache.ttl-seconds:30}") long ttlSeconds) {
        return new RedisReadCache(redis, circuit, Duration.ofSeconds(ttlSeconds));
    }

    @Bean
    @Primary
    LoadWalletPort cachingWalletQueryAdapter(WalletPersistenceAdapter db, RedisReadCache cache) {
        return new CachingWalletQueryAdapter(db, cache);
    }

    @Bean
    @Primary
    LoadLinkedBankPort cachingLinkedBankQueryAdapter(LinkedBankPersistenceAdapter db, RedisReadCache cache) {
        return new CachingLinkedBankQueryAdapter(db, cache);
    }

    @Bean
    ReadCacheInvalidator readCacheInvalidator(RedisReadCache cache) {
        return new ReadCacheInvalidator(cache);
    }
}
