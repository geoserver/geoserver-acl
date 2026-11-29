#!/usr/bin/env bash
# (c) 2026 Open Source Geospatial Foundation - all rights reserved
# This code is licensed under the GPL 2.0 license, available at the root
# application directory.

# Extracts the German federal states from Overture Maps into EWKB files and manifest.json, next to this script.
# Needs DuckDB 2.0, Python 3 and network access to the public Overture bucket. The bucket keeps only the two
# newest releases: the files are committed, and this script documents how they were made.

set -euo pipefail

here="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
csv="$(mktemp "${TMPDIR:-/tmp}/de-states.XXXXXX")"
trap 'rm -f "$csv"' EXIT

duckdb -no-agent -csv < "$here/extract.sql" > "$csv"
python3 "$here/split.py" "$csv" "$here"
