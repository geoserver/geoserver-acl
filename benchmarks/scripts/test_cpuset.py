# (c) 2026 Open Source Geospatial Foundation - all rights reserved
# This code is licensed under the GPL 2.0 license, available at the root
# application directory.

import os
import sys
import tempfile
import unittest

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))

from cpuset import sibling_cpuset  # noqa: E402


def fake_sysfs(root: str, siblings: dict) -> str:
    """A sysfs cpu directory where each CPU lists the hardware threads of its core."""
    for cpu, threads in siblings.items():
        topology = os.path.join(root, f'cpu{cpu}', 'topology')
        os.makedirs(topology)
        with open(os.path.join(topology, 'thread_siblings_list'), 'w', encoding='utf-8') as stream:
            stream.write(f'{threads}\n')
    return root


class CpusetTest(unittest.TestCase):
    # Siblings N and N+4, as on a host numbering the second threads after the cores.
    def test_distant_siblings(self):
        with tempfile.TemporaryDirectory() as tmp:
            sysfs = fake_sysfs(tmp, {0: '0,4', 1: '1,5', 2: '2,6', 3: '3,7', 4: '0,4', 5: '1,5', 6: '2,6', 7: '3,7'})
            self.assertEqual('0-1,4-5', sibling_cpuset(4, sysfs))
            self.assertEqual('0-7', sibling_cpuset(8, sysfs))

    def test_adjacent_siblings(self):
        with tempfile.TemporaryDirectory() as tmp:
            sysfs = fake_sysfs(tmp, {0: '0-1', 1: '0-1', 2: '2-3', 3: '2-3'})
            self.assertEqual('0-3', sibling_cpuset(4, sysfs))

    def test_odd_cpus(self):
        with tempfile.TemporaryDirectory() as tmp:
            sysfs = fake_sysfs(tmp, {0: '0,2', 1: '1,3', 2: '0,2', 3: '1,3'})
            with self.assertRaises(ValueError):
                sibling_cpuset(3, sysfs)

    # Without SMT, a core has one thread: a pod CPU would get a whole core.
    def test_smt_off(self):
        with tempfile.TemporaryDirectory() as tmp:
            sysfs = fake_sysfs(tmp, {0: '0', 1: '1', 2: '2', 3: '3'})
            with self.assertRaisesRegex(ValueError, 'SMT'):
                sibling_cpuset(2, sysfs)

    def test_too_few_threads(self):
        with tempfile.TemporaryDirectory() as tmp:
            sysfs = fake_sysfs(tmp, {0: '0,1', 1: '0,1'})
            with self.assertRaises(ValueError):
                sibling_cpuset(4, sysfs)


if __name__ == '__main__':
    unittest.main()
