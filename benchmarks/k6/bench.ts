// (c) 2026 Open Source Geospatial Foundation - all rights reserved
// This code is licensed under the GPL 2.0 license, available at the root
// application directory.

/**
 * The REST benchmark of the ACL service. Environment variables select the scenario and its load:
 *
 *   SCENARIO        seed, cold, warm, churn, churn2, scaleout or encoding (seed loads the deployment)
 *   SIZE            small (default) or large
 *   SEED            seed of the deployment and of the request sequence (default 1)
 *   ZIPF_S          Zipf parameter of user and layer popularity (default 1.0)
 *   RATE            requests per second of warm, churn, churn2 and scaleout
 *   PHASE           warmup or measure (default): these scenarios run twice, first to fill the cache, then
 *                   to measure the same requests
 *   DURATION        measured phase (default 60s), WARMUP warm-up (default 20s)
 *   VUS             virtual users (default 32)
 *   CHURN_INTERVAL  time between rule updates in churn and churn2 (default 5s)
 *   FORMAT          json (default) or smile, for the encoding scenario
 *   ACL_URL, ACL2_URL  the API of the two instances
 *
 * The summary goes to /results/k6-<scenario>.json, k6-<scenario>-warmup.json or k6-encoding-<format>.json.
 */

import { fail } from 'k6';
import { SharedArray } from 'k6/data';
import encoding from 'k6/encoding';
import exec from 'k6/execution';
import { Trend } from 'k6/metrics';

import { newClient, send } from './lib/api.ts';
import { ewkbProblem } from './lib/ewkb.ts';
import { generateDeployment, SIZES } from './lib/deployment.ts';
import type { DeploymentSize, Manifest } from './lib/deployment.ts';
import { coldKeys, requestAt } from './lib/requests.ts';
import type { AccessRequestSpec, RequestSpec } from './lib/requests.ts';
import {
  ENCODING_SCENARIOS,
  encodingThresholds,
  replayIndex,
  SCENARIO_NAMES,
  scenarioOptions,
  summaryThresholds,
} from './lib/scenarios.ts';
import type { BenchConfig, Phase, ScenarioName } from './lib/scenarios.ts';
import { findSeededDenyRule, seedDeployment } from './lib/seed.ts';

const SCENARIO = oneOf(__ENV.SCENARIO ?? 'warm', SCENARIO_NAMES, 'SCENARIO') as ScenarioName;
const SIZE = oneOf(__ENV.SIZE ?? 'small', Object.keys(SIZES), 'SIZE') as DeploymentSize;
const FORMAT = oneOf(__ENV.FORMAT ?? 'json', ['json', 'smile'], 'FORMAT');
const PHASE = oneOf(__ENV.PHASE ?? 'measure', ['warmup', 'measure'], 'PHASE') as Phase;
const SEED = Number(__ENV.SEED ?? 1);
const ZIPF_S = Number(__ENV.ZIPF_S ?? 1.0);
const ACL_URL = __ENV.ACL_URL ?? 'http://acl:8080/acl/api';
const ACL2_URL = __ENV.ACL2_URL ?? 'http://acl2:8080/acl/api';
const DATA_DIR = __ENV.DATA_DIR ?? '/data';
const RESULTS_DIR = __ENV.RESULTS_DIR ?? '/results';

const ENCODING_REQUESTS_PER_KEY = 20;
const ACCEPT_BY_FORMAT: Record<string, string> = { json: 'application/json', smile: 'application/x-jackson-smile' };

const manifest: Manifest = JSON.parse(open(`${DATA_DIR}/de-states/manifest.json`));
const deployment = generateDeployment(SIZE, manifest, SEED);
const cold: RequestSpec[] = SCENARIO === 'cold' ? coldKeys(deployment) : [];
const encodingKeys: AccessRequestSpec[] = SCENARIO === 'encoding' ? keysByRoleCount() : [];

// One copy of the encoded geometries for all virtual users. Only the seed scenario reads them.
const geometryEntries = new SharedArray('geometries', () => (SCENARIO === 'seed' ? encodedGeometries() : []));

const config: BenchConfig = {
  scenario: SCENARIO,
  phase: PHASE,
  rate: Number(__ENV.RATE ?? 0),
  duration: __ENV.DURATION ?? '60s',
  warmup: __ENV.WARMUP ?? '20s',
  vus: Number(__ENV.VUS ?? 32),
  churnInterval: __ENV.CHURN_INTERVAL ?? '5s',
  coldIterations: cold.length,
  encodingIterations: ENCODING_REQUESTS_PER_KEY,
};
const scenarios = scenarioOptions(config);

export const options = {
  discardResponseBodies: true,
  setupTimeout: '10m',
  summaryTrendStats: ['avg', 'min', 'med', 'p(90)', 'p(95)', 'p(99)', 'max', 'count'],
  scenarios,
  thresholds: { ...summaryThresholds(Object.keys(scenarios)), ...(SCENARIO === 'encoding' ? encodingThresholds() : {}) },
};

const acl = newClient(ACL_URL);
const acl2 = newClient(ACL2_URL);
const decodedBodyBytes = new Trend('decoded_body_bytes');

interface SetupData {
  denyRuleId: string;
}

export function setup(): SetupData {
  if (SCENARIO === 'seed') {
    const geometries = Object.fromEntries(geometryEntries as [string, string][]);
    return { denyRuleId: seedDeployment(acl, deployment, geometries).denyRuleId };
  }
  return { denyRuleId: findSeededDenyRule(acl, deployment) };
}

export function idle(): void {}

export function coldRequest(): void {
  send(acl, cold[exec.scenario.iterationInTest]);
}

export function warmRequest(): void {
  send(acl, requestAt(deployment, warmIndex(), SEED, ZIPF_S));
}

/** Spreads the warm load over both instances: even requests to acl, odd ones to acl2. */
export function scaleoutRequest(): void {
  const index = warmIndex();
  const client = index % 2 === 0 ? acl : acl2;
  send(client, requestAt(deployment, index, SEED, ZIPF_S));
}

export function updateThroughAcl(data: SetupData): void {
  updateDenyRule(acl, data);
}

export function updateThroughAcl2(data: SetupData): void {
  updateDenyRule(acl2, data);
}

export function encodingRequest(): void {
  const key = encodingKeys[ENCODING_SCENARIOS.indexOf(exec.scenario.name)];
  const response = send(acl, key, { headers: { Accept: ACCEPT_BY_FORMAT[FORMAT] }, responseType: 'binary' });
  const body = response.body as ArrayBuffer | null;
  decodedBodyBytes.add(body === null ? 0 : body.byteLength);
}

export function handleSummary(data: { metrics: Record<string, { values: Record<string, number> }> }) {
  const name = summaryFileName();
  return {
    [`${RESULTS_DIR}/${name}`]: JSON.stringify(data, null, 2),
    stdout: briefSummary(data.metrics),
  };
}

function summaryFileName(): string {
  if (SCENARIO === 'encoding') {
    return `k6-encoding-${FORMAT}.json`;
  }
  if (PHASE === 'warmup') {
    return `k6-${SCENARIO}-warmup.json`;
  }
  return `k6-${SCENARIO}.json`;
}

function warmIndex(): number {
  return replayIndex(config, exec.scenario.name, exec.scenario.iterationInTest);
}

/** Changes the description of the DENY rule: the decisions stay the same, and the caches are evicted. */
function updateDenyRule(client: typeof acl, data: SetupData): void {
  const rule = {
    priority: deployment.rules.length,
    access: 'DENY' as const,
    description: `churn ${exec.scenario.iterationInTest}`,
  };
  client.updateRuleById(data.denyRuleId, rule, { tags: { kind: 'update' } });
}

/** One access request for a user with one role, one with two roles and one with three. */
function keysByRoleCount(): AccessRequestSpec[] {
  const layer = deployment.layers[0];
  return [1, 2, 3].map(count => {
    const user = deployment.users.find(candidate => candidate.roles.length === count);
    if (user === undefined) {
      throw new Error(`no user with ${count} roles`);
    }
    return {
      kind: 'access',
      user: user.name,
      roles: user.roles,
      sourceAddress: user.sourceAddress,
      service: 'WMS',
      request: 'GetMap',
      workspace: layer.workspace,
      layer: layer.layer,
    };
  });
}

function encodedGeometries(): [string, string][] {
  const profile = SIZES[SIZE].profile;
  return manifest.states.map(state => {
    const path = `${DATA_DIR}/de-states/${state.profiles[profile].file}`;
    const bytes = open(path, 'b');
    const problem = ewkbProblem(new Uint8Array(bytes));
    if (problem !== null) {
      throw new Error(`${path}: ${problem}`);
    }
    return [state.slug, encoding.b64encode(bytes)];
  });
}

function briefSummary(metrics: Record<string, { values: Record<string, number> }>): string {
  const lines = Object.entries(metrics)
    .filter(([name]) => /^(http_req_duration|http_req_failed|dropped_iterations|decoded_body_bytes)\{/.test(name))
    .filter(([, metric]) => (metric.values.count ?? metric.values.passes ?? 1) > 0)
    .map(([name, metric]) => `${name} ${JSON.stringify(metric.values)}`);
  return lines.join('\n') + '\n';
}

function oneOf(value: string, allowed: string[], name: string): string {
  if (!allowed.includes(value)) {
    fail(`${name} must be one of ${allowed.join(', ')}: ${value}`);
  }
  return value;
}
