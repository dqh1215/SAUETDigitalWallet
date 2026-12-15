package sa.uet.digitalwallet_system.adapter.out.persistence;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.support.TransactionTemplate;
import sa.uet.digitalwallet_system.application.port.out.IdempotencyPort;
import sa.uet.digitalwallet_system.application.port.out.LoadTransactionPort;
import sa.uet.digitalwallet_system.domain.exception.DuplicateIdempotencyKeyException;
import sa.uet.digitalwallet_system.domain.model.IdempotencyRecord;

import java.sql.PreparedStatement;
import java.sql.Statement;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
@ActiveProfiles("test")
class IdempotencyPersistenceTest {

    @Autowired IdempotencyPort idempotencyPort;
    @Autowired LoadTransactionPort loadTransactionPort;
    @Autowired JdbcTemplate jdbc;
    @Autowired TransactionTemplate tx;

    private final List<Long> userIds = new ArrayList<>();

    @AfterEach
    void cleanUp() {
        for (Long uid : userIds) {
            jdbc.update("DELETE FROM idempotency_keys WHERE user_id = ?", uid);
            jdbc.update("DELETE FROM transactions WHERE target_wallet_id IN (SELECT id FROM wallets WHERE user_id = ?)", uid);
            jdbc.update("DELETE FROM linked_bank_accounts WHERE wallet_id IN (SELECT id FROM wallets WHERE user_id = ?)", uid);
            jdbc.update("DELETE FROM wallets WHERE user_id = ?", uid);
            jdbc.update("DELETE FROM users WHERE id = ?", uid);
        }
        userIds.clear();
    }

    @Test
    void insertThenFind() {
        Long uid = newUser();
        String key = UUID.randomUUID().toString();
        IdempotencyRecord saved = tx.execute(s -> idempotencyPort.insert(uid, key, hash('a'), expiresIn(1)));

        assertNotNull(saved.getId());
        assertNull(saved.getTransactionId());
        var found = idempotencyPort.findByUserIdAndKey(uid, key).orElseThrow();
        assertEquals(hash('a'), found.getRequestHash());
        assertFalse(found.isCompleted());
    }

    @Test
    void duplicateKeySameUserIsRejected() {
        Long uid = newUser();
        String key = UUID.randomUUID().toString();
        tx.executeWithoutResult(s -> idempotencyPort.insert(uid, key, hash('a'), expiresIn(1)));

        assertThrows(DuplicateIdempotencyKeyException.class, () ->
                tx.executeWithoutResult(s -> idempotencyPort.insert(uid, key, hash('b'), expiresIn(1))));
    }

    @Test
    void sameKeyDifferentUsersAreIndependent() {
        Long u1 = newUser();
        Long u2 = newUser();
        String key = UUID.randomUUID().toString();
        tx.executeWithoutResult(s -> idempotencyPort.insert(u1, key, hash('a'), expiresIn(1)));
        assertDoesNotThrow(() ->
                tx.executeWithoutResult(s -> idempotencyPort.insert(u2, key, hash('a'), expiresIn(1))));
    }

    @Test
    void attachTransactionThenLoadIt() {
        Long uid = newUser();
        Long txId = newTopupTransaction(uid);
        String key = UUID.randomUUID().toString();
        IdempotencyRecord rec = tx.execute(s -> idempotencyPort.insert(uid, key, hash('a'), expiresIn(1)));

        Boolean first = tx.execute(s -> idempotencyPort.attachTransaction(rec.getId(), txId));
        Boolean second = tx.execute(s -> idempotencyPort.attachTransaction(rec.getId(), txId));
        assertEquals(Boolean.TRUE, first);
        assertEquals(Boolean.FALSE, second, "attach second time must return false");

        var found = idempotencyPort.findByUserIdAndKey(uid, key).orElseThrow();
        assertEquals(txId, found.getTransactionId());
        assertEquals(txId, loadTransactionPort.loadById(txId).orElseThrow().getId());
    }

    @Test
    void rollbackDoesNotKeepKey() {
        Long uid = newUser();
        String key = UUID.randomUUID().toString();
        assertThrows(IllegalStateException.class, () -> tx.executeWithoutResult(s -> {
            idempotencyPort.insert(uid, key, hash('a'), expiresIn(1));
            throw new IllegalStateException("business error");
        }));
        assertTrue(idempotencyPort.findByUserIdAndKey(uid, key).isEmpty());
    }

    @Test
    void cleanupOnlyDeletesCompletedAndExpired() {
        Long uid = newUser();
        Long txId = newTopupTransaction(uid);
        LocalDateTime past = LocalDateTime.now(ZoneOffset.UTC).minusHours(1);

        IdempotencyRecord expiredDone = tx.execute(s -> idempotencyPort.insert(uid, "done-expired-" + UUID.randomUUID(), hash('a'), past));
        IdempotencyRecord expiredPending = tx.execute(s -> idempotencyPort.insert(uid, "pend-expired-" + UUID.randomUUID(), hash('a'), past));
        IdempotencyRecord liveDone = tx.execute(s -> idempotencyPort.insert(uid, "done-live-" + UUID.randomUUID(), hash('a'), expiresIn(1)));
        tx.executeWithoutResult(s -> {
            idempotencyPort.attachTransaction(expiredDone.getId(), txId);
            idempotencyPort.attachTransaction(liveDone.getId(), txId);
        });

        tx.executeWithoutResult(s -> idempotencyPort.deleteExpired(LocalDateTime.now(ZoneOffset.UTC)));

        assertTrue(idempotencyPort.findByUserIdAndKey(uid, expiredDone.getIdemKey()).isEmpty());
        assertTrue(idempotencyPort.findByUserIdAndKey(uid, expiredPending.getIdemKey()).isPresent(), "key đang xử lý không được xóa");
        assertTrue(idempotencyPort.findByUserIdAndKey(uid, liveDone.getIdemKey()).isPresent(), "key chưa hết hạn không được xóa");
    }

    @Test
    void cleanupBatchRespectsLimitAndDeletesOnlyCompletedExpired() {
        Long uid = newUser();
        Long txId = newTopupTransaction(uid);
        LocalDateTime past = LocalDateTime.now(ZoneOffset.UTC).minusHours(1);

        IdempotencyRecord expiredDone1 = tx.execute(s -> idempotencyPort.insert(uid, "batch-done-1-" + UUID.randomUUID(), hash('a'), past));
        IdempotencyRecord expiredDone2 = tx.execute(s -> idempotencyPort.insert(uid, "batch-done-2-" + UUID.randomUUID(), hash('a'), past));
        IdempotencyRecord expiredPending = tx.execute(s -> idempotencyPort.insert(uid, "batch-pend-" + UUID.randomUUID(), hash('a'), past));
        IdempotencyRecord liveDone = tx.execute(s -> idempotencyPort.insert(uid, "batch-live-" + UUID.randomUUID(), hash('a'), expiresIn(1)));
        tx.executeWithoutResult(s -> {
            idempotencyPort.attachTransaction(expiredDone1.getId(), txId);
            idempotencyPort.attachTransaction(expiredDone2.getId(), txId);
            idempotencyPort.attachTransaction(liveDone.getId(), txId);
        });

        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        int firstBatch = tx.execute(s -> idempotencyPort.deleteExpiredBatch(now, 1));
        int secondBatch = tx.execute(s -> idempotencyPort.deleteExpiredBatch(now, 1));
        int thirdBatch = tx.execute(s -> idempotencyPort.deleteExpiredBatch(now, 1));

        assertEquals(1, firstBatch);
        assertEquals(1, secondBatch);
        assertEquals(0, thirdBatch);
        assertTrue(idempotencyPort.findByUserIdAndKey(uid, expiredDone1.getIdemKey()).isEmpty());
        assertTrue(idempotencyPort.findByUserIdAndKey(uid, expiredDone2.getIdemKey()).isEmpty());
        assertTrue(idempotencyPort.findByUserIdAndKey(uid, expiredPending.getIdemKey()).isPresent(), "key đang xử lý không được xóa");
        assertTrue(idempotencyPort.findByUserIdAndKey(uid, liveDone.getIdemKey()).isPresent(), "key chưa hết hạn không được xóa");
    }

    // ---------- helpers ----------
    private String hash(char c) { return String.valueOf(c).repeat(64); }
    private LocalDateTime expiresIn(int days) { return LocalDateTime.now(ZoneOffset.UTC).plusDays(days); }

    private Long newUser() {
        String name = "t" + UUID.randomUUID().toString().substring(0, 12);
        var kh = new GeneratedKeyHolder();
        jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    "INSERT INTO users(username,password_hash,full_name,email) VALUES (?,?,?,?)",
                    Statement.RETURN_GENERATED_KEYS);
            ps.setString(1, name); ps.setString(2, "x"); ps.setString(3, name); ps.setString(4, name + "@t.com");
            return ps;
        }, kh);
        Long id = kh.getKey().longValue();
        userIds.add(id);
        return id;
    }

    /** Tạo user-wallet-bank-transaction tối thiểu để thỏa FK/CHECK của bảng transactions. */
    private Long newTopupTransaction(Long userId) {
        jdbc.update("INSERT INTO wallets(user_id,wallet_number,balance,status,version) VALUES (?,?,0,'ACTIVE',0)",
                userId, UUID.randomUUID().toString().replace("-", "").substring(0, 12));
        Long walletId = jdbc.queryForObject("SELECT id FROM wallets WHERE user_id = ? LIMIT 1", Long.class, userId);
        jdbc.update("INSERT INTO linked_bank_accounts(wallet_id,bank_code,bank_name,account_number_masked,holder_name) VALUES (?,?,?,?,?)",
                walletId, "VCB", "Vietcombank", "****1234", "T");
        Long bankId = jdbc.queryForObject("SELECT id FROM linked_bank_accounts WHERE wallet_id = ? LIMIT 1", Long.class, walletId);
        jdbc.update("INSERT INTO transactions(reference_code,type,target_wallet_id,linked_bank_account_id,amount) VALUES (?,?,?,?,?)",
                UUID.randomUUID().toString(), "TOPUP", walletId, bankId, 100L);
        return jdbc.queryForObject("SELECT id FROM transactions WHERE target_wallet_id = ? LIMIT 1", Long.class, walletId);
    }
}
