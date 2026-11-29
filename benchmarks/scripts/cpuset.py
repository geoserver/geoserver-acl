# (c) 2026 Open Source Geospatial Foundation - all rights reserved
# This code is licensed under the GPL 2.0 license, available at the root
# application directory.

"""Prints the CPU set of a container with the CPUs of a Kubernetes pod: both hardware threads of each physical
core. A CPU of a pod is one hardware thread, and two threads share a physical core.

Usage: python3 cpuset.py <cpus>

The threads come from the first physical cores of the host, in the order of their CPU numbers.
"""

import os
import re
import sys

SYSFS_CPUS = '/sys/devices/system/cpu'
THREADS_PER_CORE = 2


def main(argv: list) -> None:
    print(sibling_cpuset(int(argv[0])))


def sibling_cpuset(cpus: int, sysfs_cpus: str = SYSFS_CPUS) -> str:
    """The hardware threads of the first cpus / 2 physical cores, as a cpuset list such as 0-3,16-19."""
    if cpus < THREADS_PER_CORE or cpus % THREADS_PER_CORE:
        raise ValueError(f'the CPUs must be a multiple of {THREADS_PER_CORE}, the threads of a core: {cpus}')
    threads = []
    for cpu in host_cpus(sysfs_cpus):
        if len(threads) == cpus:
            break
        if cpu not in threads:
            threads.extend(core_threads(sysfs_cpus, cpu))
    if len(threads) < cpus:
        raise ValueError(f'the host has {len(threads)} hardware threads, fewer than {cpus}')
    return cpu_list(sorted(threads))


def host_cpus(sysfs_cpus: str) -> list:
    names = [name for name in os.listdir(sysfs_cpus) if re.fullmatch(r'cpu\d+', name)]
    return sorted(int(name[len('cpu'):]) for name in names)


def core_threads(sysfs_cpus: str, cpu: int) -> list:
    with open(os.path.join(sysfs_cpus, f'cpu{cpu}', 'topology', 'thread_siblings_list'), encoding='utf-8') as stream:
        threads = parse_cpu_list(stream.read().strip())
    if len(threads) != THREADS_PER_CORE:
        raise ValueError(f'cpu{cpu} has {len(threads)} hardware threads, expected {THREADS_PER_CORE}: is SMT off?')
    return threads


def parse_cpu_list(text: str) -> list:
    """The CPUs of a list such as 0,16 or 0-1."""
    cpus = []
    for part in text.split(','):
        first, _, last = part.partition('-')
        cpus.extend(range(int(first), int(last or first) + 1))
    return cpus


def cpu_list(cpus: list) -> str:
    """Sorted CPUs as ranges, such as 0-3,16-19."""
    ranges = []
    for cpu in cpus:
        if ranges and ranges[-1][1] == cpu - 1:
            ranges[-1][1] = cpu
        else:
            ranges.append([cpu, cpu])
    return ','.join(str(first) if first == last else f'{first}-{last}' for first, last in ranges)


if __name__ == '__main__':
    main(sys.argv[1:])
