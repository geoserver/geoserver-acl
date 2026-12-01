# (c) 2026 Open Source Geospatial Foundation - all rights reserved
# This code is licensed under the GPL 2.0 license, available at the root
# application directory.

import os
import sys
import unittest

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))

from compare import check_digests, check_settings, median_min_max, render  # noqa: E402


def summary(label: str, digest: str, p99: float) -> dict:
    http = {'p50': 1.0, 'p95': 2.0, 'p99': p99, 'avg': 1.0, 'rps': 100.0, 'errorRate': 0.0, 'dataReceivedBytes': 1000}
    return {
        'meta': {'label': label, 'size': 'small', 'imageDigest': digest},
        'warnings': [],
        'scenarios': {'warm': {'http': http, 'db': None, 'gc': None, 'k6CpuMaxPct': 50.0}},
    }


class CompareTest(unittest.TestCase):
    # Runs of one comparison must share the harness and the settings, or the comparison mixes conditions.
    def test_settings_mismatch(self):
        first = summary('3.0.5', 'sha256:a', 1.0)
        second = summary('3.1', 'sha256:c', 1.0)
        first['meta'].update({'commit': 'abc', 'rate': 31, 'dbLatencyMs': 1, 'cpuset': True})
        second['meta'].update({'commit': 'def', 'rate': 31, 'dbLatencyMs': 1, 'cpuset': True})
        with self.assertRaisesRegex(ValueError, 'commit'):
            check_settings([first, second])

    # A pod with its CPUs on hardware threads is weaker than one with whole cores.
    def test_cpuset_mismatch(self):
        first = summary('3.0.5', 'sha256:a', 1.0)
        second = summary('3.1', 'sha256:c', 1.0)
        first['meta'].update({'cpuset': True, 'aclCpuset': '0-3'})
        second['meta'].update({'cpuset': True, 'aclCpuset': '0-1,16-17'})
        with self.assertRaisesRegex(ValueError, 'aclCpuset'):
            check_settings([first, second])

    def test_settings_match(self):
        first = summary('3.0.5', 'sha256:a', 1.0)
        second = summary('3.1', 'sha256:c', 1.0)
        for meta in (first['meta'], second['meta']):
            meta.update({'commit': 'abc', 'rate': 31, 'dbLatencyMs': 1, 'cpuset': True, 'k6': {'DURATION': '60s'}})
        check_settings([first, second])

    def test_median_min_max(self):
        self.assertEqual((2, 1, 3), median_min_max([3, 1, 2]))

    def test_digest_mismatch(self):
        with self.assertRaises(ValueError):
            check_digests([summary('3.0.5', 'sha256:a', 1.0), summary('3.0.5', 'sha256:b', 1.0)])

    def test_digest_match(self):
        check_digests([summary('3.0.5', 'sha256:a', 1.0), summary('3.0.5', 'sha256:a', 2.0)])

    def test_render_row(self):
        baseline = [summary('3.0.5', 'sha256:a', p99) for p99 in (11.0, 12.0, 13.0)]
        candidate = [summary('3.1', 'sha256:c', p99) for p99 in (5.0, 6.0, 7.0)]
        table = render(baseline, candidate)
        self.assertIn('| p99 ms | 12.0 (11.0 to 13.0) | 6.0 (5.0 to 7.0) | -50% |', table)
        self.assertIn('| requests/s | 100.0 (100.0 to 100.0) | 100.0 (100.0 to 100.0) | +0% |', table)

    def test_render_small_change(self):
        table = render([summary('3.0.5', 'sha256:a', 1000.0)], [summary('3.1', 'sha256:c', 999.0)])
        self.assertIn('| p99 ms | 1000.0 (1000.0 to 1000.0) | 999.0 (999.0 to 999.0) | +0% |', table)

    def test_render_heading(self):
        table = render([summary('3.0.5', 'sha256:a', 1.0)], [summary('3.1', 'sha256:c', 1.0)])
        self.assertIn('### small: warm', table)
        self.assertIn('| metric | 3.0.5 | 3.1 | change |', table)


if __name__ == '__main__':
    unittest.main()
