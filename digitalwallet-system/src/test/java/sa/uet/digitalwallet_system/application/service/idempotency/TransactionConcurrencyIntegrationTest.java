package sa.uet.digitalwallet_system.application.service.idempotency;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.test.context.ActiveProfiles;
import sa.uet.digitalwallet_system.application.port.in.*;
import sa.uet.digitalwallet_system.domain.exception.CurrencyMismatchException;
import sa.uet.digitalwallet_system.domain.exception.IdempotencyKeyReuseException;
import sa.uet.digitalwallet_system.domain.exception.InsufficientBalanceException;

import java.sql.PreparedStatement;
import java.sql.Statement;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.*;

/**
 * UC1 (idempotency) and UC2 (double spend) against a real MySQL with real transactions.
 * Requires the test DB from application-test.properties (schema p1 + idempotency migration).
 */
@SpringBootTest
@ActiveProfiles("test")
class TransactionConcurrencyIntegrationTest {

    @Autowired IdempotentTransactionUseCase useCase;
    @Autowired JdbcTemplate jdbc;

    private final List<Long> userIds = new ArrayList<>();

    @AfterEach
    void cleanUp() {
        for (Long uid : userIds) {
            jdbc.update("DELETE FROM idempotency_keys WHERE user_id = ?", uid);
        }
        for (Long uid : userIds) {
            jdbc.update("""
                    DELETE t FROM transactions t JOIN wallets w
                      ON w.id = t.source_wallet_id OR w.id = t.target_wallet_id
                    WHERE w.user_id = ?""", uid);
            jdbc.update("DELETE l FROM linked_bank_accounts l JOIN wallets w ON w.id = l.wallet_id WHERE w.user_id = ?", uid);
            jdbc.update("DELETE FROM wallets WHERE user_id = ?", uid);
            jdbc.update("DELETE FROM users WHERE id = ?", uid);
        }
        userIds.clear();
    }

    // ---------- UC1: same request delivered many times executes exactly once ----------

    @Test
    void sequentialRetryReplaysSameResultAndChargesOnce() {
        Account a = newAccount(1_000);
        String key = UUID.randomUUID().toString();
        WithdrawCommand cmd = new WithdrawCommand(a.walletId, a.bankId, 100L, "uc1");

        IdempotentResult first = useCase.withdraw(a.userId, key, cmd);
        IdempotentResult second = useCase.withdraw(a.userId, key, cmd);

        assertFalse(first.replayed());
        assertTrue(second.replayed());
        assertEquals(first.transaction().getReferenceCode(), second.transaction().getReferenceCode());
        assertEquals(900L, balance(a.walletId));
        assertEquals(1, ledgerRows(a.walletId));
    }

    @Test
    void twentyConcurrentRequestsWithSameKeyExecuteOnce() throws Exception {
        Account a = newAccount(1_000);
        String key = UUID.randomUUID().toString();
        WithdrawCommand cmd = new WithdrawCommand(a.walletId, a.bankId, 10L, "uc1-concurrent");

        List<Object> outcomes = runConcurrently(20, i -> () -> useCase.withdraw(a.userId, key, cmd));

        Set<String> refs = new HashSet<>();
        long replays = 0;
        for (Object o : outcomes) {
            assertInstanceOf(IdempotentResult.class, o, "unexpected failure: " + o);
            IdempotentResult r = (IdempotentResult) o;
            refs.add(r.transaction().getReferenceCode());
            if (r.replayed()) replays++;
        }
        assertEquals(1, refs.size(), "all callers must see the same referenceCode");
        assertEquals(19, replays);
        assertEquals(990L, balance(a.walletId));
        assertEquals(1, ledgerRows(a.walletId));
    }

    @Test
    void sameKeyWithDifferentBodyIsRejected() {
        Account a = newAccount(1_000);
        String key = UUID.randomUUID().toString();
        useCase.withdraw(a.userId, key, new WithdrawCommand(a.walletId, a.bankId, 100L, null));

        assertThrows(IdempotencyKeyReuseException.class,
                () -> useCase.withdraw(a.userId, key, new WithdrawCommand(a.walletId, a.bankId, 200L, null)));
        assertEquals(900L, balance(a.walletId));
    }

    @Test
    void sameKeyIsIndependentAcrossUsers() {
        Account a = newAccount(1_000);
        Account b = newAccount(1_000);
        String key = UUID.randomUUID().toString();

        IdempotentResult ra = useCase.withdraw(a.userId, key, new WithdrawCommand(a.walletId, a.bankId, 100L, null));
        IdempotentResult rb = useCase.withdraw(b.userId, key, new WithdrawCommand(b.walletId, b.bankId, 100L, null));

        assertFalse(rb.replayed());
        assertNotEquals(ra.transaction().getReferenceCode(), rb.transaction().getReferenceCode());
        assertEquals(900L, balance(a.walletId));
        assertEquals(900L, balance(b.walletId));
    }

    @Test
    void businessFailureDoesNotConsumeTheKey() {
        Account a = newAccount(50);
        String key = UUID.randomUUID().toString();
        WithdrawCommand cmd = new WithdrawCommand(a.walletId, a.bankId, 100L, null);

        assertThrows(InsufficientBalanceException.class, () -> useCase.withdraw(a.userId, key, cmd));
        assertEquals(0, jdbc.queryForObject(
                "SELECT COUNT(*) FROM idempotency_keys WHERE user_id = ?", Integer.class, a.userId));

        useCase.topup(a.userId, UUID.randomUUID().toString(), new TopupCommand(a.walletId, a.bankId, 100L, null));
        IdempotentResult retry = useCase.withdraw(a.userId, key, cmd);
        assertFalse(retry.replayed());
        assertEquals(50L, balance(a.walletId));
    }

    // ---------- UC2: concurrent spends can never exceed the balance ----------

    @Test
    void twoConcurrentSpendsAboveBalanceOnlyOneSucceeds() throws Exception {
        Account a = newAccount(100);

        List<Object> outcomes = runConcurrently(2, i -> () -> useCase.withdraw(a.userId,
                UUID.randomUUID().toString(), new WithdrawCommand(a.walletId, a.bankId, 60L, null)));

        assertEquals(1, count(outcomes, IdempotentResult.class));
        assertEquals(1, count(outcomes, InsufficientBalanceException.class));
        assertEquals(40L, balance(a.walletId));
        assertEquals(1, ledgerRows(a.walletId));
    }

    @Test
    void tenConcurrentWithdrawalsStopAtZero() throws Exception {
        Account a = newAccount(100);

        List<Object> outcomes = runConcurrently(10, i -> () -> useCase.withdraw(a.userId,
                UUID.randomUUID().toString(), new WithdrawCommand(a.walletId, a.bankId, 20L, null)));

        assertEquals(5, count(outcomes, IdempotentResult.class));
        assertEquals(5, count(outcomes, InsufficientBalanceException.class));
        assertEquals(0L, balance(a.walletId));
    }

    @Test
    void concurrentCrossTransfersPreserveTotalWithoutDeadlockFailures() throws Exception {
        Account a = newAccount(10_000);
        Account b = newAccount(10_000);
        String numberA = walletNumber(a.walletId);
        String numberB = walletNumber(b.walletId);

        List<Object> outcomes = runConcurrently(40, i -> () -> i % 2 == 0
                ? useCase.transfer(a.userId, UUID.randomUUID().toString(),
                        new TransferCommand(a.walletId, numberB, 100L, null))
                : useCase.transfer(b.userId, UUID.randomUUID().toString(),
                        new TransferCommand(b.walletId, numberA, 100L, null)));

        assertEquals(40, count(outcomes, IdempotentResult.class), "failures: " + failures(outcomes));
        assertEquals(20_000L, balance(a.walletId) + balance(b.walletId));
        assertEquals(10_000L, balance(a.walletId));
    }

    @Test
    void twoConcurrentTransfersAboveBalanceOnlyOneSucceeds() throws Exception {
        Account a = newAccount(100);
        Account b = newAccount(0);
        Account c = newAccount(0);
        String numberB = walletNumber(b.walletId);
        String numberC = walletNumber(c.walletId);

        List<Object> outcomes = runConcurrently(2, i -> () -> useCase.transfer(a.userId,
                UUID.randomUUID().toString(),
                new TransferCommand(a.walletId, i == 0 ? numberB : numberC, 60L, null)));

        assertEquals(1, count(outcomes, IdempotentResult.class), "failures: " + failures(outcomes));
        assertEquals(1, count(outcomes, InsufficientBalanceException.class));
        assertEquals(40L, balance(a.walletId));
        assertEquals(60L, balance(b.walletId) + balance(c.walletId));
        assertEquals(1, ledgerRows(a.walletId));
    }

    @Test
    void concurrentTopupAndWithdrawPreserveBalanceAndLedger() throws Exception {
        Account a = newAccount(500);

        List<Object> outcomes = runConcurrently(20, i -> () -> i % 2 == 0
                ? useCase.topup(a.userId, UUID.randomUUID().toString(),
                        new TopupCommand(a.walletId, a.bankId, 100L, null))
                : useCase.withdraw(a.userId, UUID.randomUUID().toString(),
                        new WithdrawCommand(a.walletId, a.bankId, 100L, null)));

        long topupOk = outcomes.stream()
                .filter(IdempotentResult.class::isInstance)
                .map(IdempotentResult.class::cast)
                .filter(r -> "TOPUP".equals(r.transaction().getType()))
                .count();
        long withdrawOk = outcomes.stream()
                .filter(IdempotentResult.class::isInstance)
                .map(IdempotentResult.class::cast)
                .filter(r -> "WITHDRAW".equals(r.transaction().getType()))
                .count();
        long insufficient = count(outcomes, InsufficientBalanceException.class);

        assertEquals(10, topupOk, "failures: " + failures(outcomes));
        assertEquals(10, withdrawOk + insufficient, "unexpected outcomes: " + failures(outcomes));
        assertEquals(500L + 100L * topupOk - 100L * withdrawOk, balance(a.walletId));
        assertTrue(balance(a.walletId) >= 0);
        assertEquals((int) (topupOk + withdrawOk), ledgerRows(a.walletId));
    }

    // ---------- currencies ----------

    @Test
    void transferFromVndToUsdWalletIsRejectedAndBalancesUnchanged() {
        Account a = newAccount(1_000);
        Account b = newAccount(0);
        Long usdWalletId = insert("""
                INSERT INTO wallets (user_id, wallet_number, balance, status, currency, is_default)
                VALUES (?, ?, 0, 'ACTIVE', 'USD', 0)""", b.userId, "P3USD" + b.userId);

        assertThrows(CurrencyMismatchException.class, () -> useCase.transfer(a.userId,
                UUID.randomUUID().toString(), new TransferCommand(a.walletId, walletNumber(usdWalletId), 100L, null)));

        assertEquals(1_000L, balance(a.walletId));
        assertEquals(0L, balance(usdWalletId));
        assertEquals(0, ledgerRows(a.walletId));
    }

    // ---------- helpers ----------

    private record Account(Long userId, Long walletId, Long bankId) {}

    private Account newAccount(long balance) {
        String tag = UUID.randomUUID().toString().substring(0, 12);
        Long userId = insert("INSERT INTO users (username, password_hash, full_name, email) VALUES (?,?,?,?)",
                "p3-" + tag, "x", "P3 Test", tag + "@p3.test");
        userIds.add(userId);
        Long walletId = insert("INSERT INTO wallets (user_id, wallet_number, balance, status) VALUES (?,?,?, 'ACTIVE')",
                userId, "P3" + tag, balance);
        Long bankId = insert("""
                INSERT INTO linked_bank_accounts (wallet_id, bank_code, bank_name, account_number_masked, holder_name)
                VALUES (?, 'VCB', 'Vietcombank', '******6789', 'P3 Test')""", walletId);
        return new Account(userId, walletId, bankId);
    }

    private Long insert(String sql, Object... args) {
        GeneratedKeyHolder keys = new GeneratedKeyHolder();
        jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS);
            for (int i = 0; i < args.length; i++) ps.setObject(i + 1, args[i]);
            return ps;
        }, keys);
        return Objects.requireNonNull(keys.getKey()).longValue();
    }

    private long balance(Long walletId) {
        return jdbc.queryForObject("SELECT balance FROM wallets WHERE id = ?", Long.class, walletId);
    }

    private String walletNumber(Long walletId) {
        return jdbc.queryForObject("SELECT wallet_number FROM wallets WHERE id = ?", String.class, walletId);
    }

    private int ledgerRows(Long walletId) {
        return jdbc.queryForObject(
                "SELECT COUNT(*) FROM transactions WHERE source_wallet_id = ? OR target_wallet_id = ?",
                Integer.class, walletId, walletId);
    }

    /** Starts all tasks at the same instant; each outcome is the result or the thrown exception. */
    private List<Object> runConcurrently(int n, java.util.function.IntFunction<Supplier<Object>> task)
            throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(n);
        CountDownLatch ready = new CountDownLatch(n);
        CountDownLatch go = new CountDownLatch(1);
        List<Future<Object>> futures = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            Supplier<Object> work = task.apply(i);
            futures.add(pool.submit(() -> {
                ready.countDown();
                go.await();
                try {
                    return work.get();
                } catch (RuntimeException ex) {
                    return ex;
                }
            }));
        }
        ready.await();
        go.countDown();
        List<Object> outcomes = new ArrayList<>();
        for (Future<Object> f : futures) outcomes.add(f.get(60, TimeUnit.SECONDS));
        pool.shutdown();
        return outcomes;
    }

    private static long count(List<Object> outcomes, Class<?> type) {
        return outcomes.stream().filter(type::isInstance).count();
    }

    private static List<String> failures(List<Object> outcomes) {
        return outcomes.stream().filter(o -> o instanceof Throwable)
                .map(o -> o.getClass().getSimpleName() + ": " + ((Throwable) o).getMessage()).toList();
    }
}
