-- Phase 2 (P3): indexes for keyset-paginated wallet history.
-- Run after digitalwallet_p2_idempotency.sql.
--
-- History is read as ORDER BY created_at DESC, id DESC per wallet. The Phase 1 indexes were
-- (wallet, created_at DESC) with the implicit ascending PK, so MySQL had to read every row of
-- the wallet and filesort. (wallet, created_at, id) lets it scan the index backward and stop
-- after LIMIT rows. Each index is dropped and re-added in one ALTER so the foreign keys on
-- source_wallet_id / target_wallet_id always keep a usable index.
ALTER TABLE transactions
    DROP INDEX idx_tx_source_created,
    ADD INDEX idx_tx_source_created (source_wallet_id, created_at, id);

ALTER TABLE transactions
    DROP INDEX idx_tx_target_created,
    ADD INDEX idx_tx_target_created (target_wallet_id, created_at, id);
