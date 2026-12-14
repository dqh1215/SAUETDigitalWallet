package sa.uet.digitalwallet_system.application.port.in;

import sa.uet.digitalwallet_system.domain.model.Transaction;
import sa.uet.digitalwallet_system.domain.model.TransactionCursor;

import java.util.List;

/** One page of history, newest first. {@code nextCursor} is null on the last page. */
public record TransactionPage(List<Transaction> items, TransactionCursor nextCursor) {

    public boolean hasMore() {
        return nextCursor != null;
    }
}
