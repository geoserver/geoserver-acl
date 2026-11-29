# (c) 2026 Open Source Geospatial Foundation - all rights reserved
# This code is licensed under the GPL 2.0 license, available at the root
# application directory.

import gzip
import os
import shutil
import sys
import tempfile
import unittest

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)

from calibrate import StageStats, find_knee, stage_stats  # noqa: E402

FIXTURE = os.path.join(HERE, 'testdata', 'calibrate.json')


def stages(*rows) -> list:
    return [StageStats(rate, p99, errors, dropped) for rate, p99, errors, dropped in rows]


class CalibrateTest(unittest.TestCase):
    def test_knee_last_good_stage(self):
        ramp = stages((20, 10, 0, 0), (25, 11, 0, 0), (31.25, 12, 0, 0), (39.06, 50, 0, 0))
        self.assertEqual(31.25, find_knee(ramp))

    def test_knee_errors_stop(self):
        ramp = stages((20, 10, 0, 0), (25, 11, 0, 0), (31.25, 12, 0.02, 0), (39.06, 13, 0, 0))
        self.assertEqual(25, find_knee(ramp))

    def test_knee_dropped_stop(self):
        ramp = stages((20, 10, 0, 0), (25, 11, 0, 0.05), (31.25, 12, 0, 0))
        self.assertEqual(20, find_knee(ramp))

    def test_knee_first_stage_bad(self):
        with self.assertRaises(ValueError):
            find_knee(stages((20, 10, 0.5, 0), (25, 11, 0, 0)))

    def test_stage_stats_buckets(self):
        found = stage_stats(FIXTURE, 30)
        self.assertEqual(2, len(found))
        first, second = found
        self.assertAlmostEqual(3 / 30, first.rate)
        self.assertAlmostEqual(1 / 3, first.error_rate)
        self.assertEqual(0, first.dropped_rate)
        # access requests only: 10 and 20 ms, interpolated at the 99th percentile
        self.assertAlmostEqual(19.9, first.p99_ms)
        self.assertAlmostEqual(1 / 30, second.rate)
        self.assertEqual(40, second.p99_ms)
        self.assertAlmostEqual(0.5, second.dropped_rate)

    def test_stage_stats_gzip(self):
        with tempfile.TemporaryDirectory() as tmp:
            compressed = os.path.join(tmp, 'calibrate.json.gz')
            with open(FIXTURE, 'rb') as source, gzip.open(compressed, 'wb') as target:
                shutil.copyfileobj(source, target)
            self.assertEqual(stage_stats(FIXTURE, 30), stage_stats(compressed, 30))


if __name__ == '__main__':
    unittest.main()
