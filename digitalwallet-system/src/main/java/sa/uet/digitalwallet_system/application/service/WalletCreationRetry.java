package sa.uet.digitalwallet_system.application.service;

import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import sa.uet.digitalwallet_system.domain.exception.WalletNumberCollisionException;

import java.util.function.Supplier;

@Component
public class WalletCreationRetry {

    private static final int MAX_ATTEMPTS = 3;

    private final TransactionTemplate transaction;

    public WalletCreationRetry(PlatformTransactionManager manager) {
        transaction = new TransactionTemplate(manager);

        transaction.setPropagationBehavior(
                TransactionDefinition.PROPAGATION_REQUIRES_NEW
        );
    }

    public <T> T execute(String currency, Supplier<T> operation) {

        for (int attempt = 1; ; attempt++) {
            try {
                return transaction.execute(
                        status -> operation.get()
                );

            } catch (WalletNumberCollisionException ex) {

                if (attempt >= MAX_ATTEMPTS) {
                    throw ex;
                }
            }
        }
    }
}