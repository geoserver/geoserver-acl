# Benchmarks

Repeatable before and after numbers for the ACL service and for the authorization cache of the GeoServer
plugin. Each performance change is measured against release 3.0.5 with the same data, the same requests,
pinned tools and the same resource limits.

The numbers support decisions and pull request descriptions. They are not product claims.

## Contents

| Directory | What it holds |
|---|---|
| `data/de-states/` | The 16 German federal states, the areas of the rules (see [the data](#the-data)) |
| `k6/` | The REST benchmark (`bench.ts`), the calibration ramp (`calibrate.ts`), the deployment generator (`lib/`) and the calibrated rates (`rates.json`) |
| `jmh/` | A standalone Maven project with the in-process benchmarks of the cache and of the encodings |
| `compose/` | The compose overrides of the benchmark runs |
| `scripts/` | The runners, the summaries and the comparison |

Results go to `benchmarks/target/sessions/`, ignored by git.

## Requirements

- Docker with Compose 2.
- JDK 25 on the PATH.
- Python 3.10 or later, with the standard library only.
- Network for the first run: the k6 client of the API is generated in a Node container.

## The deployment

A generator builds the rules, the admin rules and the users from a seed. The same size and seed give the same
deployment, and request number n of a run is the same request in each run.

| Size | Roles | Workspaces x layers | Users | Rules | Geometries |
|---|---|---|---|---|---|
| small | 5 | 2 x 5 | 200 | 16 | simplified to about 100 m |
| large | 20 | 10 x 5 | 2,000 | 221 | as published |

- Each role is limited to one state. The data rules hold one LIMIT rule per role and workspace, one ALLOW rule
  per role and a final DENY. The LIMIT rules of the last 20% of the workspaces clip, the others intersect.
- Half of the users have one role, 35% two and 15% three. The extra roles of a user belong to neighboring
  states when possible: the service then unions states along real borders.
- Each user sends requests from one address. User and layer popularity follow a Zipf distribution with s = 1.
- The requests mix 90% access decisions, 5% admin authorizations and 5% access summaries, over WMS GetMap, WMS
  GetFeatureInfo and WFS GetFeature.
- The requests authenticate as the `geoserver` user of the plugin and ask for gzipped JSON, as the plugin does.

## The REST benchmark

The stack runs two ACL instances, PostgreSQL behind Toxiproxy and RabbitMQ, with the limits of the compose
file of the project (2 GB and 4 CPUs for each ACL instance). Toxiproxy adds 1 ms to each database response,
about the round trip within one cloud region. Each run starts from an empty database.

| Scenario | What it measures |
|---|---|
| `cold` | One pass over 10,000 distinct keys (2,000 on the small size) right after loading: the cost of a miss |
| `warm` | A fixed request rate over the requests of a warm-up run: the cache hit path |
| `churn` | `warm` plus a rule update through the same instance every 5 s, each one evicting the caches |
| `churn2` | `warm` with the updates sent to the second instance: the evictions arrive through RabbitMQ |
| `scaleout` | `warm` spread over both instances (extended set) |
| `encoding` | 20 responses for users with one, two and three roles, as JSON and as Smile: sizes and latency |

For each scenario, a run records:

- the latency of the access decisions (p50, p95, p99), the requests per second, the failed requests and the
  bytes received, from k6;
- the statements run by PostgreSQL and the bytes sent by its container, per authorization request: database
  traffic during `warm` means the cache lost entries;
- the collections of the JVM of `acl`, their pauses, the soft references cleared and the heap left after
  each collection, from a flight recording;
- the CPU of the k6 container, to show that the load generator is not the bottleneck.

The fixed-rate scenarios run twice. A warm-up run fills the cache, then the measured run asks for the same
requests at the same rate. The database measures cover the measured run only: if the cache holds, the
database stays idle during `warm`.

The fixed-rate scenarios run at 80% of the knee in `k6/rates.json`: the highest rate sustained by 3.0.5 on
the benchmark host. `make benchmark-calibrate` measures it again. The ramp of the calibration holds each
rate for 30 s, from 20 requests per second up, each stage at 1.25 times the previous one. The knee is the
rate of the last stage before the first one with more than 1% of errors or dropped requests, or with a p99
above four times the p99 of the first stage.

A run refuses to start when the host is busy: a load average above 2 for five minutes, or other containers, a
stack left by another session among them. It stops when Toxiproxy lost its latency: the numbers would come
from a database on localhost. The comparison refuses runs made with different images of one version, or with
different settings or harness commits.

## The in-process benchmarks

`make benchmark-jmh` builds `jmh/` against one release and runs:

| Benchmark | What it measures |
|---|---|
| `CacheThroughputBenchmark` | Throughput and latency of eight threads over Zipf keys, with misses loading in 1 or 10 ms |
| `CacheEvictionBenchmark` | The latency of seven readers while a rule event empties the cache every 100 ms or 1 s |
| `CacheSlowLoadBenchmark` | What a load of 50 ms holds up: other misses of its hash bin, and evictions |
| `EncodingBenchmark` | The time to decode one decision for a small, a medium and the largest state, by encoding |

Each benchmark runs with the cache wired as in the service (a `CaffeineCacheManager`, no expiry) and as in
the plugin (soft values, 30 s of time to live). A stub stands in for the database or the REST API behind the
cache.

The run also writes `encoding-sizes.json`, the size of a decision for each state, encoding and compression,
and `cache-memory.json`, the live heap held per cached key. The memory probe runs with a 16 GB heap: a heap
close to full would clear the soft values of the cache and hide decisions.

`jmh/` is outside the Maven reactor. It imports the BOMs of the release given by `acl.version`:
`-Dacl.version=3.0.5` builds the baseline with the artifacts of the OSGeo repository, and the default
builds the snapshot installed by `make install`.

## Startup

`make benchmark-startup` starts `acl` cold five times for each AOT mode, against the small deployment
behind Toxiproxy. It records the time to healthy, Spring's start time, the latency of the first authorization
request, and the memory of the container after it.

## Sets of runs

- **Main set**, for each candidate: `cold warm churn churn2 encoding` on both sizes, 1 ms of database
  latency, 3 runs of each version, about an hour. `make benchmark-compare` runs it against 3.0.5.
- **Extended set**, on demand: 50% of the knee (`RATE_FRACTION=0.5`), 0 and 6 ms of database latency
  (`DB_LATENCY_MS`), `scaleout`, 5 runs (`RUNS=5`).
- **Sizing runs**, the input of the sizing recommendation for the pod: `make benchmark-sizing` measures the
  large size for each pod size of `SIZING_PROFILES`, as CPUs and memory: `4:4G 8:4G 8:16G` by default, where
  4 CPUs and 4 GB are the limits of the GeoServer Cloud Helm chart. Each profile gets its own knee, then
  `cold warm churn` run three times at 80% of it. `SIZING_DB_LATENCIES` and `PG_POOL_SIZES` add database
  latencies and pool sizes. `sizing.md` holds the knees and the scenarios of the profiles.

  A CPU of a Kubernetes pod is a hardware thread, and two threads share a physical core. With `CPUSET=1`, the
  sizing runs give acl both threads of its cores: 4 CPUs are cores 0 and 1 with their siblings. The main set
  gives acl 4 whole cores instead, more than a pod with 4 CPUs.

Baseline and candidate run in the same session, in turn. Results from another day are not compared: Docker,
the OS or the machine may have changed.

## Make targets

| Target | Main variables |
|---|---|
| `benchmark-rest` | `TAG` (required), `SIZE`, `SCENARIOS`, `RATE` or `RATE_FRACTION`, `DB_LATENCY_MS`, `DB_BANDWIDTH_KBPS`, `ACL_MEMORY`, `ACL_CPUS`, `PG_POOL_MAX`, `CPUSET`, `JFR`, `DURATION`, `WARMUP` |
| `benchmark-compare` | builds the image of the checkout; `RUNS`, `SIZES`, `BASELINE_TAG` and the variables of `benchmark-rest` |
| `benchmark-baseline` | 3.0.5 against itself: the run-to-run noise of the host |
| `benchmark-sizing` | `TAG`, `SIZING_PROFILES`, `SIZING_DB_LATENCIES`, `PG_POOL_SIZES`, `SCENARIOS`, `RUNS` |
| `benchmark-calibrate` | `TAG` (default 3.0.5), `SIZES`, `CPUSET` |
| `benchmark-startup` | `TAG` (required), `AOT_MODES`, `RUNS` |
| `benchmark-jmh` | `ACL_VERSION`, `JMH_ARGS` (default `-f 3 -wi 3 -i 5`), `JMH_REPORTS` |
| `benchmark-smoke` | the unit tests and short runs of the CI check |

Each script documents its variables in its header. `SESSION_DIR` sets the directory of the results,
and `HOST_CHECK=0` skips the idle check on a developer machine, whose numbers serve for trials only.

## The benchmark host

Real numbers come from a dedicated, usually idle Linux machine. Run the targets in a clone on that machine:

```bash
make benchmark-baseline CPUSET=1   # the run-to-run noise of the host, once
make benchmark-compare CPUSET=1    # the checkout against 3.0.5
```

`CPUSET=1` pins each container to its own physical cores, for a machine with 16 cores and SMT siblings N and
N+16 (see `compose/cpuset.yml`). Leave it out on another machine.

## Reading comparison.md

Each table compares the baseline and the candidate for one size and one scenario. A value reads as the median
over the runs, with the minimum and maximum in parentheses. The change column is the change of the median.

The changes of `make benchmark-baseline` show the noise of the host: a candidate change within that band
means nothing. The warnings at the end name the runs where k6 used most of its CPU, dropped requests or saw
errors: their numbers need a second look.

## The data

The geometries come from Overture Maps, release 2026-11-18.0, extracted with `data/de-states/extract.sh`.
The data comes from OpenStreetMap and is available under the Open Database License (ODbL) 1.0.
Attribution: (c) OpenStreetMap contributors, Overture Maps Foundation. See
[data/de-states/NOTICE.md](data/de-states/NOTICE.md).
