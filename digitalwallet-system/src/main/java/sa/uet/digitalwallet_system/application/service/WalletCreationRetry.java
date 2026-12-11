package sa.uet.digitalwallet_system.application.service;

import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import sa.uet.digitalwallet_system.domain.exception.DuplicateWalletCurrencyException;

import java.sql.SQLException;
import java.util.function.Supplier;
import java.util.regex.Pattern;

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

            } catch (RuntimeException ex) {

                if (violatesUniqueKey(ex, "uq_wallets_user_currency")
                        || violatesUniqueKey(ex, "uq_wallets_one_default")) {

                    throw new DuplicateWalletCurrencyException(
                            currency, ex
                    );
                }

                if (attempt >= MAX_ATTEMPTS
                        || !violatesUniqueKey(ex, "uq_wallets_number")) {
                    throw ex;
                }
            }
        }
    }

    static boolean violatesUniqueKey(Throwable failure, String key) {

        Pattern pattern = Pattern.compile(
                "(?i)for key ['`\"](?:[\\w]+\\.)*"
                        + Pattern.quote(key)
                        + "['`\"]"
        );

        for (Throwable cause = failure;
             cause != null;
             cause = cause.getCause()) {

            if (cause instanceof SQLException sql
                    && sql.getErrorCode() == 1062
                    && sql.getMessage() != null
                    && pattern.matcher(sql.getMessage()).find()) {

                return true;
            }
        }

        return false;
    }
}