# shellcheck shell=bash
# (c) 2026 Open Source Geospatial Foundation - all rights reserved
# This code is licensed under the GPL 2.0 license, available at the root
# application directory.

# Measures around each scenario: database statements and bytes sent by PostgreSQL, and container stats.

DB_TX_START=0
STATS_PID=
STATS_RAW=

db_psql() {
  compose exec -T acldb psql -U acl -d acl -v ON_ERROR_STOP=1 -At "$@"
}

db_reset() {
  db_psql -q -c 'create extension if not exists pg_stat_statements' -c 'select pg_stat_statements_reset()' >/dev/null
  DB_TX_START="$(db_tx_bytes)"
}

db_tx_bytes() {
  compose exec -T acldb cat /sys/class/net/eth0/statistics/tx_bytes | tr -d '\r'
}

db_snapshot() {
  local target="$1" tx_end
  tx_end="$(db_tx_bytes)"
  db_psql -c "$STATEMENTS_QUERY" | python3 -c "$SNAPSHOT_PY" "$(( tx_end - DB_TX_START ))" > "$target"
}

STATEMENTS_QUERY="select coalesce(json_agg(s order by s.\"totalExecTimeMs\" desc), '[]')
from (select query, calls, total_exec_time as \"totalExecTimeMs\", rows
      from pg_stat_statements
      where dbid = (select oid from pg_database where datname = current_database())
        and query not like '%pg_stat_statements%') s"

SNAPSHOT_PY='
import json, sys
statements = json.load(sys.stdin)
print(json.dumps({
    "statements": statements,
    "calls": sum(statement["calls"] for statement in statements),
    "totalExecTimeMs": sum(statement["totalExecTimeMs"] for statement in statements),
    "txBytes": int(sys.argv[1]),
}, indent=2))
'

# docker stats takes about a second per sample: the loop needs no sleep. The loop ends after its current
# sample when the stop file appears.
stats_sampler_start() {
  STATS_RAW="$1.jsonl"
  : > "$STATS_RAW"
  rm -f "$STATS_RAW.stop"
  (
    while [[ ! -f "$STATS_RAW.stop" ]]; do
      sample_stats >> "$STATS_RAW"
    done
  ) &
  STATS_PID=$!
}

sample_stats() {
  local now containers
  now="$(epoch_ms)"
  containers="$(docker ps --format '{{.Names}}' | grep -E "^$STACK_PROJECT-(acl-1|acl2-1|acldb-1|toxiproxy-1|k6)\$" || true)"
  if [[ -z "$containers" ]]; then
    sleep 1
    return
  fi
  # shellcheck disable=SC2086
  docker stats --no-stream \
    --format "{\"ts\":$now,\"name\":\"{{.Name}}\",\"cpu\":\"{{.CPUPerc}}\",\"mem\":\"{{.MemUsage}}\",\"net\":\"{{.NetIO}}\"}" \
    $containers 2>/dev/null || true
}

stats_sampler_stop() {
  if [[ -z "$STATS_PID" ]]; then
    return
  fi
  touch "$STATS_RAW.stop"
  wait "$STATS_PID" 2>/dev/null || true
  STATS_PID=
  rm -f "$STATS_RAW.stop"
  python3 -c "$SAMPLES_PY" "$STATS_RAW" > "${STATS_RAW%.jsonl}"
  rm -f "$STATS_RAW"
}

# A failed sample can leave a partial line: it is dropped.
SAMPLES_PY='
import json, sys
samples = []
for line in open(sys.argv[1]):
    try:
        samples.append(json.loads(line))
    except ValueError:
        pass
print(json.dumps(samples, indent=1))
'
