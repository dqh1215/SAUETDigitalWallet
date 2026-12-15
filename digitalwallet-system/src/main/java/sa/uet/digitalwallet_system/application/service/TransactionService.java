package sa.uet.digitalwallet_system.application.service;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import sa.uet.digitalwallet_system.application.port.in.*;
import sa.uet.digitalwallet_system.application.port.out.*;
import sa.uet.digitalwallet_system.domain.exception.*;
import sa.uet.digitalwallet_system.domain.model.LinkedBankAccount;
import sa.uet.digitalwallet_system.domain.model.Transaction;
import sa.uet.digitalwallet_system.domain.model.TransactionCursor;
import sa.uet.digitalwallet_system.domain.model.Wallet;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Balance changes go through {@link WalletBalancePort}: a single conditional UPDATE per wallet
 * (no read-modify-write), so concurrent requests can never overdraw a wallet. Wallet reads here
 * are only for validation and error classification; the UPDATE result is authoritative.
 */
@Service
@RequiredArgsConstructor
public class TransactionService implements TopupUseCase, WithdrawUseCase, TransferUseCase, GetTransactionsUseCase {

    private final LoadWalletPort loadWalletPort;
    private final WalletBalancePort walletBalancePort;
    private final LoadLinkedBankPort loadLinkedBankPort;
    private final SaveTransactionPort saveTransactionPort;
    private final LoadTransactionPort loadTransactionPort;

    @Override
    @Transactional
    public Transaction topup(TopupCommand command) {
        Wallet wallet = loadActiveWallet(command.getWalletId());
        requireActiveLinkedBank(command.getLinkedBankAccountId(), wallet.getId());

        if (!walletBalancePort.credit(wallet.getId(), command.getAmount())) {
            throw creditFailure(wallet.getId());
        }

        return saveTransactionPort.save(Transaction.builder()
                .referenceCode(UUID.randomUUID().toString())
                .type("TOPUP")
                .targetWalletId(wallet.getId())
                .linkedBankAccountId(command.getLinkedBankAccountId())
                .amount(command.getAmount())
                .description(command.getDescription())
                .createdAt(LocalDateTime.now(ZoneOffset.UTC))
                .build());
    }

    @Override
    @Transactional
    public Transaction withdraw(WithdrawCommand command) {
        Wallet wallet = loadActiveWallet(command.getWalletId());
        requireActiveLinkedBank(command.getLinkedBankAccountId(), wallet.getId());

        if (!walletBalancePort.debit(wallet.getId(), command.getAmount())) {
            throw debitFailure(wallet.getId());
        }

        return saveTransactionPort.save(Transaction.builder()
                .referenceCode(UUID.randomUUID().toString())
                .type("WITHDRAW")
                .sourceWalletId(wallet.getId())
                .linkedBankAccountId(command.getLinkedBankAccountId())
                .amount(command.getAmount())
                .description(command.getDescription())
                .createdAt(LocalDateTime.now(ZoneOffset.UTC))
                .build());
    }

    @Override
    @Transactional
    public Transaction transfer(TransferCommand command) {
        Wallet source = loadWalletPort.loadById(command.getSourceWalletId())
                .orElseThrow(WalletNotFoundException::new);
        Wallet target = loadWalletPort.loadByWalletNumber(command.getTargetWalletNumber())
                .orElseThrow(() -> new WalletNotFoundException("Target wallet not found: " + command.getTargetWalletNumber()));

        if (source.getId().equals(target.getId())) {
            throw new IllegalArgumentException("Cannot transfer to the same wallet");
        }
        requireActive(source);
        requireActive(target);
        if (!Objects.equals(source.getCurrency(), target.getCurrency())) {
            throw new CurrencyMismatchException(source.getCurrency(), target.getCurrency());
        }

        // Lock rows in ascending id order so A->B and B->A transfers cannot deadlock.
        long amount = command.getAmount();
        if (source.getId() < target.getId()) {
            debitOrThrow(source.getId(), amount);
            creditOrThrow(target.getId(), amount);
        } else {
            // Fast-fail before taking a row lock on target when source is already known short.
            // Atomic debit below still enforces balance >= amount under concurrency.
            if (source.getBalance() != null && source.getBalance() < amount) {
                throw new InsufficientBalanceException();
            }
            creditOrThrow(target.getId(), amount);
            debitOrThrow(source.getId(), amount);
        }

        return saveTransactionPort.save(Transaction.builder()
                .referenceCode(UUID.randomUUID().toString())
                .type("TRANSFER")
                .sourceWalletId(source.getId())
                .targetWalletId(target.getId())
                .amount(amount)
                .description(command.getDescription())
                .createdAt(LocalDateTime.now(ZoneOffset.UTC))
                .build());
    }

    @Override
    @Transactional(readOnly = true)
    public TransactionPage getTransactionPage(Long walletId, TransactionCursor after, int limit) {
        if (limit < 1 || limit > MAX_PAGE_SIZE) {
            throw new IllegalArgumentException("limit must be between 1 and " + MAX_PAGE_SIZE);
        }
        // Fetch one extra row to know whether another page exists, without a COUNT(*).
        List<Transaction> rows = loadTransactionPort.loadPageByWalletId(
                walletId, after == null ? TransactionCursor.START : after, limit + 1);
        if (rows.size() <= limit) {
            return new TransactionPage(rows, null);
        }
        List<Transaction> items = rows.subList(0, limit);
        return new TransactionPage(List.copyOf(items), TransactionCursor.of(items.get(limit - 1)));
    }

    private Wallet loadActiveWallet(Long walletId) {
        Wallet wallet = loadWalletPort.loadById(walletId).orElseThrow(WalletNotFoundException::new);
        requireActive(wallet);
        return wallet;
    }

    private void requireActive(Wallet wallet) {
        if (!"ACTIVE".equals(wallet.getStatus())) {
            throw new WalletNotActiveException(wallet.getWalletNumber());
        }
    }

    private void requireActiveLinkedBank(Long linkedBankAccountId, Long walletId) {
        LinkedBankAccount bank = loadLinkedBankPort.loadByIdAndWalletId(linkedBankAccountId, walletId)
                .orElseThrow(LinkedBankNotFoundException::new);
        if (!"ACTIVE".equals(bank.getStatus())) {
            throw new LinkedBankNotActiveException();
        }
    }

    private void debitOrThrow(Long walletId, long amount) {
        if (!walletBalancePort.debit(walletId, amount)) {
            throw debitFailure(walletId);
        }
    }

    private void creditOrThrow(Long walletId, long amount) {
        if (!walletBalancePort.credit(walletId, amount)) {
            throw creditFailure(walletId);
        }
    }

    /** UPDATE matched no row: re-read to tell missing / inactive / insufficient apart. */
    private RuntimeException debitFailure(Long walletId) {
        return loadWalletPort.loadById(walletId)
                .<RuntimeException>map(w -> "ACTIVE".equals(w.getStatus())
                        ? new InsufficientBalanceException()
                        : new WalletNotActiveException(w.getWalletNumber()))
                .orElseGet(WalletNotFoundException::new);
    }

    private RuntimeException creditFailure(Long walletId) {
        return loadWalletPort.loadById(walletId)
                .<RuntimeException>map(w -> "ACTIVE".equals(w.getStatus())
                        ? new IllegalArgumentException("Wallet balance limit exceeded")
                        : new WalletNotActiveException(w.getWalletNumber()))
                .orElseGet(WalletNotFoundException::new);
    }
}
