-- (c) 2026 Open Source Geospatial Foundation - all rights reserved
-- This code is licensed under the GPL 2.0 license, available at the root
-- application directory.

-- Reads the German federal states from Overture Maps and prints one CSV row per state and profile:
-- name, profile, points, hexwkb (ISO WKB), neighbors (names separated by ';').
-- Run by extract.sh with DuckDB 2.0.

install spatial;
load spatial;
install httpfs;
load httpfs;
set s3_region = 'us-west-2';

-- The coverage functions fail on the CRS-typed column of Overture: a round trip through WKB removes the CRS.
create temp table source as
select names.primary as name, ST_GeomFromWKB(ST_AsWKB(geometry)) as geom
from read_parquet('s3://overturemaps-us-west-2/release/2026-11-18.0/theme=divisions/type=division_area/*.parquet')
where country = 'DE' and subtype = 'region' and class = 'land'
  and bbox.xmin >= 5 and bbox.xmax <= 16 and bbox.ymin >= 47 and bbox.ymax <= 56;

-- The coverage functions return one collection, in input order: the position matches each part to its state.
create temp table positioned as
select row_number() over (order by name)::integer as position, name
from source;

-- Neighbors in the source do not match exactly at a few points: cleaning makes the borders shared.
create temp table cleaned as
with coverage as (select ST_CoverageClean(list(geom order by name)) as geoms from source),
parts as (select unnest(ST_Dump(geoms)) as part from coverage)
select p.name, ST_Multi(ST_Collect(list(part.geom))) as geom
from parts join positioned p on p.position = part.path[1]
group by p.name;

-- Simplifying the states together keeps the shared borders identical.
create temp table simplified as
with coverage as (select ST_CoverageSimplify_Agg(geom, 0.001 order by name) as geoms from cleaned),
parts as (select unnest(ST_Dump(geoms)) as part from coverage)
select p.name, ST_Multi(ST_Collect(list(part.geom))) as geom
from parts join positioned p on p.position = part.path[1]
group by p.name;

create temp table neighbors as
select a.name, string_agg(b.name, ';' order by b.name) as neighbors
from cleaned a join cleaned b on a.name <> b.name and ST_Intersects(a.geom, b.geom)
group by a.name;

create temp table profiles as
select name, 'full' as profile, ST_Multi(geom) as geom from source
union all
select name, '100m' as profile, geom from simplified;

select p.name, p.profile, ST_NPoints(p.geom) as points, ST_AsHEXWKB(p.geom) as hexwkb,
  coalesce(n.neighbors, '') as neighbors
from profiles p left join neighbors n using (name)
order by p.name, p.profile;
