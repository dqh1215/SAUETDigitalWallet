package sa.uet.digitalwallet_system.domain.exception;

public class UnsupportedCurrencyException
        extends IllegalArgumentException {

    public UnsupportedCurrencyException() {
        super("Unsupported currency: only VND and USD are supported");
    }
}