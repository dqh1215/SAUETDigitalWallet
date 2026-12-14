package sa.uet.digitalwallet_system.adapter.out.persistence;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.test.context.ActiveProfiles;
import sa.uet.digitalwallet_system.application.port.in.GetTransactionsUseCase;
import sa.uet.digitalwallet_system.application.port.in.TransactionPage;
import sa.uet.digitalwallet_system.domain.model.Transaction;
import sa.uet.digitalwallet_system.domain.model.TransactionCursor;

import java.sql.PreparedStatement;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/** Keyset pagination against real MySQL: ordering, ties on created_at, inbound + outbound merge. */
@SpringBootTest
@ActiveProfiles("test")
class TransactionHistoryPagingPersistenceTest {

    private static final LocalDateTime T0 = LocalDateTime.of(2026, 12, 14, 9, 0, 0, 123_000_000);

    @Autowired GetTransactionsUseCase useCase;
    @Autowired JdbcTemplate jdbc;

    private final List<Long> userIds = new ArrayList<>();

    @AfterEach
    void cleanUp() {
        for (Long uid : userIds) {
            jdbc.update("""
                    DELETE t FROM transactions t JOIN wallets w
                      ON w.id = t.source_wallet_id OR w.id = t.target_wallet_id
                    WHERE w.user_id = ?""", uid);
        }
        for (Long uid : userIds) {
            jdbc.update("DELETE l FROM linked_bank_accounts l JOIN wallets w ON w.id = l.wallet_id WHERE w.user_id = ?", uid);
            jdbc.update("DELETE FROM wallets WHERE user_id = ?", uid);
            jdbc.update("DELETE FROM users WHERE id = ?", uid);
        }
        userIds.clear();
    }

    @Test
    void walkingAllPagesReturnsEveryEntryOnceNewestFirstIncludingTies() {
        Long me = newWallet();
        Long other = newWallet();
        Long bank = newBank(me);
        List<Long> expected = new ArrayList<>();
        // 25 entries; every 3 share the same created_at to exercise the id tie-breaker,
        // mixing inbound (topup, transfer in) and outbound (withdraw, transfer out).
        for (int i = 0; i < 25; i++) {
            LocalDateTime at = T0.plusSeconds(i / 3);
            long id = switch (i % 4) {
                case 0 -> tx("TOPUP", null, me, bank, at);
                case 1 -> tx("WITHDRAW", me, null, bank, at);
                case 2 -> tx("TRANSFER", me, other, null, at);
                default -> tx("TRANSFER", other, me, null, at);
            };
            expected.add(id);
        }
        tx("TRANSFER", other, newWallet(), null, T0.plusSeconds(3)); // unrelated, must not appear
        expected.sort(Comparator.comparing((Long id) -> createdAt(id)).thenComparing(id -> id).reversed());

        List<Long> seen = new ArrayList<>();
        TransactionCursor cursor = null;
        int pages = 0;
        do {
            TransactionPage page = useCase.getTransactionPage(me, cursor, 7);
            page.items().forEach(t -> seen.add(t.getId()));
            assertTrue(page.items().size() <= 7);
            cursor = page.nextCursor();
            pages++;
        } while (cursor != null && pages < 10);

        assertEquals(4, pages);
        assertEquals(expected, seen);
    }

    @Test
    void exactMultipleOfLimitEndsWithoutEmptyExtraPage() {
        Long me = newWallet();
        Long bank = newBank(me);
        for (int i = 0; i < 4; i++) tx("TOPUP", null, me, bank, T0.plusSeconds(i));

        TransactionPage first = useCase.getTransactionPage(me, null, 2);
        TransactionPage second = useCase.getTransactionPage(me, first.nextCursor(), 2);

        assertTrue(first.hasMore());
        assertEquals(2, second.items().size());
        assertFalse(second.hasMore());
    }

    @Test
    void emptyHistory() {
        TransactionPage page = useCase.getTransactionPage(newWallet(), null, 20);
        assertTrue(page.items().isEmpty());
        assertFalse(page.hasMore());
    }

    // ---------- helpers ----------

    private Long newWallet() {
        String tag = UUID.randomUUID().toString().substring(0, 12);
        Long userId = insert("INSERT INTO users (username, password_hash, full_name, email) VALUES (?,?,?,?)",
                "pg-" + tag, "x", "Paging Test", tag + "@pg.test");
        userIds.add(userId);
        return insert("INSERT INTO wallets (user_id, wallet_number, balance, status) VALUES (?,?,0,'ACTIVE')",
                userId, "PG" + tag);
    }

    private Long newBank(Long walletId) {
        return insert("""
                INSERT INTO linked_bank_accounts (wallet_id, bank_code, bank_name, account_number_masked, holder_name)
                VALUES (?, 'VCB', 'Vietcombank', '******6789', 'Paging Test')""", walletId);
    }

    private long tx(String type, Long source, Long target, Long bank, LocalDateTime at) {
        return insert("""
                INSERT INTO transactions (reference_code, type, source_wallet_id, target_wallet_id,
                                          linked_bank_account_id, amount, created_at)
                VALUES (?, ?, ?, ?, ?, 1, ?)""",
                UUID.randomUUID().toString(), type, source, target, bank, Timestamp.valueOf(at));
    }

    private LocalDateTime createdAt(Long txId) {
        return jdbc.queryForObject("SELECT created_at FROM transactions WHERE id = ?", LocalDateTime.class, txId);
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
}
