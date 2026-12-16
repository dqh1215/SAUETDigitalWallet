package sa.uet.digitalwallet_system.adapter.out.redis;

import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import sa.uet.digitalwallet_system.adapter.out.persistence.WalletPersistenceAdapter;
import sa.uet.digitalwallet_system.adapter.out.persistence.event.WalletChangedEvent;
import sa.uet.digitalwallet_system.domain.model.Wallet;
import tools.jackson.core.type.TypeReference;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class RedisReadCacheTest {

    private static final TypeReference<List<String>> STRINGS = new TypeReference<>() {
    };

    private static long freshId() {
        return ThreadLocalRandom.current().nextLong(1_000_000_000L, Long.MAX_VALUE);
    }

    @Test
    void secondReadIsServedFromRedisUntilInvalidated() {
        RedisReadCache cache = new RedisReadCache(RedisTestSupport.template(), new RedisCircuit(5000), Duration.ofSeconds(30));
        long id = freshId();
        AtomicInteger dbReads = new AtomicInteger();

        for (int i = 0; i < 3; i++) {
            assertEquals(List.of("v1"), cache.getOrLoad("t", id, STRINGS, () -> {
                dbReads.incrementAndGet();
                return List.of("v1");
            }, fresh -> { }));
        }
        assertEquals(1, dbReads.get());

        cache.invalidate("t", id);
        assertEquals(List.of("v2"), cache.getOrLoad("t", id, STRINGS, () -> {
            dbReads.incrementAndGet();
            return List.of("v2");
        }, fresh -> { }));
        assertEquals(2, dbReads.get());
    }

    @Test
    void readerThatLoadedOldRowBeforeCommitCannotServeItAfterInvalidation() {
        RedisReadCache cache = new RedisReadCache(RedisTestSupport.template(), new RedisCircuit(5000), Duration.ofSeconds(30));
        long id = freshId();

        // Reader A loads the old balance; the writer commits and invalidates while A is still
        // working; A then stores the old value. With a plain DEL this stale value would be served.
        List<String> seenByA = cache.getOrLoad("t", id, STRINGS, () -> {
            cache.invalidate("t", id);
            return List.of("old-balance");
        }, fresh -> { });
        assertEquals(List.of("old-balance"), seenByA);

        List<String> seenByB = cache.getOrLoad("t", id, STRINGS, () -> List.of("new-balance"), fresh -> { });
        assertEquals(List.of("new-balance"), seenByB);
    }

    @Test
    void redisDownFallsBackToDatabaseOnEveryRead() {
        LettuceConnectionFactory dead = new LettuceConnectionFactory(new RedisStandaloneConfiguration("localhost", 1));
        dead.afterPropertiesSet();
        StringRedisTemplate redis = new StringRedisTemplate(dead);
        redis.afterPropertiesSet();
        RedisReadCache cache = new RedisReadCache(redis, new RedisCircuit(60_000), Duration.ofSeconds(30));
        AtomicInteger dbReads = new AtomicInteger();
        for (int i = 0; i < 5; i++) {
            assertEquals(List.of("db"), cache.getOrLoad("t", 1L, STRINGS, () -> {
                dbReads.incrementAndGet();
                return List.of("db");
            }, fresh -> { }));
        }
        assertEquals(5, dbReads.get());
        cache.invalidate("t", 1L); // must not throw
        dead.destroy();
    }

    @Test
    void balanceUpdateByWalletIdInvalidatesTheOwnersCachedList() {
        RedisReadCache cache = new RedisReadCache(RedisTestSupport.template(), new RedisCircuit(5000), Duration.ofSeconds(30));
        long userId = freshId();
        long walletId = freshId();
        AtomicLong balance = new AtomicLong(100);
        WalletPersistenceAdapter db = mock(WalletPersistenceAdapter.class);
        when(db.loadAllByUserId(userId)).thenAnswer(inv -> List.of(Wallet.builder().id(walletId).userId(userId)
                .walletNumber("W").balance(balance.get()).currency("VND").isDefault(true).status("ACTIVE")
                .version(0L).createdAt(LocalDateTime.of(2026, 12, 16, 0, 0)).build()));
        CachingWalletQueryAdapter wallets = new CachingWalletQueryAdapter(db, cache);
        ReadCacheInvalidator invalidator = new ReadCacheInvalidator(cache);

        assertEquals(100L, wallets.loadDefaultByUserId(userId).orElseThrow().getBalance());
        balance.set(40);
        assertEquals(100L, wallets.loadDefaultByUserId(userId).orElseThrow().getBalance(), "served from cache");

        // WalletBalanceAdapter only knows the wallet id; the owner mapping leads to the user's list.
        invalidator.onWalletChanged(new WalletChangedEvent(walletId, null));
        assertEquals(40L, wallets.loadDefaultByUserId(userId).orElseThrow().getBalance());
        assertEquals(LocalDateTime.of(2026, 12, 16, 0, 0),
                wallets.loadByIdAndUserId(walletId, userId).orElseThrow().getCreatedAt(), "round-trips java.time");
        verify(db, times(2)).loadAllByUserId(userId);
    }

    @Test
    void moneyPathReadsAlwaysHitTheDatabase() {
        RedisReadCache cache = new RedisReadCache(RedisTestSupport.template(), new RedisCircuit(5000), Duration.ofSeconds(30));
        WalletPersistenceAdapter db = mock(WalletPersistenceAdapter.class);
        CachingWalletQueryAdapter wallets = new CachingWalletQueryAdapter(db, cache);
        wallets.loadById(1L);
        wallets.loadById(1L);
        wallets.loadByWalletNumber("W1");
        wallets.existsByUserIdAndCurrency(1L, "USD");
        verify(db, times(2)).loadById(1L);
        verify(db).loadByWalletNumber("W1");
        verify(db).existsByUserIdAndCurrency(1L, "USD");
    }
}
