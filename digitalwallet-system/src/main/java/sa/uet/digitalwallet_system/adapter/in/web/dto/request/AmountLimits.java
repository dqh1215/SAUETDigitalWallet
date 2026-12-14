package sa.uet.digitalwallet_system.adapter.in.web.dto.request;

/** Bounds for money amounts in requests, in the wallet currency's minor unit (dong / cent). */
public final class AmountLimits {

    /**
     * 10^12 minor units per transaction (1,000 billion VND or 10 billion USD): far above any
     * real payment, and keeps balance arithmetic far away from BIGINT overflow.
     */
    public static final long MAX_AMOUNT = 1_000_000_000_000L;
    public static final String MAX_AMOUNT_MESSAGE = "Amount must not exceed 1000000000000";

    private AmountLimits() {}
}
