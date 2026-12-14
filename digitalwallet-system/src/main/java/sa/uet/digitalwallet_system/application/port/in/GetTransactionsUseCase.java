package sa.uet.digitalwallet_system.application.port.in;

import sa.uet.digitalwallet_system.domain.model.TransactionCursor;


public interface GetTransactionsUseCase {
    int DEFAULT_PAGE_SIZE = 20;
    int MAX_PAGE_SIZE = 100;

    /**
     * @param after null for the first page, otherwise the previous page's nextCursor
     * @param limit 1..{@link #MAX_PAGE_SIZE}
     */
    TransactionPage getTransactionPage(Long walletId, TransactionCursor after, int limit);
}
