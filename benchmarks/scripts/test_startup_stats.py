# (c) 2026 Open Source Geospatial Foundation - all rights reserved
# This code is licensed under the GPL 2.0 license, available at the root
# application directory.

import os
import sys
import unittest

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))

from startup_stats import parse_mem_usage, parse_started_line, startup_table  # noqa: E402

STARTED_LOG = """\
2026-11-29T05:38:58.101Z  INFO 1 --- [acl-service] [           main] o.g.acl.app.AccesControlListApplication  : Starting AccesControlListApplication v3.0.5
2026-11-29T05:39:05.912Z  INFO 1 --- [acl-service] [           main] o.g.acl.app.AccesControlListApplication  : Started AccesControlListApplication in 7.81 seconds (process running for 8.42)
"""


class StartupStatsTest(unittest.TestCase):
    def test_parse_started_line(self):
        self.assertEqual((7.81, 8.42), parse_started_line(STARTED_LOG))

    def test_parse_started_missing(self):
        with self.assertRaises(ValueError):
            parse_started_line('Starting AccesControlListApplication v3.0.5')

    def test_parse_mem_mib(self):
        self.assertEqual(512.3, parse_mem_usage('512.3MiB / 2GiB'))

    def test_parse_mem_gib(self):
        self.assertEqual(1536.0, parse_mem_usage('1.5GiB / 2GiB'))

    def test_startup_table(self):
        lines = [
            {'aotMode': 'off', 'run': 1, 'healthyMs': 9000, 'springStartedSeconds': 8.0, 'processRunningSeconds': 8.5, 'firstRequestMs': 300, 'memoryMb': 500},
            {'aotMode': 'off', 'run': 2, 'healthyMs': 11000, 'springStartedSeconds': 10.0, 'processRunningSeconds': 10.5, 'firstRequestMs': 500, 'memoryMb': 520},
            {'aotMode': 'auto', 'run': 1, 'healthyMs': 5000, 'springStartedSeconds': 4.0, 'processRunningSeconds': 4.5, 'firstRequestMs': 200, 'memoryMb': 450},
        ]
        table = startup_table(lines)
        self.assertIn('| aot mode | runs | healthy s | spring started s | first request ms | memory MB |', table)
        self.assertIn('| off | 2 | 10.0 (9.0 to 11.0) | 9.0 (8.0 to 10.0) | 400.0 (300.0 to 500.0) | 510.0 (500.0 to 520.0) |', table)
        self.assertIn('| auto | 1 | 5.0 (5.0 to 5.0) |', table)


if __name__ == '__main__':
    unittest.main()
