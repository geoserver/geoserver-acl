#!/usr/bin/env bash
# (c) 2026 Open Source Geospatial Foundation - all rights reserved
# This code is licensed under the GPL 2.0 license, available at the root
# application directory.

# Runs the REST benchmarks of a baseline image and a candidate image in turn (baseline, candidate, baseline,
# ...), summarizes each run and writes the comparison to $SESSION_DIR/comparison.md. Runs from another day
# are not compared: Docker, the OS or the machine may have changed in between.
#
#   CANDIDATE_TAG     image tag of the candidate (required)
#   BASELINE_TAG      image tag of the baseline (default 3.0.5)
#   BASELINE_LABEL, CANDIDATE_LABEL   names of the results (default: the tags)
#   RUNS              runs of each image and size (default 3)
#   SIZES             default "small large"
#   SESSION_DIR       default benchmarks/target/sessions/<timestamp>
#
# The variables of run-rest.sh apply to each run.

set -euo pipefail

here="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
repo_root="$(cd "$here/../.." && pwd)"
# shellcheck source=SCRIPTDIR/lib/common.sh
source "$here/lib/common.sh"
# shellcheck source=SCRIPTDIR/lib/host.sh
source "$here/lib/host.sh"

CANDIDATE_TAG=${CANDIDATE_TAG:?CANDIDATE_TAG is required}
BASELINE_TAG=${BASELINE_TAG:-3.0.5}
BASELINE_LABEL=${BASELINE_LABEL:-$BASELINE_TAG}
CANDIDATE_LABEL=${CANDIDATE_LABEL:-$CANDIDATE_TAG}
RUNS=${RUNS:-3}
SIZES=${SIZES:-small large}
SESSION_DIR=${SESSION_DIR:-benchmarks/target/sessions/$(date +%Y%m%dT%H%M%S)}

main() {
  cd "$repo_root"
  if [[ "$BASELINE_LABEL" == "$CANDIDATE_LABEL" ]]; then
    fail "the baseline and the candidate need different labels: $BASELINE_LABEL"
  fi
  # summarize.py reads the flight recordings with the jfr tool of JDK 25.
  require_java25
  local run size
  for (( run = 1; run <= RUNS; run++ )); do
    for size in $SIZES; do
      run_once "$BASELINE_TAG" "$BASELINE_LABEL" "$size" "$run"
      run_once "$CANDIDATE_TAG" "$CANDIDATE_LABEL" "$size" "$run"
    done
  done
  python3 "$here/compare.py" "$SESSION_DIR/$BASELINE_LABEL"/run-*/* -- "$SESSION_DIR/$CANDIDATE_LABEL"/run-*/* \
    > "$SESSION_DIR/comparison.md"
  cat "$SESSION_DIR/comparison.md"
}

run_once() {
  local tag="$1" label="$2" size="$3" run="$4"
  TAG="$tag" LABEL="$label" SIZE="$size" RUN_INDEX="$run" SESSION_DIR="$SESSION_DIR" "$here/run-rest.sh"
  python3 "$here/summarize.py" "$SESSION_DIR/$label/run-$run/$size"
}

main "$@"
