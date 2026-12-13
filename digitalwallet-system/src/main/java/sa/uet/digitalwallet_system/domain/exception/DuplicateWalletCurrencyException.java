package sa.uet.digitalwallet_system.domain.exception;

public class DuplicateWalletCurrencyException
        extends RuntimeException {

    public DuplicateWalletCurrencyException(String currency) {
        super("Wallet already exists for currency: " + currency);
    }

    public DuplicateWalletCurrencyException(
            String currency, Throwable cause) {

        super("Wallet already exists for currency: " + currency, cause);
    }
}