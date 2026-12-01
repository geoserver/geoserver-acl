#!/usr/bin/env bash
# (c) 2026 Open Source Geospatial Foundation - all rights reserved
# This code is licensed under the GPL 2.0 license, available at the root
# application directory.

# Runs the unit tests of the k6 benchmark library with Node in a pinned container. Node runs the TypeScript
# sources directly, by stripping their types.

set -euo pipefail

NODE_IMAGE=node:24.22.3-slim

repo_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"

docker run --rm \
  --user "$(id -u):$(id -g)" \
  -v "$repo_root:/work:ro" \
  -w /work \
  "$NODE_IMAGE" \
  node --test 'benchmarks/k6/test/*.test.ts'
