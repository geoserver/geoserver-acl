// (c) 2026 Open Source Geospatial Foundation - all rights reserved
// This code is licensed under the GPL 2.0 license, available at the root
// application directory.

/**
 * The k6 scenarios of each benchmark, and the thresholds that make k6 report each scenario and request kind
 * apart in its summary.
 */

export type ScenarioName = 'seed' | 'cold' | 'warm' | 'churn' | 'churn2' | 'scaleout' | 'encoding';

/**
 * The fixed-rate scenarios run twice: a warm-up fills the cache, then the measured run asks for the same keys.
 * The database measures cover the measured run only.
 */
export type Phase = 'warmup' | 'measure';

export const SCENARIO_NAMES: ScenarioName[] = ['seed', 'cold', 'warm', 'churn', 'churn2', 'scaleout', 'encoding'];

export interface BenchConfig {
  scenario: ScenarioName;
  phase: Phase;
  rate: number;
  duration: string;
  warmup: string;
  vus: number;
  churnInterval: string;
  coldIterations: number;
  encodingIterations: number;
}

export interface ScenarioOptions {
  executor: 'shared-iterations' | 'constant-arrival-rate';
  exec: string;
  vus?: number;
  iterations?: number;
  maxDuration?: string;
  rate?: number;
  timeUnit?: string;
  duration?: string;
  startTime?: string;
  preAllocatedVUs?: number;
  maxVUs?: number;
}

const REQUEST_KINDS = ['access', 'admin', 'summary', 'update'];

/** The encoding scenarios, for users with one, two and three roles. */
export const ENCODING_SCENARIOS = ['encoding_1role', 'encoding_2roles', 'encoding_3roles'];
const COLD_MAX_DURATION = '30m';
// Seconds of latency at the rate covered by the virtual users of a fixed-rate scenario.
const LATENCY_BUDGET_SECONDS = 2;

export function scenarioOptions(config: BenchConfig): Record<string, ScenarioOptions> {
  switch (config.scenario) {
    case 'seed':
      return { seed: { executor: 'shared-iterations', exec: 'idle', vus: 1, iterations: 1 } };
    case 'cold':
      return { cold: coldScenario(config) };
    case 'warm':
      return warmScenarios(config, 'warmRequest');
    case 'churn':
      return withUpdater(config, warmScenarios(config, 'warmRequest'), 'updateThroughAcl');
    case 'churn2':
      return withUpdater(config, warmScenarios(config, 'warmRequest'), 'updateThroughAcl2');
    case 'scaleout':
      return warmScenarios(config, 'scaleoutRequest');
    case 'encoding':
      return encodingScenarios(config);
  }
}

/**
 * One scenario per role count, running side by side. k6 tags the bytes received with the scenario and not
 * with the request tags: separate scenarios keep the bytes of each role count apart.
 */
function encodingScenarios(config: BenchConfig): Record<string, ScenarioOptions> {
  const scenarios: Record<string, ScenarioOptions> = {};
  for (const name of ENCODING_SCENARIOS) {
    scenarios[name] = { executor: 'shared-iterations', exec: 'encodingRequest', vus: 1, iterations: config.encodingIterations };
  }
  return scenarios;
}

function coldScenario(config: BenchConfig): ScenarioOptions {
  return {
    executor: 'shared-iterations',
    exec: 'coldRequest',
    vus: config.vus,
    iterations: config.coldIterations,
    maxDuration: COLD_MAX_DURATION,
  };
}

/** The warm-up, or the measured phase, at the same rate. */
function warmScenarios(config: BenchConfig, exec: string): Record<string, ScenarioOptions> {
  requireRate(config);
  if (config.phase === 'warmup') {
    return { warmup: constantRate(config, exec, config.warmup) };
  }
  return { warm: constantRate(config, exec, config.duration) };
}

/** Rule updates run during the measured phase only. */
function withUpdater(
  config: BenchConfig,
  scenarios: Record<string, ScenarioOptions>,
  exec: string,
): Record<string, ScenarioOptions> {
  if (config.phase === 'warmup') {
    return scenarios;
  }
  return { ...scenarios, updater: updaterScenario(config, exec) };
}

function constantRate(config: BenchConfig, exec: string, duration: string): ScenarioOptions {
  return {
    executor: 'constant-arrival-rate',
    exec,
    rate: config.rate,
    timeUnit: '1s',
    duration,
    preAllocatedVUs: config.vus,
    maxVUs: Math.max(config.vus, Math.ceil(config.rate * LATENCY_BUDGET_SECONDS)),
  };
}

/** One rule update per interval during the measured phase. Each update evicts the authorization caches. */
function updaterScenario(config: BenchConfig, exec: string): ScenarioOptions {
  return {
    executor: 'constant-arrival-rate',
    exec,
    rate: 1,
    timeUnit: config.churnInterval,
    duration: config.duration,
    preAllocatedVUs: 1,
    maxVUs: 1,
  };
}

function requireRate(config: BenchConfig): void {
  if (!(config.rate > 0)) {
    throw new Error(`RATE is required for the ${config.scenario} scenario`);
  }
}

export interface RampStage {
  target: number;
  duration: string;
}

/**
 * The stages of a calibration ramp: count steps, each holding its rate for stageDuration, each rate growth
 * times the previous one.
 */
export function calibrationStages(startRate: number, growth: number, count: number, stageDuration: string): RampStage[] {
  const stages: RampStage[] = [];
  for (let step = 0; step < count; step++) {
    const target = Math.round(startRate * Math.pow(growth, step));
    stages.push({ target, duration: '0s' }, { target, duration: stageDuration });
  }
  return stages;
}

/**
 * The request index of an iteration. The measured phase replays the requests of the warm-up: if the cache held
 * them, each request is a hit, and database traffic means the cache dropped entries.
 */
export function replayIndex(config: BenchConfig, scenario: string, iteration: number): number {
  if (scenario !== 'warm') {
    return iteration;
  }
  const warmupRequests = Math.max(1, config.rate * durationSeconds(config.warmup));
  return iteration % warmupRequests;
}

/**
 * Thresholds that always pass. k6 reports a submetric, such as the latency of one scenario and request kind,
 * only when a threshold names it.
 */
export function summaryThresholds(scenarios: string[]): Record<string, string[]> {
  const thresholds: Record<string, string[]> = {};
  for (const scenario of scenarios) {
    for (const kind of REQUEST_KINDS) {
      thresholds[`http_req_duration{scenario:${scenario},kind:${kind}}`] = ['max>=0'];
    }
    thresholds[`http_req_failed{scenario:${scenario}}`] = ['rate>=0'];
    thresholds[`http_reqs{scenario:${scenario}}`] = ['count>=0'];
    thresholds[`data_received{scenario:${scenario}}`] = ['count>=0'];
    thresholds[`dropped_iterations{scenario:${scenario}}`] = ['count>=0'];
  }
  return thresholds;
}

/** The size of the decoded response bodies, for each encoding scenario. */
export function encodingThresholds(): Record<string, string[]> {
  const thresholds: Record<string, string[]> = {};
  for (const scenario of ENCODING_SCENARIOS) {
    thresholds[`decoded_body_bytes{scenario:${scenario}}`] = ['max>=0'];
  }
  return thresholds;
}

/** Seconds in a k6 duration such as 20s, 2m or 1m30s. */
export function durationSeconds(duration: string): number {
  const match = /^(?:(\d+)m)?(?:(\d+)s)?$/.exec(duration);
  if (match === null || (match[1] === undefined && match[2] === undefined)) {
    throw new Error(`unsupported duration: ${duration}`);
  }
  return Number(match[1] ?? 0) * 60 + Number(match[2] ?? 0);
}
