# (c) 2026 Open Source Geospatial Foundation - all rights reserved
# This code is licensed under the GPL 2.0 license, available at the root
# application directory.

"""Summarizes the results of one benchmark run directory into summary.json.

Usage: python3 summarize.py <run directory>

The run directory is written by run-rest.sh. The GC numbers come from the flight recording of acl, read
with the jfr tool of the JDK on the PATH.
"""

import glob
import json
import os
import re
import subprocess
import sys
from datetime import datetime

ACL_CONTAINER = 'aclbench-acl-1'
K6_CONTAINER = 'aclbench-k6'
K6_CPUSET_CORES = 4
TOXIPROXY_CONTAINER = 'aclbench-toxiproxy-1'
TOXIPROXY_CPUSET_CORES = 1
CPU_WARNING_SHARE = 0.8
DEFAULT_DURATION = '60s'
MIB = 1024 * 1024
JFR_EVENTS = 'jdk.GCHeapSummary,jdk.GarbageCollection,jdk.GCReferenceStatistics'
ENCODING_SCENARIOS = ['encoding_1role', 'encoding_2roles', 'encoding_3roles']

# The k6 scenario measured by each benchmark scenario: churn, churn2 and scaleout measure their warm phase.
MEASURED_SCENARIO = {'cold': 'cold', 'warm': 'warm', 'churn': 'warm', 'churn2': 'warm', 'scaleout': 'warm'}
# The k6 scenarios whose requests caused the database work of a benchmark scenario. The warm-up of the fixed-rate
# scenarios is a k6 run of its own, before the database measures start.
LOAD_SCENARIOS = {'cold': ['cold'], 'warm': ['warm']}
DEFAULT_CHURN_INTERVAL = '5s'
CHURN_SCENARIOS = ('churn', 'churn2')


def main(run_dir: str) -> None:
    summary = summarize(run_dir)
    for warning in summary['warnings']:
        print(f'warning: {warning}', file=sys.stderr)
    print(f'summary: {os.path.join(run_dir, "summary.json")}')


def summarize(run_dir: str) -> dict:
    meta = read_json(run_dir, 'meta.json')
    warnings = []
    jfr_events = read_flight_recording(run_dir, warnings)
    scenarios = {}
    for name in scenario_names(run_dir):
        scenarios[name] = scenario_summary(run_dir, name, meta, jfr_events, warnings)
    summary = {'meta': meta, 'warnings': warnings, 'scenarios': scenarios}
    with open(os.path.join(run_dir, 'summary.json'), 'w', encoding='utf-8') as stream:
        json.dump(summary, stream, indent=2)
        stream.write('\n')
    return summary


def scenario_names(run_dir: str) -> list:
    """The scenarios of the run, in the order they ran."""
    windows = glob.glob(os.path.join(run_dir, 'window-*.json'))
    names = [os.path.basename(path)[len('window-'):-len('.json')] for path in windows]
    return sorted(names, key=lambda name: read_json(run_dir, f'window-{name}.json')['start'])


def scenario_summary(run_dir: str, name: str, meta: dict, jfr_events: list | None, warnings: list) -> dict:
    k6_summary = read_json(run_dir, f'k6-{name}.json')
    window = read_json(run_dir, f'window-{name}.json')
    samples = read_json(run_dir, f'stats-{name}.json')
    result = {
        'http': None, 'db': None, 'gc': None,
        'aclCpuMeanPct': cpu_mean(samples, ACL_CONTAINER),
        'k6CpuMaxPct': cpu_max(samples, K6_CONTAINER),
        'toxiproxyCpuMaxPct': cpu_max(samples, TOXIPROXY_CONTAINER),
    }
    if name.startswith('encoding'):
        result['encoding'] = encoding_stats(k6_summary)
        requests = sum(stats['requests'] for stats in result['encoding'].values())
    else:
        measured = MEASURED_SCENARIO[name]
        result['http'] = http_stats(k6_summary, measured, measured_seconds(meta, measured))
        requests = sum(metric(k6_summary, f'http_reqs{{scenario:{load}}}').get('count', 0) for load in LOAD_SCENARIOS[measured])
        warnings.extend(load_warnings(name, k6_summary, measured))
        warnings.extend(churn_warnings(name, k6_summary, meta))
    result['db'] = db_stats(read_json(run_dir, f'db-{name}.json'), requests)
    if jfr_events is not None:
        result['gc'] = gc_stats(jfr_events, window['start'], window['end'])
    cpu_warnings = [k6_cpu_warning(samples, k6_cores(meta)), toxiproxy_cpu_warning(samples, toxiproxy_cores(meta))]
    warnings.extend(f'{name}: {warning}' for warning in cpu_warnings if warning is not None)
    return result


def http_stats(k6_summary: dict, scenario: str, duration_s: float | None = None) -> dict:
    """Latency of the access requests of a k6 scenario, and its throughput, errors and bytes received.

    k6 computes the rate of a submetric over the whole test, warm-up included: the throughput divides the
    count by the duration of the scenario instead. Without a duration, the test duration applies.
    """
    latency = metric(k6_summary, f'http_req_duration{{scenario:{scenario},kind:access}}')
    requests = metric(k6_summary, f'http_reqs{{scenario:{scenario}}}')
    seconds = duration_s if duration_s else k6_summary['state']['testRunDurationMs'] / 1000
    return {
        'p50': latency.get('med'),
        'p95': latency.get('p(95)'),
        'p99': latency.get('p(99)'),
        'avg': latency.get('avg'),
        'rps': requests.get('count', 0) / seconds,
        'errorRate': metric(k6_summary, f'http_req_failed{{scenario:{scenario}}}').get('rate'),
        'dataReceivedBytes': metric(k6_summary, f'data_received{{scenario:{scenario}}}').get('count'),
    }


def measured_seconds(meta: dict, scenario: str) -> float | None:
    """The duration of a fixed-rate phase. A cold pass has none: it takes the time its requests take."""
    if scenario == 'cold':
        return None
    return duration_seconds(meta.get('k6', {}).get('DURATION', DEFAULT_DURATION))


def duration_seconds(duration: str) -> float:
    match = re.fullmatch(r'(?:(\d+)m)?(?:(\d+)s)?', duration)
    if match is None or not duration:
        raise ValueError(f'unsupported duration: {duration}')
    return int(match.group(1) or 0) * 60 + int(match.group(2) or 0)


def encoding_stats(k6_summary: dict) -> dict:
    """For users with one, two and three roles: latency, bytes on the wire and decoded bytes per response."""
    stats = {}
    for scenario in ENCODING_SCENARIOS:
        latency = metric(k6_summary, f'http_req_duration{{scenario:{scenario},kind:access}}')
        requests = latency.get('count', 0)
        received = metric(k6_summary, f'data_received{{scenario:{scenario}}}').get('count', 0)
        stats[scenario] = {
            'requests': requests,
            'p50': latency.get('med'),
            'p99': latency.get('p(99)'),
            'wireBytesPerRequest': received / requests if requests else None,
            'decodedBytesPerRequest': metric(k6_summary, f'decoded_body_bytes{{scenario:{scenario}}}').get('avg'),
        }
    return stats


def load_warnings(name: str, k6_summary: dict, scenario: str) -> list:
    warnings = []
    dropped = metric(k6_summary, f'dropped_iterations{{scenario:{scenario}}}').get('count', 0)
    if dropped:
        warnings.append(f'{name}: {dropped} iterations dropped: the service did not keep up with the rate')
    error_rate = metric(k6_summary, f'http_req_failed{{scenario:{scenario}}}').get('rate') or 0
    if error_rate:
        warnings.append(f'{name}: {error_rate:.2%} of the requests failed')
    return warnings


def churn_warnings(name: str, k6_summary: dict, meta: dict) -> list:
    """Churn measures warm when its rule updates fail or do not run: the caches are not evicted."""
    if name not in CHURN_SCENARIOS:
        return []
    k6_settings = meta.get('k6', {})
    duration = duration_seconds(k6_settings.get('DURATION', DEFAULT_DURATION))
    interval = duration_seconds(k6_settings.get('CHURN_INTERVAL', DEFAULT_CHURN_INTERVAL))
    expected = int(duration // interval)
    updates = metric(k6_summary, 'http_reqs{scenario:updater}').get('count', 0)
    failed = metric(k6_summary, 'http_req_failed{scenario:updater}').get('rate') or 0
    warnings = []
    if failed:
        warnings.append(f'{name}: {failed:.0%} of the rule updates failed: the caches may not have been evicted')
    if updates < expected - 1:
        warnings.append(f'{name}: {updates} rule updates ran, {expected} expected')
    return warnings


def metric(k6_summary: dict, name: str) -> dict:
    return k6_summary['metrics'].get(name, {}).get('values', {})


def db_stats(db: dict, requests: int) -> dict:
    """Database work of a scenario, in total and per authorization request."""
    return {
        'calls': db['calls'],
        'totalExecTimeMs': db['totalExecTimeMs'],
        'txBytes': db['txBytes'],
        'callsPerRequest': db['calls'] / requests if requests else None,
        'bytesPerRequest': db['txBytes'] / requests if requests else None,
    }


def gc_stats(jfr_events: list, start_ms: int, end_ms: int) -> dict:
    """The collections between start and end: their pauses, the soft references cleared, and the heap left."""
    in_window = [event for event in jfr_events if start_ms <= event_time_ms(event) <= end_ms]
    collections = of_type(in_window, 'jdk.GarbageCollection')
    soft_references = [event for event in of_type(in_window, 'jdk.GCReferenceStatistics') if event['values']['type'] == 'Soft reference']
    heap_after = [event['values']['heapUsed'] / MIB for event in sorted(of_type(in_window, 'jdk.GCHeapSummary'), key=event_time_ms) if event['values']['when'] == 'After GC']
    return {
        'count': len(collections),
        'pauseMs': sum(duration_ms(event['values']['sumOfPauses']) for event in collections),
        'softRefsCleared': sum(event['values']['count'] for event in soft_references),
        'heapAfterGcMaxMb': max(heap_after) if heap_after else None,
        'heapAfterGcLastMb': heap_after[-1] if heap_after else None,
    }


def of_type(events: list, event_type: str) -> list:
    return [event for event in events if event['type'] == event_type]


def event_time_ms(event: dict) -> int:
    """jfr prints times with nanoseconds and the offset of the recording machine."""
    match = re.fullmatch(r'(.*T\d\d:\d\d:\d\d)(?:\.(\d+))?(Z|[+-]\d\d:\d\d)', event['values']['startTime'])
    if match is None:
        raise ValueError(f'unsupported time: {event["values"]["startTime"]}')
    fraction = (match.group(2) or '0')[:6].ljust(6, '0')
    offset = '+00:00' if match.group(3) == 'Z' else match.group(3)
    moment = datetime.fromisoformat(f'{match.group(1)}.{fraction}{offset}')
    return int(moment.timestamp() * 1000)


def duration_ms(duration: str) -> float:
    match = re.fullmatch(r'PT(?:(\d+)H)?(?:(\d+)M)?(?:([\d.]+)S)?', duration)
    if match is None:
        raise ValueError(f'unsupported duration: {duration}')
    hours, minutes, seconds = (float(group or 0) for group in match.groups())
    return (hours * 3600 + minutes * 60 + seconds) * 1000


def k6_cpu_warning(samples: list, k6_cores: int) -> str | None:
    """A load generator close to its CPU limit measures itself instead of the service."""
    highest = cpu_max(samples, K6_CONTAINER)
    if not is_near_limit(highest, k6_cores):
        return None
    return f'k6 used {highest:.0f}% CPU, above {CPU_WARNING_SHARE:.0%} of {cores_phrase(k6_cores)}: latency may reflect the load generator'


def toxiproxy_cpu_warning(samples: list, cores: int) -> str | None:
    """A proxy close to its CPU limit delays the database responses beyond the latency of the run."""
    highest = cpu_max(samples, TOXIPROXY_CONTAINER)
    if not is_near_limit(highest, cores):
        return None
    return f'Toxiproxy used {highest:.0f}% CPU, above {CPU_WARNING_SHARE:.0%} of {cores_phrase(cores)}: it may delay the database responses'


def is_near_limit(highest: float | None, cores: int) -> bool:
    return highest is not None and highest > cores * 100 * CPU_WARNING_SHARE


def cores_phrase(cores: int) -> str:
    return '1 core' if cores == 1 else f'{cores} cores'


def cpu_max(samples: list, container: str) -> float | None:
    values = cpu_values(samples, container)
    return max(values) if values else None


def cpu_mean(samples: list, container: str) -> float | None:
    values = cpu_values(samples, container)
    return sum(values) / len(values) if values else None


def cpu_values(samples: list, container: str) -> list:
    values = [cpu_percent(sample['cpu']) for sample in samples if sample['name'] == container]
    return [value for value in values if value is not None]


def cpu_percent(value: str) -> float | None:
    try:
        return float(value.rstrip('%'))
    except ValueError:
        return None


def k6_cores(meta: dict) -> int:
    """The cores of the k6 container: its cpuset, or the whole host."""
    return K6_CPUSET_CORES if meta.get('cpuset') else os.cpu_count()


def toxiproxy_cores(meta: dict) -> int:
    return TOXIPROXY_CPUSET_CORES if meta.get('cpuset') else os.cpu_count()


def read_flight_recording(run_dir: str, warnings: list) -> list | None:
    path = os.path.join(run_dir, 'jfr', 'acl.jfr')
    if not os.path.isfile(path) or os.path.getsize(path) == 0:
        warnings.append('no flight recording: the GC numbers are missing')
        return None
    printed = subprocess.run(['jfr', 'print', '--json', '--events', JFR_EVENTS, path], check=True, capture_output=True, text=True)
    return json.loads(printed.stdout)['recording']['events']


def read_json(run_dir: str, name: str):
    with open(os.path.join(run_dir, name), encoding='utf-8') as stream:
        return json.load(stream)


if __name__ == '__main__':
    main(sys.argv[1])
