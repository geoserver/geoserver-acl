#!/usr/bin/env bash
# (c) 2026 Open Source Geospatial Foundation - all rights reserved
# This code is licensed under the GPL 2.0 license, available at the root
# application directory.

# Builds and runs the JMH benchmarks against one ACL release, with JDK 25. Results go to
# $SESSION_DIR/jmh/<acl version>/: jmh.json and meta.json.
#
#   ACL_VERSION   release to build against, for example 3.0.5 (default: the version of this checkout, installed
#                 with make install)
#   JMH_ARGS      JMH options and benchmark patterns (default "-f 3 -wi 3 -i 5")
#   JMH_REPORTS   1 (default) also writes encoding-sizes.json and cache-memory.json; the memory probe needs a
#                 16 GB heap
#   SESSION_DIR   default benchmarks/target/sessions/<timestamp>

set -euo pipefail

here="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
repo_root="$(cd "$here/../.." && pwd)"
# shellcheck source=SCRIPTDIR/lib/common.sh
source "$here/lib/common.sh"
# shellcheck source=SCRIPTDIR/lib/host.sh
source "$here/lib/host.sh"

JMH_ARGS=${JMH_ARGS:--f 3 -wi 3 -i 5}
JMH_REPORTS=${JMH_REPORTS:-1}
PROBE_HEAP=16g
SESSION_DIR=${SESSION_DIR:-benchmarks/target/sessions/$(date +%Y%m%dT%H%M%S)}

main() {
  cd "$repo_root"
  require_java25
  check_host_idle
  ACL_VERSION=${ACL_VERSION:-$(project_version)}
  local out_dir
  mkdir -p "$SESSION_DIR/jmh/$ACL_VERSION"
  out_dir="$(cd "$SESSION_DIR/jmh/$ACL_VERSION" && pwd)"
  ./mvnw -f benchmarks/jmh/pom.xml -q -ntp package -DskipTests -Dacl.version="$ACL_VERSION"
  write_meta "$out_dir/meta.json"
  # The benchmarks read the geometries relative to benchmarks/jmh, and the forked JVMs start there too. A
  # failing benchmark fails the run.
  # shellcheck disable=SC2086
  (cd benchmarks/jmh && java -jar target/benchmarks.jar -foe true $JMH_ARGS -rf json -rff "$out_dir/jmh.json")
  if [[ "$JMH_REPORTS" == 1 ]]; then
    run_reports "$out_dir"
  fi
  echo "results: $out_dir"
}

# The memory probe runs in a JVM of its own: a heap close to full would clear the soft values of the cache.
run_reports() {
  local out_dir="$1"
  (cd benchmarks/jmh && java -cp target/benchmarks.jar org.geoserver.acl.benchmarks.EncodingSizesReport "$out_dir")
  (cd benchmarks/jmh && java -Xmx"$PROBE_HEAP" -cp target/benchmarks.jar org.geoserver.acl.benchmarks.CacheMemoryProbe "$out_dir")
}

project_version() {
  ./mvnw -q -ntp help:evaluate -Dexpression=project.version -DforceStdout
}

write_meta() {
  python3 -c 'import json, sys; print(json.dumps(dict(zip(sys.argv[1::2], sys.argv[2::2])), indent=2))' \
    aclVersion "$ACL_VERSION" jmhArgs "$JMH_ARGS" javaBuild "$(java_build)" commit "$(git rev-parse HEAD)" \
    host "$(host_facts)" startedAt "$(date -u +%Y-%m-%dT%H:%M:%SZ)" > "$1"
}

main "$@"
