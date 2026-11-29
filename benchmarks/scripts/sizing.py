# (c) 2026 Open Source Geospatial Foundation - all rights reserved
# This code is licensed under the GPL 2.0 license, available at the root
# application directory.

"""Renders the sizing runs of a session as Markdown tables: the knee of each pod size, then each scenario.

Usage: python3 sizing.py <session directory>

The session directory is written by run-sizing.sh: one directory per profile, with its profile.json, the
rates.json of its calibration and the summary.json of each run. Values read as the median over the runs,
with the minimum and maximum.
"""

import glob
import json
import os
import sys

from compare import cell, in_order, values_at

PROFILE_HEADER = '| CPUs | memory | db latency ms | pool |'
# column label, path in the scenario summary, scale
SCENARIO_COLUMNS = [
    ('requests/s', ('http', 'rps'), 1),
    ('p50 ms', ('http', 'p50'), 1),
    ('p99 ms', ('http', 'p99'), 1),
    ('errors %', ('http', 'errorRate'), 100),
    ('db calls/request', ('db', 'callsPerRequest'), 1),
    ('GC pauses ms', ('gc', 'pauseMs'), 1),
    ('acl CPU mean %', ('aclCpuMeanPct',), 1),
]


def main(argv: list) -> None:
    print(render(argv[0]), end='')


def render(session_dir: str) -> str:
    profiles = load_profiles(session_dir)
    sections = ['### Knees\n\n' + knee_table(profiles)]
    for scenario in in_order(name for profile in profiles for summary in profile['summaries'] for name in summary['scenarios']):
        sections.append(f'### {scenario}\n\n' + scenario_table(profiles, scenario))
    return '\n\n'.join(sections) + '\n'


def load_profiles(session_dir: str) -> list:
    """The profiles of the session, in the order they ran."""
    profiles = [load_profile(path) for path in glob.glob(os.path.join(session_dir, '*', 'profile.json'))]
    return sorted(profiles, key=lambda profile: profile['index'])


def load_profile(profile_path: str) -> dict:
    directory = os.path.dirname(profile_path)
    profile = read_json(profile_path)
    profile['knee'] = read_knee(directory, profile['size'])
    summaries = sorted(glob.glob(os.path.join(directory, 'run-*', '*', 'summary.json')))
    profile['summaries'] = [read_json(path) for path in summaries]
    return profile


def read_knee(directory: str, size: str) -> float | None:
    """The knee of the calibration, missing when it failed."""
    path = os.path.join(directory, 'rates.json')
    if not os.path.isfile(path):
        return None
    return read_json(path).get(size, {}).get('knee')


def knee_table(profiles: list) -> str:
    header = f'{PROFILE_HEADER} knee requests/s | runs |\n|---|---|---|---|---|---|'
    rows = []
    for profile in profiles:
        knee = f'{profile["knee"]:.1f}' if profile['knee'] is not None else 'n/a'
        rows.append(f'{profile_cells(profile)} {knee} | {len(profile["summaries"])} |')
    return '\n'.join([header] + rows)


def scenario_table(profiles: list, scenario: str) -> str:
    labels = ' | '.join(label for label, _, _ in SCENARIO_COLUMNS)
    separator = '|---' * (4 + len(SCENARIO_COLUMNS)) + '|'
    rows = []
    for profile in profiles:
        if not any(scenario in summary['scenarios'] for summary in profile['summaries']):
            continue
        cells = ' | '.join(cell(values_at(profile['summaries'], scenario, path, scale)) for _, path, scale in SCENARIO_COLUMNS)
        rows.append(f'{profile_cells(profile)} {cells} |')
    return '\n'.join([f'{PROFILE_HEADER} {labels} |', separator] + rows)


def profile_cells(profile: dict) -> str:
    return f'| {profile["cpus"]} | {profile["memory"]} | {profile["dbLatencyMs"]} | {profile["pgPoolMax"]} |'


def read_json(path: str):
    with open(path, encoding='utf-8') as stream:
        return json.load(stream)


if __name__ == '__main__':
    main(sys.argv[1:])
