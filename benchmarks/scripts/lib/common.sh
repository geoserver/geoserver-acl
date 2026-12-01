# shellcheck shell=bash
# (c) 2026 Open Source Geospatial Foundation - all rights reserved
# This code is licensed under the GPL 2.0 license, available at the root
# application directory.

# Helpers shared by the benchmark scripts.

fail() {
  echo "error: $*" >&2
  exit 1
}

# GNU date prints milliseconds. The date of macOS does not: python takes over there.
epoch_ms() {
  local now
  now="$(date +%s%3N)"
  if [[ "$now" == *N ]]; then
    python3 -c 'import time; print(time.time_ns() // 1000000)'
  else
    echo "$now"
  fi
}
