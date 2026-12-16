package sa.uet.digitalwallet_system.adapter.out.redis;

import sa.uet.digitalwallet_system.adapter.out.persistence.LinkedBankPersistenceAdapter;
import sa.uet.digitalwallet_system.application.port.out.LoadLinkedBankPort;
import sa.uet.digitalwallet_system.domain.model.LinkedBankAccount;
import tools.jackson.core.type.TypeReference;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

/**
 * Decorator over the JPA linked-bank adapter: caches only the "active banks of my wallet" list
 * shown by GET /linked-banks. The checks done before a top-up or withdrawal
 * ({@code loadByIdAndWalletId}) always read MySQL, so an unlinked account can never be used.
 */
public class CachingLinkedBankQueryAdapter implements LoadLinkedBankPort {

    static final String NAME = "banks";
    private static final TypeReference<List<CachedBank>> TYPE = new TypeReference<>() {
    };

    private final LinkedBankPersistenceAdapter db;
    private final RedisReadCache cache;

    public CachingLinkedBankQueryAdapter(LinkedBankPersistenceAdapter db, RedisReadCache cache) {
        this.db = db;
        this.cache = cache;
    }

    @Override
    public List<LinkedBankAccount> loadActiveByWalletId(Long walletId) {
        return cache.getOrLoad(NAME, walletId, TYPE,
                        () -> db.loadActiveByWalletId(walletId).stream().map(CachedBank::from).toList(),
                        fresh -> { })
                .stream().map(CachedBank::toDomain).toList();
    }

    @Override
    public Optional<LinkedBankAccount> loadByIdAndWalletId(Long id, Long walletId) {
        return db.loadByIdAndWalletId(id, walletId);
    }

    @Override
    public Optional<LinkedBankAccount> loadById(Long id) {
        return db.loadById(id);
    }

    record CachedBank(Long id, Long walletId, String bankCode, String bankName, String accountNumberMasked,
                      String holderName, String status, LocalDateTime linkedAt, LocalDateTime unlinkedAt) {
        static CachedBank from(LinkedBankAccount b) {
            return new CachedBank(b.getId(), b.getWalletId(), b.getBankCode(), b.getBankName(),
                    b.getAccountNumberMasked(), b.getHolderName(), b.getStatus(), b.getLinkedAt(), b.getUnlinkedAt());
        }

        LinkedBankAccount toDomain() {
            return LinkedBankAccount.builder().id(id).walletId(walletId).bankCode(bankCode).bankName(bankName)
                    .accountNumberMasked(accountNumberMasked).holderName(holderName).status(status)
                    .linkedAt(linkedAt).unlinkedAt(unlinkedAt).build();
        }
    }
}
