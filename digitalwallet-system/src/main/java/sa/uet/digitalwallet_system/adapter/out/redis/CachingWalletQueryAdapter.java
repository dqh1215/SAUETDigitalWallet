package sa.uet.digitalwallet_system.adapter.out.redis;

import sa.uet.digitalwallet_system.adapter.out.persistence.WalletPersistenceAdapter;
import sa.uet.digitalwallet_system.application.port.out.LoadWalletPort;
import sa.uet.digitalwallet_system.domain.model.Wallet;
import tools.jackson.core.type.TypeReference;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Decorator over the JPA wallet adapter. Only the "my wallets" reads (list, default wallet,
 * one wallet of the caller) go through Redis: a user has at most two wallets, so one cached list
 * answers all three. Every read the money-moving path relies on ({@code loadById},
 * {@code loadByWalletNumber}, the {@code exists} checks) always hits MySQL.
 */
public class CachingWalletQueryAdapter implements LoadWalletPort {

    static final String NAME = "wallets";
    private static final TypeReference<List<CachedWallet>> TYPE = new TypeReference<>() {
    };
    /** walletId -> userId never changes; kept longer than any cached list (see RedisReadCache). */
    static final Duration OWNER_TTL = Duration.ofDays(1);

    private final WalletPersistenceAdapter db;
    private final RedisReadCache cache;

    public CachingWalletQueryAdapter(WalletPersistenceAdapter db, RedisReadCache cache) {
        this.db = db;
        this.cache = cache;
    }

    static String ownerKey(Long walletId) {
        return "dw:c:wallet-owner:" + walletId;
    }

    @Override
    public List<Wallet> loadAllByUserId(Long userId) {
        return cache.getOrLoad(NAME, userId, TYPE,
                        () -> db.loadAllByUserId(userId).stream().map(CachedWallet::from).toList(),
                        // Owner mappings first: if the list is visible, the invalidator can find it.
                        fresh -> fresh.forEach(w ->
                                cache.put(ownerKey(w.id()), String.valueOf(userId), OWNER_TTL)))
                .stream().map(CachedWallet::toDomain).toList();
    }

    @Override
    public Optional<Wallet> loadDefaultByUserId(Long userId) {
        return loadAllByUserId(userId).stream().filter(w -> Boolean.TRUE.equals(w.getIsDefault())).findFirst();
    }

    @Override
    public Optional<Wallet> loadByUserId(Long userId) {
        return loadDefaultByUserId(userId);
    }

    @Override
    public Optional<Wallet> loadByIdAndUserId(Long id, Long userId) {
        return loadAllByUserId(userId).stream().filter(w -> Objects.equals(w.getId(), id)).findFirst();
    }

    @Override
    public boolean existsByUserIdAndCurrency(Long userId, String currency) {
        return db.existsByUserIdAndCurrency(userId, currency);
    }

    @Override
    public boolean existsByWalletNumber(String walletNumber) {
        return db.existsByWalletNumber(walletNumber);
    }

    @Override
    public Optional<Wallet> loadByWalletNumber(String walletNumber) {
        return db.loadByWalletNumber(walletNumber);
    }

    @Override
    public Optional<Wallet> loadById(Long id) {
        return db.loadById(id);
    }

    record CachedWallet(Long id, Long userId, String walletNumber, Long balance, String currency,
                        Boolean isDefault, String status, Long version,
                        LocalDateTime createdAt, LocalDateTime updatedAt) {
        static CachedWallet from(Wallet w) {
            return new CachedWallet(w.getId(), w.getUserId(), w.getWalletNumber(), w.getBalance(),
                    w.getCurrency(), w.getIsDefault(), w.getStatus(), w.getVersion(),
                    w.getCreatedAt(), w.getUpdatedAt());
        }

        Wallet toDomain() {
            return Wallet.builder().id(id).userId(userId).walletNumber(walletNumber).balance(balance)
                    .currency(currency).isDefault(isDefault).status(status).version(version)
                    .createdAt(createdAt).updatedAt(updatedAt).build();
        }
    }
}
