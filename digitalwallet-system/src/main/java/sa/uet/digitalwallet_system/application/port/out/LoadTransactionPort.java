package sa.uet.digitalwallet_system.application.port.out;

import sa.uet.digitalwallet_system.domain.model.Transaction;
import sa.uet.digitalwallet_system.domain.model.TransactionCursor;

import java.util.List;
import java.util.Optional;

public interface LoadTransactionPort {
    List<Transaction> loadByWalletId(Long walletId);

    /** Up to {@code limit} entries of the wallet's history strictly older than {@code after}, newest first. */
    List<Transaction> loadPageByWalletId(Long walletId, TransactionCursor after, int limit);
    Optional<Transaction> loadById(Long id);
}
