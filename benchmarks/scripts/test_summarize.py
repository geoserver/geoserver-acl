# (c) 2026 Open Source Geospatial Foundation - all rights reserved
# This code is licensed under the GPL 2.0 license, available at the root
# application directory.

import json
import os
import shutil
import sys
import tempfile
import unittest

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)

from summarize import (  # noqa: E402
    churn_warnings, cpu_mean, db_stats, gc_stats, http_stats, k6_cpu_warning, summarize, toxiproxy_cpu_warning,
)

TESTDATA = os.path.join(HERE, 'testdata')


def load(name: str) -> dict:
    with open(os.path.join(TESTDATA, name), encoding='utf-8') as stream:
        return json.load(stream)


def heap_summary(gc_id: int, when: str, time: str, heap_used: int) -> dict:
    return {'type': 'jdk.GCHeapSummary', 'values': {'startTime': time, 'gcId': gc_id, 'when': when, 'heapUsed': heap_used}}


def collection(gc_id: int, time: str, pauses: str) -> dict:
    return {'type': 'jdk.GarbageCollection', 'values': {'startTime': time, 'gcId': gc_id, 'name': 'G1New', 'sumOfPauses': pauses}}


def references(gc_id: int, time: str, kind: str, count: int) -> dict:
    return {'type': 'jdk.GCReferenceStatistics', 'values': {'startTime': time, 'gcId': gc_id, 'type': kind, 'count': count}}


MIB = 1024 * 1024
# 2026-11-29T05:00:00Z is 1795928400000 ms after the epoch.
WINDOW_START = 1795928400000
WINDOW_END = WINDOW_START + 60_000


class SummarizeTest(unittest.TestCase):
    def test_http_stats_scenario(self):
        stats = http_stats(load('run/k6-warm.json'), 'warm', 10.0)
        self.assertEqual(30.0, stats['p99'])
        self.assertEqual(8.0, stats['p50'])
        self.assertEqual(20.0, stats['p95'])
        self.assertEqual(60.0, stats['rps'])
        self.assertEqual(0.01, stats['errorRate'])
        self.assertEqual(1000000, stats['dataReceivedBytes'])

    def test_db_per_request(self):
        stats = db_stats({'statements': [], 'calls': 300, 'totalExecTimeMs': 50.0, 'txBytes': 3_000_000}, 100)
        self.assertEqual(3.0, stats['callsPerRequest'])
        self.assertEqual(30_000.0, stats['bytesPerRequest'])
        self.assertEqual(300, stats['calls'])

    def test_gc_window(self):
        events = [
            collection(1, '2026-11-29T01:59:59.000000000-03:00', 'PT0.5S'),
            heap_summary(1, 'After GC', '2026-11-29T01:59:59.000000000-03:00', 500 * MIB),
            collection(2, '2026-11-29T05:00:10.123456789Z', 'PT0.010S'),
            heap_summary(2, 'Before GC', '2026-11-29T05:00:10.123456789Z', 900 * MIB),
            heap_summary(2, 'After GC', '2026-11-29T05:00:10.123456789Z', 100 * MIB),
            references(2, '2026-11-29T05:00:10.123456789Z', 'Soft reference', 5),
            references(2, '2026-11-29T05:00:10.123456789Z', 'Weak reference', 50),
            collection(3, '2026-11-29T02:00:20.5-03:00', 'PT0.020S'),
            heap_summary(3, 'After GC', '2026-11-29T02:00:20.5-03:00', 50 * MIB),
            references(3, '2026-11-29T02:00:20.5-03:00', 'Soft reference', 7),
        ]
        stats = gc_stats(events, WINDOW_START, WINDOW_END)
        self.assertEqual(2, stats['count'])
        self.assertAlmostEqual(30.0, stats['pauseMs'])
        self.assertEqual(12, stats['softRefsCleared'])
        self.assertEqual(100.0, stats['heapAfterGcMaxMb'])
        self.assertEqual(50.0, stats['heapAfterGcLastMb'])

    def test_k6_cpu_warning(self):
        busy = [{'name': 'aclbench-acl-1', 'cpu': '390.00%'}, {'name': 'aclbench-k6', 'cpu': '350.00%'}]
        idle = [{'name': 'aclbench-acl-1', 'cpu': '390.00%'}, {'name': 'aclbench-k6', 'cpu': '200.00%'}]
        self.assertIsNotNone(k6_cpu_warning(busy, 4))
        self.assertIsNone(k6_cpu_warning(idle, 4))

    # A busy proxy delays the database responses beyond the latency of the run.
    def test_toxiproxy_cpu_warning(self):
        busy = [{'name': 'aclbench-toxiproxy-1', 'cpu': '95.00%'}]
        idle = [{'name': 'aclbench-toxiproxy-1', 'cpu': '40.00%'}]
        self.assertIsNotNone(toxiproxy_cpu_warning(busy, 1))
        self.assertIsNone(toxiproxy_cpu_warning(idle, 1))

    def test_cpu_mean(self):
        samples = [{'name': 'aclbench-acl-1', 'cpu': '300.00%'}, {'name': 'aclbench-acl-1', 'cpu': '100.00%'},
                   {'name': 'aclbench-k6', 'cpu': '50.00%'}]
        self.assertEqual(200.0, cpu_mean(samples, 'aclbench-acl-1'))
        self.assertIsNone(cpu_mean(samples, 'aclbench-toxiproxy-1'))

    # Churn measures warm when its updates fail or do not run: the summary must say so.
    def test_churn_updates_warning(self):
        meta = {'k6': {'DURATION': '60s', 'CHURN_INTERVAL': '5s'}}
        healthy = {'metrics': {'http_reqs{scenario:updater}': {'values': {'count': 12}},
                               'http_req_failed{scenario:updater}': {'values': {'rate': 0}}}}
        failing = {'metrics': {'http_reqs{scenario:updater}': {'values': {'count': 12}},
                               'http_req_failed{scenario:updater}': {'values': {'rate': 0.5}}}}
        missing = {'metrics': {'http_reqs{scenario:updater}': {'values': {'count': 3}},
                               'http_req_failed{scenario:updater}': {'values': {'rate': 0}}}}
        self.assertEqual([], churn_warnings('churn', healthy, meta))
        self.assertEqual(1, len(churn_warnings('churn2', failing, meta)))
        self.assertEqual(1, len(churn_warnings('churn', missing, meta)))

    # A run without flight recording still gets its HTTP and database numbers.
    def test_summarize_run_dir(self):
        with tempfile.TemporaryDirectory() as tmp:
            run_dir = os.path.join(tmp, 'run')
            shutil.copytree(os.path.join(TESTDATA, 'run'), run_dir)
            summary = summarize(run_dir)
            with open(os.path.join(run_dir, 'summary.json'), encoding='utf-8') as stream:
                written = json.load(stream)
        warm = summary['scenarios']['warm']
        self.assertEqual(written, summary)
        self.assertEqual(60.0, warm['http']['rps'])
        # 1800 calls and 9 MB over the 600 requests of the measured phase: the warm-up is a run of its own
        self.assertEqual(3.0, warm['db']['callsPerRequest'])
        self.assertEqual(15_000.0, warm['db']['bytesPerRequest'])
        self.assertEqual(140.25, warm['k6CpuMaxPct'])
        self.assertIsNone(warm['gc'])
        self.assertTrue(any('flight recording' in warning for warning in summary['warnings']))


if __name__ == '__main__':
    unittest.main()
