# shellcheck shell=bash
# (c) 2026 Open Source Geospatial Foundation - all rights reserved
# This code is licensed under the GPL 2.0 license, available at the root
# application directory.

# Checks of the benchmark host: it must be idle and run the expected JVM. Its description goes with the results.
# HOST_CHECK=0 skips the idle check, for trial runs on a developer machine. CI runners skip it too: their
# numbers are not used.

MAX_LOAD_AVERAGE=${MAX_LOAD_AVERAGE:-2}
HOST_IDLE_WAIT_SECONDS=${HOST_IDLE_WAIT_SECONDS:-300}

check_host_idle() {
  if [[ "${HOST_CHECK:-1}" == 0 || "${CI:-}" == true ]]; then
    echo "host check skipped" >&2
    return
  fi
  local others
  others="$(other_containers | tr '\n' ' ')"
  if [[ -n "$others" ]]; then
    fail "the host is busy: other containers are running: $others"
  fi
  wait_for_low_load
}

# The load average of one minute stays high for a few minutes after a run: the next run of a session waits.
wait_for_low_load() {
  local waited=0 load
  load="$(load_average)"
  while is_above "$load" "$MAX_LOAD_AVERAGE"; do
    if (( waited >= HOST_IDLE_WAIT_SECONDS )); then
      fail "the host is busy: the load average is $load, above $MAX_LOAD_AVERAGE after ${waited} s"
    fi
    echo "waiting for the load average ($load) to drop below $MAX_LOAD_AVERAGE" >&2
    sleep 10
    waited=$(( waited + 10 ))
    load="$(load_average)"
  done
}

is_above() {
  awk -v value="$1" -v limit="$2" 'BEGIN { exit !(value > limit) }'
}

load_average() {
  if [[ -r /proc/loadavg ]]; then
    cut -d' ' -f1 /proc/loadavg
  else
    sysctl -n vm.loadavg | awk '{ print $2 }'
  fi
}

# The containers of other work, a stack left by another benchmark session among them. A run checks the host
# before starting its own stack. The buildx builder container stays idle between builds.
other_containers() {
  docker ps --format '{{.Names}}' | awk '$1 !~ /^buildx_buildkit_/ { print $1 }'
}

require_java25() {
  if [[ "$(java -version 2>&1 | head -1)" != *'version "25'* ]]; then
    fail "Java 25 is required, found: $(java -version 2>&1 | head -1)"
  fi
}

java_build() {
  java -version 2>&1 | sed -n 2p
}

host_facts() {
  python3 -c 'import json, sys; print(json.dumps({"kernel": sys.argv[1], "cpu": sys.argv[2], "dockerVersion": sys.argv[3]}))' \
    "$(uname -sr)" "$(cpu_model)" "$(docker version --format '{{.Server.Version}}')"
}

cpu_model() {
  if command -v lscpu >/dev/null; then
    lscpu | sed -n 's/^Model name: *//p' | head -1
  else
    sysctl -n machdep.cpu.brand_string
  fi
}
