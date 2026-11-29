# (c) 2026 Open Source Geospatial Foundation - all rights reserved
# This code is licensed under the GPL 2.0 license, available at the root
# application directory.

"""Finds the knee of a calibration run: the highest rate the service sustains before latency or errors rise.

Usage: python3 calibrate.py <k6 json output> --size <size> --tag <tag> --image <image id>
                            --rates <rates.json> --output <updated rates.json>
                            [--stages <count>] [--stages-output <stages.json>]

The k6 output is the JSON lines of k6 run --out json, plain or gzipped. The ramp has stages of 30 s, each at
1.25 times the rate of the previous one. The knee is the rate of the last stage before the first stage
failing one of the limits below.
"""

import argparse
import gzip
import json
import math
import re
import sys
from dataclasses import asdict, dataclass, field
from datetime import date, datetime

SCENARIO = 'calibrate'
STAGE_SECONDS = 30
STAGES = 20
MAX_ERROR_RATE = 0.01
MAX_DROPPED_RATE = 0.01
MAX_P99_GROWTH = 4


@dataclass(frozen=True)
class StageStats:
    rate: float
    p99_ms: float | None
    error_rate: float
    dropped_rate: float


@dataclass
class Bucket:
    requests: int = 0
    access_durations: list = field(default_factory=list)
    failed: float = 0
    checked: int = 0
    iterations: int = 0
    dropped: int = 0


def main(argv: list) -> None:
    args = parse_args(argv)
    stages = stage_stats(args.k6_output, STAGE_SECONDS, args.stages)
    print_stages(stages)
    knee = find_knee(stages)
    if len(stages) == args.stages and is_good(stages[-1], stages[0].p99_ms):
        print(f'warning: the last stage still passes: the knee is above {knee:.1f} requests/s', file=sys.stderr)
    print(f'knee: {knee:.1f} requests/s')
    write_rates(args, knee)
    if args.stages_output:
        with open(args.stages_output, 'w', encoding='utf-8') as stream:
            json.dump([asdict(stage) for stage in stages], stream, indent=2)


def parse_args(argv: list) -> argparse.Namespace:
    parser = argparse.ArgumentParser(description='Finds the knee of a calibration run.')
    parser.add_argument('k6_output')
    parser.add_argument('--stages', type=int, default=STAGES)
    parser.add_argument('--size', required=True)
    parser.add_argument('--tag', required=True)
    parser.add_argument('--image', required=True)
    parser.add_argument('--rates', required=True)
    parser.add_argument('--output', required=True)
    parser.add_argument('--stages-output')
    return parser.parse_args(argv)


def stage_stats(k6_json_lines_path: str, stage_seconds: int, stages: int | None = None) -> list:
    """Statistics of each stage of the calibration scenario, from the time of its first point.

    The points after the last stage come from requests still running at the end: they are left out.
    """
    start = first_point_time(k6_json_lines_path)
    buckets = {}
    for point in scenario_points(k6_json_lines_path):
        index = int((point_time(point) - start) // stage_seconds)
        if stages is None or index < stages:
            add_point(buckets.setdefault(index, Bucket()), point)
    return [stats_of(buckets[index], stage_seconds) for index in sorted(buckets)]


def first_point_time(path: str) -> float:
    return min((point_time(point) for point in scenario_points(path)), default=0.0)


def scenario_points(path: str):
    opener = gzip.open if path.endswith('.gz') else open
    with opener(path, 'rt', encoding='utf-8') as stream:
        for line in stream:
            point = json.loads(line)
            if point.get('type') == 'Point' and (point['data'].get('tags') or {}).get('scenario') == SCENARIO:
                yield point


def point_time(point: dict) -> float:
    """Seconds since the epoch. k6 prints times with nanoseconds."""
    match = re.fullmatch(r'(.*T\d\d:\d\d:\d\d)(?:\.(\d+))?(Z|[+-]\d\d:\d\d)', point['data']['time'])
    if match is None:
        raise ValueError(f'unsupported time: {point["data"]["time"]}')
    fraction = (match.group(2) or '0')[:6].ljust(6, '0')
    offset = '+00:00' if match.group(3) == 'Z' else match.group(3)
    return datetime.fromisoformat(f'{match.group(1)}.{fraction}{offset}').timestamp()


def add_point(bucket: Bucket, point: dict) -> None:
    metric = point['metric']
    value = point['data']['value']
    tags = point['data'].get('tags') or {}
    if metric == 'http_reqs':
        bucket.requests += 1
    elif metric == 'http_req_duration' and tags.get('kind') == 'access':
        bucket.access_durations.append(value)
    elif metric == 'http_req_failed':
        bucket.failed += value
        bucket.checked += 1
    elif metric == 'iterations':
        bucket.iterations += 1
    elif metric == 'dropped_iterations':
        bucket.dropped += value


def stats_of(bucket: Bucket, stage_seconds: int) -> StageStats:
    started = bucket.iterations + bucket.dropped
    return StageStats(
        rate=bucket.requests / stage_seconds,
        p99_ms=percentile(bucket.access_durations, 0.99),
        error_rate=bucket.failed / bucket.checked if bucket.checked else 0,
        dropped_rate=bucket.dropped / started if started else 0,
    )


def percentile(values: list, fraction: float) -> float | None:
    """Linear interpolation between the closest ranks, as k6 computes its percentiles."""
    if not values:
        return None
    ordered = sorted(values)
    position = fraction * (len(ordered) - 1)
    lower = math.floor(position)
    upper = math.ceil(position)
    return ordered[lower] + (ordered[upper] - ordered[lower]) * (position - lower)


def find_knee(stages: list) -> float:
    """The rate of the last stage before the first one with errors, dropped iterations or a high p99."""
    if not stages or not is_good(stages[0], stages[0].p99_ms):
        raise ValueError(f'the first stage of the ramp already fails: {stages[0] if stages else "no stages"}')
    first_p99 = stages[0].p99_ms
    knee = stages[0].rate
    for stage in stages[1:]:
        if not is_good(stage, first_p99):
            break
        knee = stage.rate
    return knee


def is_good(stage: StageStats, first_p99: float | None) -> bool:
    return (
        stage.error_rate < MAX_ERROR_RATE
        and stage.dropped_rate < MAX_DROPPED_RATE
        and stage.p99_ms is not None
        and first_p99 is not None
        and stage.p99_ms <= MAX_P99_GROWTH * first_p99
    )


def print_stages(stages: list) -> None:
    print('stage  requests/s  p99 ms  errors  dropped')
    for index, stage in enumerate(stages):
        p99 = f'{stage.p99_ms:.1f}' if stage.p99_ms is not None else 'n/a'
        print(f'{index:5d}  {stage.rate:10.1f}  {p99:>6}  {stage.error_rate:6.2%}  {stage.dropped_rate:7.2%}')


def write_rates(args: argparse.Namespace, knee: float) -> None:
    try:
        with open(args.rates, encoding='utf-8') as stream:
            rates = json.load(stream)
    except FileNotFoundError:
        rates = {}
    rates[args.size] = {'knee': round(knee, 1), 'calibratedOn': args.tag, 'imageDigest': args.image, 'date': date.today().isoformat()}
    with open(args.output, 'w', encoding='utf-8') as stream:
        json.dump(dict(sorted(rates.items())), stream, indent=2)
        stream.write('\n')


if __name__ == '__main__':
    main(sys.argv[1:])
