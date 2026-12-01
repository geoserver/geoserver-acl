#!/usr/bin/env bash
# (c) 2026 Open Source Geospatial Foundation - all rights reserved
# This code is licensed under the GPL 2.0 license, available at the root
# application directory.

# Runs the REST benchmark scenarios against one image of the ACL service, with database, GC and container
# measures. Results go to $SESSION_DIR/<label>/run-<RUN_INDEX>/<size>/.
#
#   TAG               image tag of geoservercloud/geoserver-acl (required)
#   LABEL             name of the results (default: TAG)
#   SIZE              small (default) or large
#   SCENARIOS         default "cold warm churn churn2 encoding"; also scaleout
#   RATE              requests per second; default RATE_FRACTION (0.8) times the knee of the size in RATES_FILE
#   RATES_FILE        knees of the sizes (default benchmarks/k6/rates.json)
#   DB_LATENCY_MS     latency added to the database responses (default 1)
#   DB_BANDWIDTH_KBPS bandwidth limit of the database responses (default none)
#   ACL_MEMORY, ACL_CPUS, PG_POOL_MAX   limits of the ACL instances (default 2G, 4.0, 50)
#   CPUSET            1 pins the containers to their cores (default 0)
#   ACL_CPUSET        the CPUs of acl when CPUSET=1 (default 0-3)
#   JFR               1 records acl with Java Flight Recorder (default 1)
#   SESSION_DIR, RUN_INDEX              where the results go (default a new session, run 1)
#   DURATION, WARMUP, VUS, CHURN_INTERVAL, SEED, ZIPF_S   passed to k6
#   HOST_CHECK        0 skips the check that the host is idle

set -euo pipefail

here="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
repo_root="$(cd "$here/../.." && pwd)"
# shellcheck source=SCRIPTDIR/lib/common.sh
source "$here/lib/common.sh"
# shellcheck source=SCRIPTDIR/lib/host.sh
source "$here/lib/host.sh"
# shellcheck source=SCRIPTDIR/lib/stack.sh
source "$here/lib/stack.sh"
# shellcheck source=SCRIPTDIR/lib/measures.sh
source "$here/lib/measures.sh"

K6_IMAGE=grafana/k6:2.3.0
RATE_SCENARIOS="warm churn churn2 scaleout"
JFR_OPTIONS="-XX:StartFlightRecording=filename=/jfr/acl.jfr,settings=profile,dumponexit=true"

TAG=${TAG:?TAG is required}
LABEL=${LABEL:-$TAG}
SIZE=${SIZE:-small}
SCENARIOS=${SCENARIOS:-cold warm churn churn2 encoding}
RATE_FRACTION=${RATE_FRACTION:-0.8}
RATES_FILE=${RATES_FILE:-benchmarks/k6/rates.json}
DB_LATENCY_MS=${DB_LATENCY_MS:-1}
DB_BANDWIDTH_KBPS=${DB_BANDWIDTH_KBPS:-}
CPUSET=${CPUSET:-0}
JFR=${JFR:-1}
SESSION_DIR=${SESSION_DIR:-benchmarks/target/sessions/$(date +%Y%m%dT%H%M%S)}
RUN_INDEX=${RUN_INDEX:-1}
export ACL_MEMORY=${ACL_MEMORY:-2G}
export ACL_CPUS=${ACL_CPUS:-4.0}
export PG_POOL_MAX=${PG_POOL_MAX:-50}
export ACL_CPUSET=${ACL_CPUSET:-0-3}

main() {
  cd "$repo_root"
  check_host_idle
  require_java25
  RATE="$(resolve_rate)"
  prepare_run_dir
  IMAGE_DIGEST="$(acl_image_id "$TAG")"
  trap finish EXIT
  stack_up
  set_toxics
  verify_toxics
  export_meta_facts
  write_meta
  run_k6 seed
  for scenario in $SCENARIOS; do
    run_scenario "$scenario"
  done
  echo "results: $RUN_DIR"
}

finish() {
  stats_sampler_stop
  stack_down
}

resolve_rate() {
  if [[ -n "${RATE:-}" ]]; then
    echo "$RATE"
    return
  fi
  if ! needs_rate; then
    return
  fi
  if [[ ! -f "$RATES_FILE" ]]; then
    fail "RATE is required: $RATES_FILE does not exist yet"
  fi
  python3 -c 'import json, sys; print(round(json.load(open(sys.argv[1]))[sys.argv[2]]["knee"] * float(sys.argv[3])))' \
    "$RATES_FILE" "$SIZE" "$RATE_FRACTION"
}

needs_rate() {
  local scenario
  for scenario in $SCENARIOS; do
    if is_rate_scenario "$scenario"; then
      return 0
    fi
  done
  return 1
}

is_rate_scenario() {
  [[ " $RATE_SCENARIOS " == *" $1 "* ]]
}

prepare_run_dir() {
  RUN_DIR="$SESSION_DIR/$LABEL/run-$RUN_INDEX/$SIZE"
  mkdir -p "$RUN_DIR/jfr"
  # k6 and the JVM write here with their own users.
  chmod 777 "$RUN_DIR" "$RUN_DIR/jfr"
  RESULTS_DIR="$(cd "$RUN_DIR" && pwd)"
  export RESULTS_DIR TAG
  if [[ "$JFR" == 1 ]]; then
    export ACL_JAVA_OPTS="${ACL_JAVA_OPTS:-} $JFR_OPTIONS"
  fi
}

write_meta() {
  python3 -c "$META_PY" > "$RUN_DIR/meta.json"
}

META_PY='
import json, os
env = os.environ
print(json.dumps({
    "label": env["LABEL"], "tag": env["TAG"], "imageDigest": env["IMAGE_DIGEST"], "commit": env["COMMIT"],
    "size": env["SIZE"], "scenarios": env["SCENARIOS"].split(), "rate": int(env["RATE"]) if env["RATE"] else None,
    "dbLatencyMs": int(env["DB_LATENCY_MS"]),
    "dbBandwidthKbps": int(env["DB_BANDWIDTH_KBPS"]) if env["DB_BANDWIDTH_KBPS"] else None,
    "aclMemory": env["ACL_MEMORY"], "aclCpus": env["ACL_CPUS"], "pgPoolMax": int(env["PG_POOL_MAX"]),
    "cpuset": env["CPUSET"] == "1", "aclCpuset": env["ACL_CPUSET"] if env["CPUSET"] == "1" else None,
    "jfr": env["JFR"] == "1",
    "hostCheck": env.get("HOST_CHECK", "1") != "0" and env.get("CI") != "true",
    "k6": {name: env[name] for name in ("DURATION", "WARMUP", "VUS", "CHURN_INTERVAL", "SEED", "ZIPF_S") if env.get(name)},
    "k6Version": env["K6_VERSION"], "javaBuild": env["JAVA_BUILD"], "host": json.loads(env["HOST_FACTS"]),
    "startedAt": env["STARTED_AT"],
}, indent=2))
'

export_meta_facts() {
  COMMIT="$(git rev-parse HEAD)"
  K6_VERSION="$(docker run --rm "$K6_IMAGE" version | head -1)"
  JAVA_BUILD="$(java_build)"
  HOST_FACTS="$(host_facts)"
  STARTED_AT="$(date -u +%Y-%m-%dT%H:%M:%SZ)"
  export LABEL SIZE SCENARIOS RATE DB_LATENCY_MS DB_BANDWIDTH_KBPS CPUSET JFR IMAGE_DIGEST
  export COMMIT K6_VERSION JAVA_BUILD HOST_FACTS STARTED_AT
}

run_scenario() {
  local scenario="$1"
  if [[ "$scenario" == encoding ]]; then
    measure encoding-json encoding FORMAT=json
    measure encoding-smile encoding FORMAT=smile
  else
    measure "$scenario" "$scenario"
  fi
}

# Runs one k6 scenario between database and container measures. name is the scenario, plus the format for
# the encoding scenario. A fixed-rate scenario first runs its warm-up, outside the measures.
measure() {
  local name="$1" scenario="$2"
  shift 2
  verify_toxics
  if is_rate_scenario "$scenario"; then
    run_k6 "$scenario" PHASE=warmup "$@"
  fi
  db_reset
  stats_sampler_start "$RUN_DIR/stats-$name.json"
  local start end
  start="$(epoch_ms)"
  run_k6 "$scenario" "$@"
  end="$(epoch_ms)"
  stats_sampler_stop
  db_snapshot "$RUN_DIR/db-$name.json"
  printf '{"start": %s, "end": %s}\n' "$start" "$end" > "$RUN_DIR/window-$name.json"
}

run_k6() {
  local scenario="$1"
  shift
  local args=(-e "SCENARIO=$scenario" -e "SIZE=$SIZE")
  local extra name
  for extra in "$@"; do
    args+=(-e "$extra")
  done
  for name in RATE DURATION WARMUP VUS CHURN_INTERVAL SEED ZIPF_S; do
    if [[ -n "${!name:-}" ]]; then
      args+=(-e "$name=${!name}")
    fi
  done
  k6_run bench.ts "${args[@]}"
}

main "$@"
