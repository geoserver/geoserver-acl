# German federal states

The geometry files in this directory hold the 16 German federal states, taken from Overture Maps release
2026-11-18.0:
`s3://overturemaps-us-west-2/release/2026-11-18.0/theme=divisions/type=division_area/*.parquet`.

The data comes from OpenStreetMap and is licensed under the
[Open Database License (ODbL) 1.0](https://opendatacommons.org/licenses/odbl/1-0/). These files are a derived
database and are licensed under the ODbL 1.0 as well.

Attribution: (c) OpenStreetMap contributors, Overture Maps Foundation.

## How the files were made

`extract.sh` runs `extract.sql` with DuckDB 2.0, then `split.py` on its output.

- The filter is `country = 'DE' and subtype = 'region' and class = 'land'`, plus a bounding box around Germany.
- `full/`: the states as published.
- `100m/`: the borders are cleaned with `ST_CoverageClean`, then the states are simplified together with
  `ST_CoverageSimplify_Agg` at a tolerance of 0.001 degrees, about 100 m. Shared borders stay identical.
- Each geometry is a MultiPolygon, stored as little-endian EWKB with SRID 4326.
- `manifest.json` lists the files of each state, their point counts and SHA-256 checksums, and the
  neighboring states.

The files are committed because the bucket keeps only the two newest releases.
