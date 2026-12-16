#!/bin/sh
# Compare the Phase 1 history query with the Phase 2 keyset query.
# Uses EXPLAIN ANALYZE (server-side time, no client/network noise); median of 7 runs after 2 warm-ups.
# Prerequisite: sh history_setup.sh history_seed.sql
M="docker exec -i ${MYSQL_CONTAINER:-dw-p3-test-mysql} mysql -uroot -N"
OLD="SELECT * FROM transactions WHERE source_wallet_id = 1 OR target_wallet_id = 1 ORDER BY created_at DESC"
# $3 = cursor predicate: "row" = (created_at, id) < (x, y)   [first Phase 2 version]
#                         "range" = created_at < x OR (created_at = x AND id < y)   [current]
newq() {
  if [ "$3" = row ]; then c="(created_at, id) < ($1, $2)"; else c="(created_at < $1 OR (created_at = $1 AND id < $2))"; fi
  echo "SELECT * FROM ((SELECT * FROM transactions WHERE source_wallet_id = 1 AND $c ORDER BY created_at DESC, id DESC LIMIT 21) UNION ALL (SELECT * FROM transactions WHERE target_wallet_id = 1 AND $c ORDER BY created_at DESC, id DESC LIMIT 21)) p ORDER BY created_at DESC, id DESC LIMIT 21"
}
TOP="'9999-12-31 23:59:59.999'"; MAXID=9223372036854775807
MID="'2026-01-01 02:46:40'"   # cursor ~10,000 rows into the wallet's 20,000-row history

# top-level "actual time=a..b" -> b (ms)
ms() { echo "EXPLAIN ANALYZE $2" | $M $1 2>/dev/null | grep -o 'actual time=[0-9.]*\.\.[0-9.]*' | head -1 | sed 's/.*\.\.//'; }
median() { sort -n | awk '{a[NR]=$1} END{print a[int((NR+1)/2)]}'; }
run() { ms $1 "$2" >/dev/null; ms $1 "$2" >/dev/null; i=0; while [ $i -lt 7 ]; do ms $1 "$2"; i=$((i+1)); done | median; }

echo "case|schema|rows_returned|median_ms"
echo "P1: full history, OR filter|p1 indexes|$(echo "$OLD" | $M bench_p1 2>/dev/null | wc -l)|$(run bench_p1 "$OLD")"
echo "P2: first page|p1 indexes|21|$(run bench_p1 "$(newq "$TOP" $MAXID range)")"
echo "P2: first page|p2 indexes|21|$(run bench_p2 "$(newq "$TOP" $MAXID range)")"
echo "P2: page at row ~10,000, row-constructor cursor|p2 indexes|21|$(run bench_p2 "$(newq "$MID" $MAXID row)")"
echo "P2: page at row ~10,000, range cursor|p2 indexes|21|$(run bench_p2 "$(newq "$MID" $MAXID range)")"
