package sa.uet.digitalwallet_system.adapter.in.web.dto.response;

import lombok.Builder;
import lombok.Value;
import sa.uet.digitalwallet_system.adapter.in.web.support.TransactionCursorCodec;
import sa.uet.digitalwallet_system.application.port.in.TransactionPage;

import java.util.List;

@Value
@Builder
public class TransactionPageResponse {
    List<TransactionResponse> items;
    /** Pass as {@code cursor} to fetch the next page; null on the last page. */
    String nextCursor;
    boolean hasMore;

    public static TransactionPageResponse fromDomain(TransactionPage page) {
        return TransactionPageResponse.builder()
                .items(page.items().stream().map(TransactionResponse::fromDomain).toList())
                .nextCursor(TransactionCursorCodec.encode(page.nextCursor()))
                .hasMore(page.hasMore())
                .build();
    }
}
