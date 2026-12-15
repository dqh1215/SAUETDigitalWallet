package sa.uet.digitalwallet_system.adapter.out.persistence;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.support.TransactionTemplate;
import sa.uet.digitalwallet_system.application.port.out.WalletBalancePort;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
@ActiveProfiles("test")
class WalletBalancePersistenceTest {

    @Autowired WalletBalancePort balancePort;
    @Autowired JdbcTemplate jdbc;
    @Autowired TransactionTemplate tx;

    private final List<Long> userIds = new ArrayList<>();

    @AfterEach
    void cleanUp() {
        for (Long uid : userIds) {
            jdbc.update("DELETE FROM wallets WHERE user_id = ?", uid);
            jdbc.update("DELETE FROM users WHERE id = ?", uid);
        }
        userIds.clear();
    }

    @Test
    void debitWithEnoughBalanceSucceedsAndBumpsVersion() {
        Long w = newWallet(100, "ACTIVE");
        Boolean ok = tx.execute(s -> balancePort.debit(w, 30));
        assertEquals(Boolean.TRUE, ok);
        assertEquals(70L, balance(w));
        assertEquals(1L, version(w));
    }

    @Test
    void debitExactBalanceLeavesZero() {
        Long w = newWallet(100, "ACTIVE");
        assertEquals(Boolean.TRUE, tx.execute(s -> balancePort.debit(w, 100)));
        assertEquals(0L, balance(w));
    }

    @Test
    void debitInsufficientReturnsFalseAndKeepsBalance() {
        Long w = newWallet(50, "ACTIVE");
        Boolean ok = tx.execute(s -> balancePort.debit(w, 51));
        assertEquals(Boolean.FALSE, ok);
        assertEquals(50L, balance(w));
        assertEquals(0L, version(w));
    }

    @Test
    void debitAndCreditOnInactiveWalletReturnFalse() {
        Long w = newWallet(100, "FROZEN");
        assertEquals(Boolean.FALSE, tx.execute(s -> balancePort.debit(w, 10)));
        assertEquals(Boolean.FALSE, tx.execute(s -> balancePort.credit(w, 10)));
        assertEquals(100L, balance(w));
    }

    @Test
    void creditIncreasesBalance() {
        Long w = newWallet(100, "ACTIVE");
        assertEquals(Boolean.TRUE, tx.execute(s -> balancePort.credit(w, 25)));
        assertEquals(125L, balance(w));
        assertEquals(1L, version(w));
    }

    @Test
    void creditBeyondMaxLongReturnsFalseWithoutOverflow() {
        Long w = newWallet(Long.MAX_VALUE - 10L, "ACTIVE");
        assertEquals(Boolean.FALSE, tx.execute(s -> balancePort.credit(w, 11L)));
        assertEquals(Long.MAX_VALUE - 10L, balance(w));
        assertEquals(Boolean.TRUE, tx.execute(s -> balancePort.credit(w, 10L)));
        assertEquals(Long.MAX_VALUE, balance(w));
    }

    @Test
    void nonExistingWalletReturnsFalse() {
        assertEquals(Boolean.FALSE, tx.execute(s -> balancePort.debit(-1L, 10)));
        assertEquals(Boolean.FALSE, tx.execute(s -> balancePort.credit(-1L, 10)));
    }

    @Test
    void nonPositiveAmountIsRejected() {
        Long w = newWallet(100, "ACTIVE");
        assertThrows(IllegalArgumentException.class, () -> balancePort.debit(w, 0));
        assertThrows(IllegalArgumentException.class, () -> balancePort.credit(w, -5));
        assertEquals(100L, balance(w));
    }

    @Test
    void rollbackRestoresBalance() {
        Long w = newWallet(100, "ACTIVE");
        assertThrows(IllegalStateException.class, () -> tx.executeWithoutResult(s -> {
            balancePort.debit(w, 40);
            throw new IllegalStateException("business error");
        }));
        assertEquals(100L, balance(w));
        assertEquals(0L, version(w));
    }

    @Test
    void twoConcurrentDebitsOf60On100OnlyOneSucceeds() throws Exception {
        Long w = newWallet(100, "ACTIVE");
        int ok = runConcurrently(2, 2, () -> tx.execute(s -> balancePort.debit(w, 60)));
        assertEquals(1, ok);
        assertEquals(40L, balance(w));
    }

    @Test
    void tenConcurrentDebitsOf20On100ExactlyFiveSucceed() throws Exception {
        Long w = newWallet(100, "ACTIVE");
        int ok = runConcurrently(10, 10, () -> tx.execute(s -> balancePort.debit(w, 20)));
        assertEquals(5, ok);
        assertEquals(0L, balance(w));
        assertEquals(5L, version(w));
    }

    @Test
    void concurrentCreditsAreNotLost() throws Exception {
        Long w = newWallet(0, "ACTIVE");
        int ok = runConcurrently(20, 10, () -> tx.execute(s -> balancePort.credit(w, 50)));
        assertEquals(20, ok);
        assertEquals(1000L, balance(w));
    }

    @Test
    void concurrentDebitAndCreditKeepTotalConsistent() throws Exception {
        Long w = newWallet(500, "ACTIVE");
        ExecutorService pool = Executors.newFixedThreadPool(10);
        CountDownLatch start = new CountDownLatch(1);
        AtomicInteger debitOk = new AtomicInteger();
        AtomicInteger creditOk = new AtomicInteger();
        List<Future<?>> fs = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            fs.add(pool.submit(() -> { start.await(); if (Boolean.TRUE.equals(tx.execute(s -> balancePort.debit(w, 100)))) debitOk.incrementAndGet(); return null; }));
            fs.add(pool.submit(() -> { start.await(); if (Boolean.TRUE.equals(tx.execute(s -> balancePort.credit(w, 100)))) creditOk.incrementAndGet(); return null; }));
        }
        start.countDown();
        for (Future<?> f : fs) f.get(30, TimeUnit.SECONDS);
        pool.shutdown();
        assertEquals(10, creditOk.get());
        assertEquals(500L + 100L * creditOk.get() - 100L * debitOk.get(), balance(w));
        assertTrue(balance(w) >= 0);
    }

    private int runConcurrently(int tasks, int threads, Callable<Boolean> action) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        AtomicInteger success = new AtomicInteger();
        List<Future<?>> fs = new ArrayList<>();
        for (int i = 0; i < tasks; i++) {
            fs.add(pool.submit(() -> {
                start.await();
                if (Boolean.TRUE.equals(action.call())) success.incrementAndGet();
                return null;
            }));
        }
        start.countDown();
        for (Future<?> f : fs) f.get(30, TimeUnit.SECONDS);
        pool.shutdown();
        return success.get();
    }

    private long balance(Long walletId) {
        return jdbc.queryForObject("SELECT balance FROM wallets WHERE id = ?", Long.class, walletId);
    }

    private long version(Long walletId) {
        return jdbc.queryForObject("SELECT version FROM wallets WHERE id = ?", Long.class, walletId);
    }

    private Long newWallet(long balance, String status) {
        String name = "t" + UUID.randomUUID().toString().substring(0, 12);
        jdbc.update("INSERT INTO users(username,password_hash,full_name,email) VALUES (?,?,?,?)",
                name, "x", name, name + "@t.com");
        Long uid = jdbc.queryForObject("SELECT id FROM users WHERE username = ?", Long.class, name);
        userIds.add(uid);
        jdbc.update("INSERT INTO wallets(user_id,wallet_number,balance,status,version) VALUES (?,?,?,?,0)",
                uid, UUID.randomUUID().toString().replace("-", "").substring(0, 12), balance, status);
        return jdbc.queryForObject("SELECT id FROM wallets WHERE user_id = ?", Long.class, uid);
    }
}
