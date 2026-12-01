# (c) 2026 Open Source Geospatial Foundation - all rights reserved
# This code is licensed under the GPL 2.0 license, available at the root
# application directory.

"""Writes the state geometries extracted by extract.sql as EWKB files and a manifest.

Usage: python3 split.py <extract.csv> <output directory>
"""

import csv
import hashlib
import json
import os
import struct
import sys

RELEASE = '2026-11-18.0'
SOURCE = f's3://overturemaps-us-west-2/release/{RELEASE}/theme=divisions/type=division_area/*.parquet'
LICENSE = 'ODbL-1.0'
ATTRIBUTION = '(c) OpenStreetMap contributors, Overture Maps Foundation'
SRID = 4326

EWKB_SRID_FLAG = 0x20000000
ISO_Z_OR_M_TYPES_START = 1000
GERMAN_LETTERS = {'ä': 'ae', 'ö': 'oe', 'ü': 'ue', 'ß': 'ss'}
# A full resolution state takes up to about 4 MB of hex in one CSV field.
CSV_FIELD_LIMIT = 64 * 1024 * 1024


def main(csv_path: str, out_dir: str) -> None:
    rows = read_rows(csv_path)
    states = {}
    for row in rows:
        state = states.setdefault(row['name'], new_state(row))
        state['profiles'][row['profile']] = write_geometry(row, out_dir)
    manifest = new_manifest(sorted(states.values(), key=lambda state: state['slug']))
    write_manifest(manifest, out_dir)


def read_rows(csv_path: str) -> list:
    csv.field_size_limit(CSV_FIELD_LIMIT)
    with open(csv_path, newline='', encoding='utf-8') as stream:
        return list(csv.DictReader(stream))


def new_state(row: dict) -> dict:
    neighbor_names = [name for name in row['neighbors'].split(';') if name]
    return {
        'name': row['name'],
        'slug': slug(row['name']),
        'neighbors': sorted(slug(name) for name in neighbor_names),
        'profiles': {},
    }


def write_geometry(row: dict, out_dir: str) -> dict:
    relative_path = f"{row['profile']}/{slug(row['name'])}.wkb"
    ewkb = iso_to_ewkb(bytes.fromhex(row['hexwkb']), SRID)
    target = os.path.join(out_dir, relative_path)
    os.makedirs(os.path.dirname(target), exist_ok=True)
    with open(target, 'wb') as stream:
        stream.write(ewkb)
    return {
        'file': relative_path,
        'points': int(row['points']),
        'sha256': hashlib.sha256(ewkb).hexdigest(),
    }


def new_manifest(states: list) -> dict:
    return {
        'release': RELEASE,
        'source': SOURCE,
        'license': LICENSE,
        'attribution': ATTRIBUTION,
        'srid': SRID,
        'states': states,
    }


def write_manifest(manifest: dict, out_dir: str) -> None:
    with open(os.path.join(out_dir, 'manifest.json'), 'w', encoding='utf-8') as stream:
        json.dump(manifest, stream, indent=2, ensure_ascii=False)
        stream.write('\n')


def slug(name: str) -> str:
    """The file name of a state: lower case, German letters spelled out, spaces as hyphens."""
    lower = name.lower()
    for letter, spelled in GERMAN_LETTERS.items():
        lower = lower.replace(letter, spelled)
    return lower.replace(' ', '-')


def iso_to_ewkb(wkb: bytes, srid: int) -> bytes:
    """Adds an SRID to little-endian ISO WKB of a 2D geometry.

    EWKB marks the SRID with a flag in the geometry type and puts the SRID right after the type.
    The nested geometries stay as they are.
    """
    byte_order = wkb[0]
    if byte_order != 1:
        raise ValueError(f'expected little-endian WKB, got byte order {byte_order}')
    geometry_type = struct.unpack_from('<I', wkb, 1)[0]
    if geometry_type >= ISO_Z_OR_M_TYPES_START:
        raise ValueError(f'expected a 2D geometry, got ISO WKB type {geometry_type}')
    header = struct.pack('<BII', 1, geometry_type | EWKB_SRID_FLAG, srid)
    return header + wkb[5:]


if __name__ == '__main__':
    main(sys.argv[1], sys.argv[2])
