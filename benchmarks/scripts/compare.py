# (c) 2026 Open Source Geospatial Foundation - all rights reserved
# This code is licensed under the GPL 2.0 license, available at the root
# application directory.

"""Compares the summaries of baseline runs with those of candidate runs, as Markdown tables.

Usage: python3 compare.py <baseline run directory>... -- <candidate run directory>...

Each directory holds the summary.json written by summarize.py. Values read as the median over the runs,
with the minimum and maximum.
"""

import json
import os
import statistics
import sys

# metric label, path in the scenario summary, scale
ROWS = [
    ('p50 ms', ('http', 'p50'), 1),
    ('p95 ms', ('http', 'p95'), 1),
    ('p99 ms', ('http', 'p99'), 1),
    ('requests/s', ('http', 'rps'), 1),
    ('errors %', ('http', 'errorRate'), 100),
    ('MB received', ('http', 'dataReceivedBytes'), 1e-6),
]
ENCODING_ROWS = [
    (f'{label}, {roles}', ('encoding', scenario, key), scale)
    for scenario, roles in (('encoding_1role', '1 role'), ('encoding_2roles', '2 roles'), ('encoding_3roles', '3 roles'))
    for label, key, scale in (
        ('p50 ms', 'p50', 1),
        ('wire KB', 'wireBytesPerRequest', 1e-3),
        ('decoded KB', 'decodedBytesPerRequest', 1e-3),
    )
]
RUN_SETTINGS = (
    'commit', 'rate', 'dbLatencyMs', 'dbBandwidthKbps', 'cpuset', 'aclCpuset', 'aclMemory', 'aclCpus', 'pgPoolMax',
    'jfr', 'k6',
)
RESOURCE_ROWS = [
    ('db calls/request', ('db', 'callsPerRequest'), 1),
    ('db KB/request', ('db', 'bytesPerRequest'), 1e-3),
    ('db time ms', ('db', 'totalExecTimeMs'), 1),
    ('GC pauses ms', ('gc', 'pauseMs'), 1),
    ('soft refs cleared', ('gc', 'softRefsCleared'), 1),
    ('heap after GC max MB', ('gc', 'heapAfterGcMaxMb'), 1),
    ('acl CPU mean %', ('aclCpuMeanPct',), 1),
    ('k6 CPU max %', ('k6CpuMaxPct',), 1),
    ('Toxiproxy CPU max %', ('toxiproxyCpuMaxPct',), 1),
]


def main(argv: list) -> None:
    if '--' not in argv:
        raise SystemExit('usage: compare.py <baseline run directory>... -- <candidate run directory>...')
    separator = argv.index('--')
    baseline = [load_summary(path) for path in argv[:separator]]
    candidate = [load_summary(path) for path in argv[separator + 1:]]
    check_digests(baseline)
    check_digests(candidate)
    check_settings(baseline + candidate)
    print(render(baseline, candidate), end='')


def load_summary(run_dir: str) -> dict:
    with open(os.path.join(run_dir, 'summary.json'), encoding='utf-8') as stream:
        return json.load(stream)


def median_min_max(values: list) -> tuple:
    return statistics.median(values), min(values), max(values)


def check_digests(summaries: list) -> None:
    """Runs of one label must use one image: a stale or retagged image would mix versions."""
    digests_by_label = {}
    for summary in summaries:
        meta = summary['meta']
        digests_by_label.setdefault(meta['label'], set()).add(meta['imageDigest'])
    for label, digests in digests_by_label.items():
        if len(digests) > 1:
            raise ValueError(f'the runs of {label} used different images: {", ".join(sorted(digests))}')


def check_settings(summaries: list) -> None:
    """Runs of one size must share the harness commit and the settings of the run, or they measure different things."""
    differing_by_size = {}
    for size in in_order(summary['meta']['size'] for summary in summaries):
        metas = [summary['meta'] for summary in summaries if summary['meta']['size'] == size]
        differing = [name for name in RUN_SETTINGS if len({json.dumps(meta.get(name), sort_keys=True) for meta in metas}) > 1]
        if differing:
            differing_by_size[size] = differing
    if differing_by_size:
        details = '; '.join(f'{size}: {", ".join(names)}' for size, names in differing_by_size.items())
        raise ValueError(f'the runs to compare differ in their settings: {details}')


def render(baseline: list, candidate: list) -> str:
    baseline_label = baseline[0]['meta']['label']
    candidate_label = candidate[0]['meta']['label']
    sections = []
    for size in in_order(summary['meta']['size'] for summary in baseline + candidate):
        for scenario in in_order(name for summary in baseline + candidate for name in summary['scenarios']):
            rows = table_rows(of_size(baseline, size), of_size(candidate, size), scenario)
            if rows:
                header = f'| metric | {baseline_label} | {candidate_label} | change |\n|---|---|---|---|'
                sections.append(f'### {size}: {scenario}\n\n{header}\n' + '\n'.join(rows))
    warnings = warning_lines(baseline + candidate)
    if warnings:
        sections.append('### Warnings\n\n' + '\n'.join(warnings))
    return '\n\n'.join(sections) + '\n'


def table_rows(baseline: list, candidate: list, scenario: str) -> list:
    rows = []
    for label, path, scale in rows_of(scenario):
        before = values_at(baseline, scenario, path, scale)
        after = values_at(candidate, scenario, path, scale)
        if before or after:
            rows.append(f'| {label} | {cell(before)} | {cell(after)} | {change(before, after)} |')
    return rows


def rows_of(scenario: str) -> list:
    if scenario.startswith('encoding'):
        return ENCODING_ROWS + RESOURCE_ROWS
    return ROWS + RESOURCE_ROWS


def values_at(summaries: list, scenario: str, path: tuple, scale: float) -> list:
    values = []
    for summary in summaries:
        value = summary['scenarios'].get(scenario)
        for key in path:
            value = value.get(key) if isinstance(value, dict) else None
        if value is not None:
            values.append(value * scale)
    return values


def cell(values: list) -> str:
    if not values:
        return 'n/a'
    middle, lowest, highest = median_min_max(values)
    return f'{middle:.1f} ({lowest:.1f} to {highest:.1f})'


def change(before: list, after: list) -> str:
    if not before or not after or statistics.median(before) == 0:
        return 'n/a'
    ratio = (statistics.median(after) - statistics.median(before)) / statistics.median(before)
    percent = round(ratio * 100)
    return f'{percent:+d}%'


def warning_lines(summaries: list) -> list:
    lines = []
    for summary in summaries:
        meta = summary['meta']
        for warning in summary['warnings']:
            line = f'- {meta["label"]}, {meta["size"]}: {warning}'
            if line not in lines:
                lines.append(line)
    return lines


def of_size(summaries: list, size: str) -> list:
    return [summary for summary in summaries if summary['meta']['size'] == size]


def in_order(items) -> list:
    seen = []
    for item in items:
        if item not in seen:
            seen.append(item)
    return seen


if __name__ == '__main__':
    main(sys.argv[1:])
