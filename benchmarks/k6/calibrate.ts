// (c) 2026 Open Source Geospatial Foundation - all rights reserved
// This code is licensed under the GPL 2.0 license, available at the root
// application directory.

/**
 * The calibration ramp of the REST benchmark, over the requests of the warm scenario: stages of 30 s from 20
 * requests per second, each 1.25 times the previous one. Run it with --out json: calibrate.py finds the knee
 * from the points of each stage.
 *
 *   SIZE, SEED, ZIPF_S, ACL_URL, DATA_DIR   as in bench.ts
 *   STAGES                                  number of stages (default 20)
 */

import { fail } from 'k6';
import exec from 'k6/execution';

import { newClient, send } from './lib/api.ts';
import { generateDeployment, SIZES } from './lib/deployment.ts';
import type { DeploymentSize, Manifest } from './lib/deployment.ts';
import { requestAt } from './lib/requests.ts';
import { calibrationStages } from './lib/scenarios.ts';
import { findSeededDenyRule } from './lib/seed.ts';

const START_RATE = 20;
const GROWTH = 1.25;
const STAGE_DURATION = '30s';

const SIZE = __ENV.SIZE ?? 'small';
if (!(SIZE in SIZES)) {
  fail(`SIZE must be one of ${Object.keys(SIZES).join(', ')}: ${SIZE}`);
}
const STAGES = Number(__ENV.STAGES ?? 20);
const SEED = Number(__ENV.SEED ?? 1);
const ZIPF_S = Number(__ENV.ZIPF_S ?? 1.0);
const ACL_URL = __ENV.ACL_URL ?? 'http://acl:8080/acl/api';
const DATA_DIR = __ENV.DATA_DIR ?? '/data';

const manifest: Manifest = JSON.parse(open(`${DATA_DIR}/de-states/manifest.json`));
const deployment = generateDeployment(SIZE as DeploymentSize, manifest, SEED);
const acl = newClient(ACL_URL);

export const options = {
  discardResponseBodies: true,
  scenarios: {
    calibrate: {
      executor: 'ramping-arrival-rate',
      exec: 'calibrateRequest',
      startRate: START_RATE,
      timeUnit: '1s',
      preAllocatedVUs: 200,
      maxVUs: 2000,
      stages: calibrationStages(START_RATE, GROWTH, STAGES, STAGE_DURATION),
    },
  },
};

export function setup(): void {
  findSeededDenyRule(acl, deployment);
}

export function calibrateRequest(): void {
  send(acl, requestAt(deployment, exec.scenario.iterationInTest, SEED, ZIPF_S));
}
