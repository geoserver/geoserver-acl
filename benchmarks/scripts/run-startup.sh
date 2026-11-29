#!/usr/bin/env bash
# (c) 2026 Open Source Geospatial Foundation - all rights reserved
# This code is licensed under the GPL 2.0 license, available at the root
# application directory.

# Measures cold starts of acl for each AOT mode of an image: the time to healthy, Spring's start time, the
# latency of the first authorization request, and the container memory after it. The database holds the
# small deployment and sits behind Toxiproxy at the latency of the main set: Flyway and the connection pool
# start against a database reached over a network.
#
#   TAG             image tag of geoservercloud/geoserver-acl (required)
#   LABEL           name of the results (default: TAG)
#   AOT_MODES       default "off auto"
#   RUNS            starts per mode (default 5)
#   DB_LATENCY_MS   latency added to the database responses (default 1)
#   CPUSET          1 pins the containers to their cores (default 0)
#   SESSION_DIR     default benchmarks/target/sessions/<timestamp>
#   HOST_CHECK      0 skips the check that the host is idle
#
# Results go to $SESSION_DIR/startup/<label>/: startup.jsonl, one line per start, and startup.md.

set -euo pipefail

here="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
repo_root="$(cd "$here/../.." && pwd)"
# shellcheck source=SCRIPTDIR/lib/common.sh
source "$here/lib/common.sh"
# shellcheck source=SCRIPTDIR/lib/host.sh
source "$here/lib/host.sh"
# shellcheck source=SCRIPTDIR/lib/stack.sh
source "$here/lib/stack.sh"

HEALTH_URL=http://localhost:8181/actuator/health
ACCESS_URL=http://localhost:8180/acl/api/authorization/resources
FIRST_REQUEST='{"user":"u0001","roles":["ROLE_R01"],"sourceAddress":"10.0.0.1","service":"WMS","request":"GetMap","workspace":"ws01","layer":"l1"}'
HEALTH_TIMEOUT_MS=180000

export TAG=${TAG:?TAG is required}
LABEL=${LABEL:-$TAG}
AOT_MODES=${AOT_MODES:-off auto}
RUNS=${RUNS:-5}
DB_LATENCY_MS=${DB_LATENCY_MS:-1}
DB_BANDWIDTH_KBPS=
CPUSET=${CPUSET:-0}
SESSION_DIR=${SESSION_DIR:-benchmarks/target/sessions/$(date +%Y%m%dT%H%M%S)}
export ACL_MEMORY=${ACL_MEMORY:-2G}
export ACL_CPUS=${ACL_CPUS:-4.0}
export PG_POOL_MAX=${PG_POOL_MAX:-50}

main() {
  cd "$repo_root"
  check_host_idle
  local out_dir="$SESSION_DIR/startup/$LABEL"
  mkdir -p "$out_dir/jfr"
  chmod 777 "$out_dir" "$out_dir/jfr"
  RESULTS_DIR="$(cd "$out_dir" && pwd)"
  export RESULTS_DIR
  write_meta "$out_dir/meta.json"
  trap stack_down EXIT
  compose up -d --wait acldb rabbitmq toxiproxy
  set_toxics
  verify_toxics
  seed_database
  : > "$out_dir/startup.jsonl"
  local mode run
  for mode in $AOT_MODES; do
    for (( run = 1; run <= RUNS; run++ )); do
      measure_start "$mode" "$run" >> "$out_dir/startup.jsonl"
    done
  done
  python3 "$here/startup_stats.py" table "$out_dir/startup.jsonl" | tee "$out_dir/startup.md"
}

write_meta() {
  python3 -c 'import json, sys; print(json.dumps(dict(zip(sys.argv[1::2], sys.argv[2::2])), indent=2))' \
    label "$LABEL" tag "$TAG" imageDigest "$(acl_image_id "$TAG")" commit "$(git rev-parse HEAD)" \
    dbLatencyMs "$DB_LATENCY_MS" aclMemory "$ACL_MEMORY" aclCpus "$ACL_CPUS" \
    host "$(host_facts)" startedAt "$(date -u +%Y-%m-%dT%H:%M:%SZ)" > "$1"
}

seed_database() {
  compose up -d --wait acl
  k6_run bench.ts -e SCENARIO=seed -e SIZE=small
  remove_acl
}

# Prints the JSON line of one cold start.
measure_start() {
  local mode="$1" run="$2"
  local start healthy_ms first_request_ms memory
  echo "start $run of AOT mode $mode" >&2
  start="$(epoch_ms)"
  ACL_AOT_MODE="$mode" compose up -d --no-deps acl 2>/dev/null
  wait_until_healthy "$start"
  healthy_ms=$(( $(epoch_ms) - start ))
  first_request_ms="$(first_request_ms)"
  memory="$(docker stats --no-stream --format '{{.MemUsage}}' "$STACK_PROJECT-acl-1")"
  compose logs --no-log-prefix acl 2>/dev/null |
    python3 "$here/startup_stats.py" line --mode "$mode" --run "$run" --healthy-ms "$healthy_ms" \
      --first-request-ms "$first_request_ms" --mem "$memory"
  remove_acl
}

wait_until_healthy() {
  local start="$1"
  until curl -fs -o /dev/null "$HEALTH_URL"; do
    if (( $(epoch_ms) - start > HEALTH_TIMEOUT_MS )); then
      fail "acl did not get healthy in $(( HEALTH_TIMEOUT_MS / 1000 )) s"
    fi
    sleep 0.1
  done
}

first_request_ms() {
  local result
  result="$(curl -s -o /dev/null --compressed -w '%{http_code} %{time_total}' -u geoserver:s3cr3t \
    -H 'Content-Type: application/json' -H 'Accept: application/json' -d "$FIRST_REQUEST" "$ACCESS_URL")"
  if [[ "$result" != "200 "* ]]; then
    fail "the first authorization request failed: HTTP ${result%% *}"
  fi
  awk -v seconds="${result#* }" 'BEGIN { printf "%.1f", seconds * 1000 }'
}

# Quiet: measure_start prints its JSON line on stdout.
remove_acl() {
  compose stop -t 30 acl >/dev/null 2>&1
  compose rm -f acl >/dev/null 2>&1
}

main "$@"
