-- Existing wallets inherit VND and is_default = 1 without changing updated_at.
ALTER TABLE wallets
    ADD COLUMN currency VARCHAR(3)
        CHARACTER SET ascii COLLATE ascii_bin
        NOT NULL DEFAULT 'VND',
    ADD COLUMN is_default TINYINT(1)
        NOT NULL DEFAULT 1,
    ADD CONSTRAINT chk_wallets_currency
        CHECK (currency IN ('VND', 'USD')),

    ADD CONSTRAINT chk_wallets_default_currency
        CHECK (
            (currency = 'VND' AND is_default = 1)
            OR
            (currency = 'USD' AND is_default = 0)
        ),

    ADD UNIQUE KEY uq_wallets_user_currency
        (user_id, currency),
    DROP INDEX uq_wallets_user,

    ADD COLUMN default_marker BIGINT
        GENERATED ALWAYS AS
        (IF(is_default = 1, user_id, NULL)) STORED,

    ADD UNIQUE KEY uq_wallets_one_default
        (default_marker);
