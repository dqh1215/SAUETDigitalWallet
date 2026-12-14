package sa.uet.digitalwallet_system.domain.exception;

public class CurrencyMismatchException extends RuntimeException {
    public CurrencyMismatchException(String sourceCurrency, String targetCurrency) {
        super("Cannot transfer between wallets with different currencies: "
                + sourceCurrency + " -> " + targetCurrency);
    }
}
