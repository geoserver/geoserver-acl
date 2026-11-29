# shellcheck shell=bash
# (c) 2026 Open Source Geospatial Foundation - all rights reserved
# This code is licensed under the GPL 2.0 license, available at the root
# application directory.

# The compose stack of the benchmarks: two ACL instances, RabbitMQ, and PostgreSQL behind Toxiproxy.
# Run from the root of the repository. CPUSET=1 pins the containers to their cores.

STACK_PROJECT=aclbench
TOXIPROXY_API=${TOXIPROXY_API:-http://localhost:8474}

compose() {
  local files=(-f compose/compose.yml -f compose/acl2.yml -f compose/toxiproxy.yml -f benchmarks/compose/benchmark.yml)
  if [[ "${CPUSET:-0}" == 1 ]]; then
    files+=(-f benchmarks/compose/cpuset.yml)
  fi
  docker compose -p "$STACK_PROJECT" "${files[@]}" "$@"
}

# Runs a script of benchmarks/k6 in the k6 container of the stack.
k6_run() {
  local script="$1"
  shift
  compose run --rm --name "$STACK_PROJECT-k6" k6 run -q "$@" "/scripts/$script"
}

# The id of the image of the ACL service with this tag, pulled when missing. A retagged or rebuilt image must
# not hide behind the same tag: the id goes with the results.
acl_image_id() {
  local image="geoservercloud/geoserver-acl:$1"
  if ! docker image inspect "$image" >/dev/null 2>&1; then
    docker pull -q "$image" >/dev/null
  fi
  docker image inspect --format '{{.Id}}' "$image"
}

stack_up() {
  compose up -d --wait acldb rabbitmq toxiproxy acl acl2
}

# Stopping first makes the JVM of acl write its flight recording.
stack_down() {
  compose stop -t 60 || true
  compose down -v --remove-orphans || true
}

# Toxics live in the memory of Toxiproxy: a restart loses them.
set_toxics() {
  if (( DB_LATENCY_MS > 0 )); then
    add_toxic latency "{\"latency\":$DB_LATENCY_MS,\"jitter\":0}"
  fi
  if [[ -n "${DB_BANDWIDTH_KBPS:-}" ]]; then
    add_toxic bandwidth "{\"rate\":$DB_BANDWIDTH_KBPS}"
  fi
}

add_toxic() {
  local name="$1" attributes="$2"
  curl -fsS -XPOST "$TOXIPROXY_API/proxies/acldb/toxics" \
    -d "{\"name\":\"$name\",\"type\":\"$name\",\"stream\":\"downstream\",\"attributes\":$attributes}" >/dev/null
}

# A run with lost toxics would measure a database on localhost.
verify_toxics() {
  curl -fsS "$TOXIPROXY_API/proxies/acldb/toxics" |
    python3 -c "$CHECK_TOXICS_PY" "$DB_LATENCY_MS" "${DB_BANDWIDTH_KBPS:-}" ||
    fail "the toxics of Toxiproxy do not match the run"
  verify_round_trip
}

CHECK_TOXICS_PY='
import json, sys
toxics = {toxic["name"]: toxic for toxic in json.load(sys.stdin)}
latency_ms, bandwidth = int(sys.argv[1]), sys.argv[2]
problems = []
if latency_ms > 0 and toxics.get("latency", {}).get("attributes", {}).get("latency") != latency_ms:
    problems.append(f"the latency toxic of {latency_ms} ms is missing")
if bandwidth and toxics.get("bandwidth", {}).get("attributes", {}).get("rate") != int(bandwidth):
    problems.append(f"the bandwidth toxic of {bandwidth} KB/s is missing")
if latency_ms == 0 and "latency" in toxics:
    problems.append("a latency toxic is set for a run without latency")
for problem in problems:
    print(f"error: {problem} (did Toxiproxy restart?)", file=sys.stderr)
sys.exit(1 if problems else 0)
'

verify_round_trip() {
  local fastest
  fastest="$(compose exec -T -e PGPASSWORD=acls3cr3t acldb \
    psql -U acl -d acl -h toxiproxy -c '\timing on' -c 'select 1' -c 'select 1' -c 'select 1' |
    sed -n 's/^Time: \([0-9.]*\) ms.*/\1/p' | sort -n | head -1)"
  if [[ -z "$fastest" ]]; then
    fail "could not measure the round trip to the database through Toxiproxy"
  fi
  if awk -v fastest="$fastest" -v min="$DB_LATENCY_MS" 'BEGIN { exit !(fastest < min) }'; then
    fail "the round trip to the database takes $fastest ms, less than the $DB_LATENCY_MS ms of the run"
  fi
  echo "database round trip through Toxiproxy: $fastest ms" >&2
}
