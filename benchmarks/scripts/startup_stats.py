# (c) 2026 Open Source Geospatial Foundation - all rights reserved
# This code is licensed under the GPL 2.0 license, available at the root
# application directory.

"""Reads the startup measures of the ACL service.

Usage:
  python3 startup_stats.py line --mode <aot mode> --run <n> --healthy-ms <ms> --first-request-ms <ms> --mem <usage>
      reads the container log on stdin and prints one JSON line for startup.jsonl
  python3 startup_stats.py table <startup.jsonl>
      prints a Markdown table of the starts, by AOT mode
"""

import argparse
import json
import re
import sys

from compare import median_min_max

STARTED = re.compile(r'Started \S+ in ([\d.]+) seconds \(process running for ([\d.]+)\)')
MEMORY = re.compile(r'([\d.]+)\s*([KMG]i?B|B)')
MIB_PER_UNIT = {
    'B': 1 / 1024**2,
    'KiB': 1 / 1024,
    'MiB': 1,
    'GiB': 1024,
    'kB': 1e3 / 1024**2,
    'KB': 1e3 / 1024**2,
    'MB': 1e6 / 1024**2,
    'GB': 1e9 / 1024**2,
}
TABLE_COLUMNS = [
    ('healthy s', 'healthyMs', 1e-3),
    ('spring started s', 'springStartedSeconds', 1),
    ('first request ms', 'firstRequestMs', 1),
    ('memory MB', 'memoryMb', 1),
]


def main(argv: list) -> None:
    args = parse_args(argv)
    if args.command == 'line':
        print(json.dumps(startup_line(args, sys.stdin.read())))
    else:
        with open(args.jsonl, encoding='utf-8') as stream:
            print(startup_table([json.loads(line) for line in stream if line.strip()]), end='')


def parse_args(argv: list) -> argparse.Namespace:
    parser = argparse.ArgumentParser(description='Reads the startup measures of the ACL service.')
    commands = parser.add_subparsers(dest='command', required=True)
    line = commands.add_parser('line')
    line.add_argument('--mode', required=True)
    line.add_argument('--run', type=int, required=True)
    line.add_argument('--healthy-ms', type=int, required=True)
    line.add_argument('--first-request-ms', type=float, required=True)
    line.add_argument('--mem', required=True)
    table = commands.add_parser('table')
    table.add_argument('jsonl')
    return parser.parse_args(argv)


def startup_line(args: argparse.Namespace, log: str) -> dict:
    spring_started, process_running = parse_started_line(log)
    return {
        'aotMode': args.mode,
        'run': args.run,
        'healthyMs': args.healthy_ms,
        'springStartedSeconds': spring_started,
        'processRunningSeconds': process_running,
        'firstRequestMs': args.first_request_ms,
        'memoryMb': parse_mem_usage(args.mem),
    }


def parse_started_line(log: str) -> tuple:
    """The seconds of Spring's startup line: application started, and process running."""
    match = STARTED.search(log)
    if match is None:
        raise ValueError('the log has no "Started ... in X seconds (process running for Y)" line')
    return float(match.group(1)), float(match.group(2))


def parse_mem_usage(value: str) -> float:
    """The memory used by a container in MiB, from a docker stats value such as 512.3MiB / 2GiB."""
    used = value.split('/')[0].strip()
    match = MEMORY.fullmatch(used)
    if match is None:
        raise ValueError(f'unsupported memory usage: {value}')
    return round(float(match.group(1)) * MIB_PER_UNIT[match.group(2)], 1)


def startup_table(lines: list) -> str:
    header = '| aot mode | runs | ' + ' | '.join(label for label, _, _ in TABLE_COLUMNS) + ' |'
    rows = [header, '|' + '---|' * (len(TABLE_COLUMNS) + 2)]
    for mode in in_order(line['aotMode'] for line in lines):
        starts = [line for line in lines if line['aotMode'] == mode]
        cells = [cell([start[key] * scale for start in starts]) for _, key, scale in TABLE_COLUMNS]
        rows.append(f'| {mode} | {len(starts)} | ' + ' | '.join(cells) + ' |')
    return '\n'.join(rows) + '\n'


def cell(values: list) -> str:
    middle, lowest, highest = median_min_max(values)
    return f'{middle:.1f} ({lowest:.1f} to {highest:.1f})'


def in_order(items) -> list:
    seen = []
    for item in items:
        if item not in seen:
            seen.append(item)
    return seen


if __name__ == '__main__':
    main(sys.argv[1:])
