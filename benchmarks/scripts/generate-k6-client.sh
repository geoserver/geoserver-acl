#!/usr/bin/env bash
# (c) 2026 Open Source Geospatial Foundation - all rights reserved
# This code is licensed under the GPL 2.0 license, available at the root
# application directory.

# Generates the k6 client of the ACL API into benchmarks/k6/target/client.
#
# openapi-to-k6 runs in a pinned Node container. The generated client imports the url module of k6's jslib
# from the network: the module is downloaded next to the client and the import points to the copy. A
# benchmark run then works without network.

set -euo pipefail

NODE_IMAGE=node:24.22.3-slim
GENERATOR=@grafana/openapi-to-k6@0.4.1
URL_MODULE=https://jslib.k6.io/url/1.0.0/index.js

SPEC=src/infrastructure/web-api/spec/src/main/resources/geoserver-acl-web-api-spec-v1.yaml
OUTPUT=benchmarks/k6/target/client
CLIENT=$OUTPUT/geoServerAccessControlListACLAPI.ts

repo_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"

main() {
  cd "$repo_root"
  if is_up_to_date; then
    echo "k6 client is up to date: $CLIENT"
    return
  fi
  generate_client
  vendor_url_module
  echo "k6 client generated: $CLIENT"
}

is_up_to_date() {
  [[ -f "$CLIENT" && -f "$OUTPUT/url.js" && "$CLIENT" -nt "$SPEC" ]]
}

generate_client() {
  rm -rf "$OUTPUT"
  mkdir -p "$OUTPUT"
  docker run --rm \
    --user "$(id -u):$(id -g)" \
    -e HOME=/tmp \
    -e NPM_CONFIG_UPDATE_NOTIFIER=false \
    -v "$repo_root:/work" \
    -w /work \
    "$NODE_IMAGE" \
    npx -y "$GENERATOR" --disable-analytics "$SPEC" "$OUTPUT"
}

vendor_url_module() {
  curl -fsSL "$URL_MODULE" -o "$OUTPUT/url.js"
  sed -i.bak "s#$URL_MODULE#./url.js#" "$CLIENT"
  rm "$CLIENT.bak"
  if grep -q jslib.k6.io "$CLIENT"; then
    echo "the generated client still imports from jslib.k6.io: $CLIENT" >&2
    exit 1
  fi
}

main "$@"
