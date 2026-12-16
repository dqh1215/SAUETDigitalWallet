#!/bin/sh
# Build two databases in the test MySQL container (port 3307) and seed the same data:
#   bench_p1 = migrations 1-3 (Phase 1 history indexes)
#   bench_p2 = migrations 1-4 (Phase 2 history indexes)
# Usage: sh history_setup.sh history_seed.sql
SEED=$(cd "$(dirname "$1")" && pwd)/$(basename "$1")
M="docker exec -i ${MYSQL_CONTAINER:-dw-p3-test-mysql} mysql -uroot"
cd "$(git rev-parse --show-toplevel)/digitalwallet-database" || exit 1
for db in bench_p1 bench_p2; do echo "DROP DATABASE IF EXISTS $db; CREATE DATABASE $db;" | $M; done
for f in digitalwallet_p1.sql digitalwallet_multiwallet.sql digitalwallet_p2_idempotency.sql; do $M bench_p1 < $f; $M bench_p2 < $f; done
$M bench_p2 < digitalwallet_p3_history_index.sql
for db in bench_p1 bench_p2; do
  $M $db < "$SEED" >/dev/null
  echo "$db: $(echo 'SELECT COUNT(*), SUM(source_wallet_id = 1 OR target_wallet_id = 1) FROM transactions' | $M -N $db) (all rows, wallet 1 rows)"
done
