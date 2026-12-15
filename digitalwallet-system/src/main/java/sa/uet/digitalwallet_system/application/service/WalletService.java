package sa.uet.digitalwallet_system.application.service;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import sa.uet.digitalwallet_system.application.port.in.CreateWalletCommand;
import sa.uet.digitalwallet_system.application.port.in.CreateWalletUseCase;
import sa.uet.digitalwallet_system.application.port.in.GetWalletUseCase;
import sa.uet.digitalwallet_system.application.port.in.ListWalletsUseCase;
import sa.uet.digitalwallet_system.application.port.out.LoadWalletPort;
import sa.uet.digitalwallet_system.application.port.out.SaveWalletPort;
import sa.uet.digitalwallet_system.domain.exception.DuplicateWalletCurrencyException;
import sa.uet.digitalwallet_system.domain.exception.UnsupportedCurrencyException;
import sa.uet.digitalwallet_system.domain.exception.WalletNotFoundException;
import sa.uet.digitalwallet_system.domain.model.Wallet;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Comparator;
import java.util.List;

@Service
@RequiredArgsConstructor
public class WalletService implements
        GetWalletUseCase,
        ListWalletsUseCase,
        CreateWalletUseCase {

    private final LoadWalletPort loadWalletPort;
    private final SaveWalletPort saveWalletPort;
    private final WalletNumberGenerator walletNumberGenerator;
    private final WalletCreationRetry walletCreationRetry;

    @Override
    @Transactional(readOnly = true)
    public Wallet getWallet(Long userId) {

        return getWallet(userId, null);
    }

    @Override
    @Transactional(readOnly = true)
    public Wallet getWallet(Long userId, Long walletId) {

        return (walletId == null
                ? loadWalletPort.loadDefaultByUserId(userId)
                : loadWalletPort.loadByIdAndUserId(walletId, userId))
                .orElseThrow(WalletNotFoundException::new);
    }

    @Override
    @Transactional(readOnly = true)
    public List<Wallet> listWallets(Long userId) {

        return loadWalletPort.loadAllByUserId(userId)
                .stream()
                .sorted(
                        Comparator.comparing(
                                (Wallet wallet) ->
                                        !Boolean.TRUE.equals(
                                                wallet.getIsDefault()
                                        )
                        ).thenComparing(Wallet::getId)
                )
                .toList();
    }

    @Override
    public Wallet createWallet(CreateWalletCommand command) {

        String currency = command.getCurrency();

        if (!"VND".equals(currency)
                && !"USD".equals(currency)) {

            throw new UnsupportedCurrencyException();
        }

        return walletCreationRetry.execute(currency, () -> {

            Long userId = command.getUserId();

            getWallet(userId, null);

            if (loadWalletPort.existsByUserIdAndCurrency(
                    userId, currency)) {

                throw new DuplicateWalletCurrencyException(currency);
            }

            LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);

            Wallet wallet = Wallet.builder()
                    .userId(userId)
                    .walletNumber(walletNumberGenerator.generate())
                    .balance(0L)
                    .currency(currency)
                    .isDefault("VND".equals(currency))
                    .status("ACTIVE")
                    .version(0L)
                    .createdAt(now)
                    .updatedAt(now)
                    .build();

            return saveWalletPort.save(wallet);
        });
    }
}