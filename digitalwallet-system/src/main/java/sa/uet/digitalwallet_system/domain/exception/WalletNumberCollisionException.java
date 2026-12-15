package sa.uet.digitalwallet_system.domain.exception;

public class WalletNumberCollisionException extends RuntimeException {

    public WalletNumberCollisionException(String walletNumber, Throwable cause) {
        super("Wallet number already exists: " + walletNumber, cause);
    }
}
