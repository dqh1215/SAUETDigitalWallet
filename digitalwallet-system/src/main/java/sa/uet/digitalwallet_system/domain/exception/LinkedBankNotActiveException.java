package sa.uet.digitalwallet_system.domain.exception;

public class LinkedBankNotActiveException extends RuntimeException {
    public LinkedBankNotActiveException() {
        super("Linked bank account is not active");
    }
}
