#!/usr/bin/env bash
# (c) 2026 Open Source Geospatial Foundation - all rights reserved
# This code is licensed under the GPL 2.0 license, available at the root
# application directory.

# Finds the knee of the REST benchmark for each size: the highest rate sustained by the service on this host.
# The fixed-rate scenarios run at a fraction of it. Writes $SESSION_DIR/rates.json, which is
# benchmarks/k6/rates.json updated with the new knees: copy it there and commit it.
#
#   TAG           image tag to calibrate on (default 3.0.5)
#   SIZES         default "small large"
#   STAGES        stages of the ramp (default 20)
#   CPUSET        1 pins the containers to their cores (default 0)
#   ACL_MEMORY, ACL_CPUS, ACL_CPUSET, PG_POOL_MAX   limits of the ACL instances, as in run-rest.sh
#   DB_LATENCY_MS latency added to the database responses (default 1, as the main set)
#   SESSION_DIR   default benchmarks/target/sessions/<timestamp>-calibrate
#   HOST_CHECK    0 skips the check that the host is idle

set -euo pipefail

here="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
repo_root="$(cd "$here/../.." && pwd)"
# shellcheck source=SCRIPTDIR/lib/common.sh
source "$here/lib/common.sh"
# shellcheck source=SCRIPTDIR/lib/host.sh
source "$here/lib/host.sh"
# shellcheck source=SCRIPTDIR/lib/stack.sh
source "$here/lib/stack.sh"

export TAG=${TAG:-3.0.5}
SIZES=${SIZES:-small large}
STAGES=${STAGES:-20}
CPUSET=${CPUSET:-0}
DB_LATENCY_MS=${DB_LATENCY_MS:-1}
DB_BANDWIDTH_KBPS=
SESSION_DIR=${SESSION_DIR:-benchmarks/target/sessions/$(date +%Y%m%dT%H%M%S)-calibrate}
export ACL_MEMORY=${ACL_MEMORY:-2G}
export ACL_CPUS=${ACL_CPUS:-4.0}
export PG_POOL_MAX=${PG_POOL_MAX:-50}
export ACL_CPUSET=${ACL_CPUSET:-0-3}

main() {
  cd "$repo_root"
  mkdir -p "$SESSION_DIR"
  RATES="$SESSION_DIR/rates.json"
  if [[ -f benchmarks/k6/rates.json ]]; then
    cp benchmarks/k6/rates.json "$RATES"
  fi
  IMAGE_ID="$(acl_image_id "$TAG")"
  trap stack_down EXIT
  local size
  for size in $SIZES; do
    calibrate_size "$size"
  done
  echo "rates: $RATES"
}

calibrate_size() {
  local size="$1"
  local run_dir="$SESSION_DIR/calibrate/$size"
  check_host_idle
  mkdir -p "$run_dir/jfr"
  chmod 777 "$run_dir" "$run_dir/jfr"
  RESULTS_DIR="$(cd "$run_dir" && pwd)"
  export RESULTS_DIR
  stack_up
  set_toxics
  verify_toxics
  k6_run bench.ts -e SCENARIO=seed -e "SIZE=$size"
  k6_run calibrate.ts -e "SIZE=$size" -e "STAGES=$STAGES" --out json=/results/calibrate.json.gz
  verify_toxics
  python3 "$here/calibrate.py" "$run_dir/calibrate.json.gz" --stages "$STAGES" --size "$size" --tag "$TAG" \
    --image "$IMAGE_ID" --rates "$RATES" --output "$RATES" --stages-output "$run_dir/stages.json"
  stack_down
}

main "$@"
