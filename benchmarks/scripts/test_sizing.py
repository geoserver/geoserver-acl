# (c) 2026 Open Source Geospatial Foundation - all rights reserved
# This code is licensed under the GPL 2.0 license, available at the root
# application directory.

import json
import os
import sys
import tempfile
import unittest

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))

from sizing import render  # noqa: E402


def write_json(path: str, value: dict) -> None:
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, 'w', encoding='utf-8') as stream:
        json.dump(value, stream)


def run_summary(p99: float) -> dict:
    warm = {
        'http': {'rps': 64.0, 'p50': 10.0, 'p99': p99, 'errorRate': 0.0},
        'db': {'callsPerRequest': 0.1},
        'gc': {'pauseMs': 100.0},
        'aclCpuMeanPct': 300.0,
    }
    return {'meta': {'size': 'large'}, 'warnings': [], 'scenarios': {'warm': warm}}


def add_profile(session: str, index: int, cpus: str, memory: str, knee: float | None, p99s: list) -> None:
    directory = os.path.join(session, f'sizing-cpu{cpus}-mem{memory}-db1ms-pool50')
    profile = {'index': index, 'size': 'large', 'cpus': cpus, 'memory': memory, 'dbLatencyMs': 1, 'pgPoolMax': 50}
    write_json(os.path.join(directory, 'profile.json'), profile)
    if knee is not None:
        write_json(os.path.join(directory, 'rates.json'), {'large': {'knee': knee}})
    for run, p99 in enumerate(p99s, start=1):
        write_json(os.path.join(directory, f'run-{run}', 'large', 'summary.json'), run_summary(p99))


class SizingTest(unittest.TestCase):
    def test_knee_row(self):
        with tempfile.TemporaryDirectory() as session:
            add_profile(session, 1, '8', '16G', 80.0, [30.0, 40.0])
            self.assertIn('| 8 | 16G | 1 | 50 | 80.0 | 2 |', render(session))

    def test_scenario_row(self):
        with tempfile.TemporaryDirectory() as session:
            add_profile(session, 1, '8', '16G', 80.0, [30.0, 40.0])
            table = render(session)
            self.assertIn('### warm', table)
            self.assertIn('| 8 | 16G | 1 | 50 | 64.0 (64.0 to 64.0) | 10.0 (10.0 to 10.0) | 35.0 (30.0 to 40.0) |', table)

    # A profile whose calibration failed still shows, without numbers.
    def test_failed_calibration(self):
        with tempfile.TemporaryDirectory() as session:
            add_profile(session, 1, '4', '4G', None, [])
            self.assertIn('| 4 | 4G | 1 | 50 | n/a | 0 |', render(session))

    def test_profiles_in_run_order(self):
        with tempfile.TemporaryDirectory() as session:
            add_profile(session, 2, '4', '4G', 30.0, [50.0])
            add_profile(session, 1, '8', '4G', 60.0, [40.0])
            table = render(session)
            self.assertLess(table.index('| 8 | 4G |'), table.index('| 4 | 4G |'))


if __name__ == '__main__':
    unittest.main()
