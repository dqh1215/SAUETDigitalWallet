#!/usr/bin/env bash
set -euo pipefail

script_dir="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
database=multiwallet_test
instance="dw-multiwallet-test-$$-$RANDOM"

# By default use a new MySQL 8.4 container with no published ports or persistent storage.
# On Windows, MYSQL_TEST_BIN can point to a directory containing the MySQL server,
# client and mysqladmin executables. This mode starts its own named-pipe-only server.
if [[ -n "${MYSQL_TEST_BIN:-}" ]]; then
    work_dir="$(mktemp -d)"
    data_dir="$(cygpath -w "$work_dir/data")"
    log_file="$(cygpath -w "$work_dir/mysql.log")"
    server_pid=
    connection=(--no-defaults --protocol=PIPE "--socket=$instance" --user=root)

    cleanup() {
        if [[ -n "$server_pid" ]]; then
            if ! "$MYSQL_TEST_BIN/mysqladmin.exe" "${connection[@]}" shutdown >/dev/null 2>&1; then
                kill "$server_pid" 2>/dev/null || true
            fi
            wait "$server_pid" 2>/dev/null || true
        fi
        cd -- "$work_dir"
        rm -rf -- ./data
        rm -f -- ./mysql.log
        cd -- "$script_dir"
        rmdir -- "$work_dir"
    }
    trap cleanup EXIT
    "$MYSQL_TEST_BIN/mysqld.exe" --no-defaults --initialize-insecure "--datadir=$data_dir" --console
    "$MYSQL_TEST_BIN/mysqld.exe" --no-defaults "--datadir=$data_dir" --mysqlx=OFF \
        --skip-networking --enable-named-pipe "--socket=$instance" "--log-error=$log_file" &
    server_pid=$!

    mysql_test() {
        "$MYSQL_TEST_BIN/mysql.exe" "${connection[@]}" --batch --skip-column-names "$@" | tr -d '\r'
    }
    mysql_ready() {
        "$MYSQL_TEST_BIN/mysqladmin.exe" "${connection[@]}" ping
    }
    mysql_log() {
        cat "$work_dir/mysql.log"
    }
else
    container_id="$(docker run --rm --detach --name "$instance" --network none --tmpfs /var/lib/mysql \
        --env MYSQL_ALLOW_EMPTY_PASSWORD=yes mysql:8.4)"
    trap 'docker stop "$container_id" >/dev/null' EXIT

    mysql_test() {
        docker exec -i "$container_id" mysql --no-defaults --user=root --batch --skip-column-names "$@"
    }
    mysql_ready() {
        # The temporary server used by the image initializer does not accept TCP.
        docker exec "$container_id" mysqladmin --no-defaults --host=127.0.0.1 --user=root ping
    }
    mysql_log() {
        docker logs "$container_id"
    }
fi

for ((attempt = 1; attempt <= 60; attempt++)); do
    if mysql_ready >/dev/null 2>&1; then break; fi
    if ((attempt == 60)); then
        mysql_log >&2
        exit 1
    fi
    sleep 1
done

assert_query() {
    local expected="$1" sql="$2" actual
    actual="$(mysql_test "$database" -e "$sql")"
    if [[ "$actual" != "$expected" ]]; then
        printf 'Query failed: %s\nExpected: %s\nActual: %s\n' "$sql" "$expected" "$actual" >&2
        exit 1
    fi
}

assert_rejected() {
    local expected_error="$1" sql="$2" output
    if output="$(mysql_test "$database" -e "$sql" 2>&1)" ||
        [[ "$output" != *"$expected_error"* ]]; then
        printf 'Expected %s to reject: %s\nMySQL output: %s\n' "$expected_error" "$sql" "$output" >&2
        exit 1
    fi
}

printf 'MySQL %s\n' "$(mysql_test -e 'SELECT VERSION()')"
mysql_test -e "CREATE DATABASE $database"
mysql_test "$database" < "$script_dir/digitalwallet_p1.sql"
mysql_test "$database" <<'SQL'
INSERT INTO users (id, username, password_hash, full_name, email) VALUES
    (1, 'anna', 'fixture', 'Anna', 'anna@example.test'),
    (2, 'bao', 'fixture', 'Bao', 'bao@example.test'),
    (3, 'chi', 'fixture', 'Chi', 'chi@example.test');
INSERT INTO wallets (id, user_id, wallet_number, balance, status, version, created_at, updated_at) VALUES
    (10, 1, '100000000010', 125000, 'ACTIVE', 7, '2026-01-01 00:00:00.123', '2026-01-02 00:00:00.456'),
    (20, 2, '100000000020', 240000, 'FROZEN', 2, '2026-02-01 00:00:00.123', '2026-02-02 00:00:00.456');
INSERT INTO linked_bank_accounts (id, wallet_id, bank_code, bank_name, account_number_masked, holder_name)
    VALUES (100, 10, 'VCB', 'Vietcombank', '******6789', 'Anna');
INSERT INTO transactions (id, reference_code, type, target_wallet_id, linked_bank_account_id, amount)
    VALUES (200, 'migration-fixture', 'TOPUP', 10, 100, 125000);
SQL

wallet_snapshot='SELECT id, user_id, wallet_number, balance, status, version, created_at, updated_at FROM wallets ORDER BY id'
bank_snapshot='SELECT * FROM linked_bank_accounts ORDER BY id'
transaction_snapshot='SELECT * FROM transactions ORDER BY id'
old_wallets="$(mysql_test "$database" -e "$wallet_snapshot")"
old_banks="$(mysql_test "$database" -e "$bank_snapshot")"
old_transactions="$(mysql_test "$database" -e "$transaction_snapshot")"

mysql_test "$database" < "$script_dir/digitalwallet_multiwallet.sql"

assert_query "$old_wallets" "$wallet_snapshot"
assert_query "$old_banks" "$bank_snapshot"
assert_query "$old_transactions" "$transaction_snapshot"
assert_query $'10\tVND\t1\n20\tVND\t1' 'SELECT id, currency, is_default FROM wallets ORDER BY id'

mysql_test "$database" -e "
    INSERT INTO wallets (user_id, wallet_number, currency, is_default)
        VALUES (1, '100000000011', 'USD', 0);
    INSERT INTO wallets (user_id, wallet_number) VALUES (3, '100000000030');
"
assert_query $'VND\t1\t125000\nUSD\t0\t0' 'SELECT currency, is_default, balance FROM wallets WHERE user_id = 1 ORDER BY is_default DESC'
assert_query $'VND\t1\t0' 'SELECT currency, is_default, balance FROM wallets WHERE user_id = 3'

insert_wallet='INSERT INTO wallets (user_id, wallet_number, currency, is_default) VALUES'
assert_rejected 'ERROR 1062' "$insert_wallet (1, '100000000012', 'VND', 1)"
assert_rejected 'uq_wallets_user_currency' "$insert_wallet (1, '100000000012', 'USD', 0)"
assert_rejected 'uq_wallets_number' "$insert_wallet (2, '100000000011', 'USD', 0)"
assert_rejected 'ERROR 3819' "$insert_wallet (2, '100000000022', 'EUR', 0)"
assert_rejected 'ERROR 3819' "$insert_wallet (2, '100000000022', 'usd', 0)"
assert_rejected 'chk_wallets_default_currency' "$insert_wallet (2, '100000000022', 'USD', 1)"
assert_rejected 'chk_wallets_default_currency' "$insert_wallet (2, '100000000022', 'VND', 0)"
assert_rejected 'fk_wallets_user' "$insert_wallet (999, '100000000999', 'USD', 0)"

printf 'PASS: legacy data, defaults, ownership foreign key and Multi-Wallet constraints\n'
