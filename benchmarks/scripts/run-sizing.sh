#!/usr/bin/env bash
# (c) 2026 Open Source Geospatial Foundation - all rights reserved
# This code is licensed under the GPL 2.0 license, available at the root
# application directory.

# Measures the large size for each pod size: the knee of each profile, then the scenarios at a fraction of that
# knee. A rate calibrated for another pod size would underload a larger pod and overload a smaller one. Writes
# sizing.md with the knees and the scenarios of the profiles: the input of the sizing recommendation.
#
#   TAG                   image tag (required)
#   SIZING_PROFILES       CPUs:memory of the ACL instances, default "4:4G 8:4G 8:16G"
#   SIZING_DB_LATENCIES   milliseconds, default "1"
#   PG_POOL_SIZES         default "50"
#   SCENARIOS             default "cold warm churn"
#   RUNS                  runs of the scenarios for each profile, default 3
#   SIZE                  default large; small makes a quick trial
#   CPUSET                1 pins the containers, and gives acl both hardware threads of its cores, as the CPUs of a pod
#   SESSION_DIR           default benchmarks/target/sessions/<timestamp>-sizing
#
# The variables of run-rest.sh and calibrate.sh apply to each run. When the calibration or a run of a profile
# fails, sizing.md shows the profile without numbers, and the next profile runs.

set -euo pipefail

here="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
repo_root="$(cd "$here/../.." && pwd)"
# shellcheck source=SCRIPTDIR/lib/common.sh
source "$here/lib/common.sh"
# shellcheck source=SCRIPTDIR/lib/host.sh
source "$here/lib/host.sh"

export TAG=${TAG:?TAG is required}
SIZING_PROFILES=${SIZING_PROFILES:-4:4G 8:4G 8:16G}
SIZING_DB_LATENCIES=${SIZING_DB_LATENCIES:-1}
PG_POOL_SIZES=${PG_POOL_SIZES:-50}
export SCENARIOS=${SCENARIOS:-cold warm churn}
RUNS=${RUNS:-3}
SIZE=${SIZE:-large}
export CPUSET=${CPUSET:-0}
export SESSION_DIR=${SESSION_DIR:-benchmarks/target/sessions/$(date +%Y%m%dT%H%M%S)-sizing}

main() {
  cd "$repo_root"
  require_java25
  local index=0 profile latency pool
  for profile in $SIZING_PROFILES; do
    for latency in $SIZING_DB_LATENCIES; do
      for pool in $PG_POOL_SIZES; do
        index=$(( index + 1 ))
        run_profile "$index" "${profile%%:*}" "${profile#*:}" "$latency" "$pool"
      done
    done
  done
  python3 "$here/sizing.py" "$SESSION_DIR" > "$SESSION_DIR/sizing.md"
  echo "sizing results: $SESSION_DIR/sizing.md"
}

run_profile() {
  local index="$1" cpus="$2" memory="$3" latency="$4" pool="$5"
  local label="sizing-cpu$cpus-mem$memory-db${latency}ms-pool$pool"
  local profile_dir="$SESSION_DIR/$label"
  mkdir -p "$profile_dir"
  write_profile "$profile_dir/profile.json" "$index" "$SIZE" "$cpus" "$memory" "$latency" "$pool"
  export ACL_CPUS="$cpus" ACL_MEMORY="$memory" DB_LATENCY_MS="$latency" PG_POOL_MAX="$pool"
  ACL_CPUSET="$(acl_cpuset "$cpus")"
  export ACL_CPUSET
  if ! SIZES="$SIZE" SESSION_DIR="$profile_dir" "$here/calibrate.sh"; then
    # calibrate.sh starts from a copy of benchmarks/k6/rates.json: its knees are not the knees of this profile.
    rm -f "$profile_dir/rates.json"
    echo "warning: the calibration of $label failed, its runs are skipped" >&2
    return
  fi
  local run
  for (( run = 1; run <= RUNS; run++ )); do
    if ! LABEL="$label" RUN_INDEX="$run" RATES_FILE="$profile_dir/rates.json" SIZE="$SIZE" "$here/run-rest.sh"; then
      echo "warning: run $run of $label failed, its next runs are skipped" >&2
      return
    fi
    python3 "$here/summarize.py" "$profile_dir/run-$run/$SIZE" || echo "warning: no summary for run $run of $label" >&2
  done
}

write_profile() {
  local target="$1"
  shift
  python3 -c 'import json, sys
index, size, cpus, memory, latency, pool = sys.argv[1:]
print(json.dumps({"index": int(index), "size": size, "cpus": cpus, "memory": memory,
                  "dbLatencyMs": int(latency), "pgPoolMax": int(pool)}))' "$@" > "$target"
}

# Without pinning, the CPU limit alone applies.
acl_cpuset() {
  if [[ "$CPUSET" == 1 ]]; then
    python3 "$here/cpuset.py" "$1"
  fi
}

main "$@"
