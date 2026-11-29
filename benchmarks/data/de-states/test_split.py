# (c) 2026 Open Source Geospatial Foundation - all rights reserved
# This code is licensed under the GPL 2.0 license, available at the root
# application directory.

import csv
import hashlib
import json
import os
import struct
import sys
import tempfile
import unittest

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))

from split import iso_to_ewkb, main, slug  # noqa: E402


def iso_multipolygon_triangle() -> bytes:
    ring = [(0.0, 0.0), (1.0, 0.0), (1.0, 1.0), (0.0, 0.0)]
    polygon = struct.pack('<BIII', 1, 3, 1, len(ring))
    for x, y in ring:
        polygon += struct.pack('<dd', x, y)
    return struct.pack('<BI', 1, 6) + struct.pack('<I', 1) + polygon


def iso_multipolygon_square(points_per_side: int) -> bytes:
    side = [(i / points_per_side, 0.0) for i in range(points_per_side)]
    ring = side + [(1.0, i / points_per_side) for i in range(points_per_side)] + [(0.0, 0.0)]
    polygon = struct.pack('<BIII', 1, 3, 1, len(ring))
    for x, y in ring:
        polygon += struct.pack('<dd', x, y)
    return struct.pack('<BI', 1, 6) + struct.pack('<I', 1) + polygon


class SplitTest(unittest.TestCase):
    def test_slug_umlauts(self):
        self.assertEqual('baden-wuerttemberg', slug('Baden-Württemberg'))
        self.assertEqual('thueringen', slug('Thüringen'))
        self.assertEqual('nordrhein-westfalen', slug('Nordrhein-Westfalen'))

    def test_slug_eszett_and_spaces(self):
        self.assertEqual('gross-strasse', slug('Groß Straße'))

    def test_ewkb_sets_srid(self):
        iso = iso_multipolygon_triangle()
        ewkb = iso_to_ewkb(iso, 4326)
        self.assertEqual(1, ewkb[0])
        self.assertEqual(0x20000006, struct.unpack_from('<I', ewkb, 1)[0])
        self.assertEqual(4326, struct.unpack_from('<I', ewkb, 5)[0])
        self.assertEqual(iso[5:], ewkb[9:])

    def test_ewkb_rejects_z_geometry(self):
        multipolygon_z = struct.pack('<BI', 1, 1006) + struct.pack('<I', 0)
        with self.assertRaises(ValueError):
            iso_to_ewkb(multipolygon_z, 4326)

    def test_ewkb_rejects_big_endian(self):
        big_endian = struct.pack('>BI', 0, 6) + struct.pack('>I', 0)
        with self.assertRaises(ValueError):
            iso_to_ewkb(big_endian, 4326)

    # A full resolution state is several MB of hex, far above the default field limit of the csv module.
    def test_main_reads_large_geometry(self):
        iso = iso_multipolygon_square(10_000)
        with tempfile.TemporaryDirectory() as out_dir:
            csv_path = os.path.join(out_dir, 'extract.csv')
            with open(csv_path, 'w', newline='', encoding='utf-8') as stream:
                writer = csv.writer(stream)
                writer.writerow(['name', 'profile', 'points', 'hexwkb', 'neighbors'])
                writer.writerow(['Thüringen', 'full', '20001', iso.hex(), 'Bayern;Hessen'])

            main(csv_path, out_dir)

            with open(os.path.join(out_dir, 'manifest.json'), encoding='utf-8') as stream:
                manifest = json.load(stream)
            with open(os.path.join(out_dir, 'full', 'thueringen.wkb'), 'rb') as stream:
                written = stream.read()
        state = manifest['states'][0]
        self.assertEqual(4326, manifest['srid'])
        self.assertEqual(['bayern', 'hessen'], state['neighbors'])
        self.assertEqual('full/thueringen.wkb', state['profiles']['full']['file'])
        self.assertEqual(20001, state['profiles']['full']['points'])
        self.assertEqual(hashlib.sha256(written).hexdigest(), state['profiles']['full']['sha256'])
        self.assertEqual(iso[5:], written[9:])


if __name__ == '__main__':
    unittest.main()
