// (c) 2026 Open Source Geospatial Foundation - all rights reserved
// This code is licensed under the GPL 2.0 license, available at the root
// application directory.

import assert from 'node:assert/strict';
import { test } from 'node:test';

import {
  calibrationStages,
  durationSeconds,
  encodingThresholds,
  replayIndex,
  scenarioOptions,
  summaryThresholds,
} from '../lib/scenarios.ts';
import type { BenchConfig } from '../lib/scenarios.ts';

const config: BenchConfig = {
  scenario: 'churn2',
  phase: 'measure',
  rate: 50,
  duration: '60s',
  warmup: '20s',
  vus: 32,
  churnInterval: '5s',
  coldIterations: 2000,
  encodingIterations: 60,
};

test('durationSeconds', () => {
  assert.equal(durationSeconds('20s'), 20);
  assert.equal(durationSeconds('2m'), 120);
  assert.equal(durationSeconds('1m30s'), 90);
  assert.throws(() => durationSeconds('20'));
});

test('churn2 updates through acl2', () => {
  const scenarios = scenarioOptions(config);
  assert.deepEqual(Object.keys(scenarios), ['warm', 'updater']);
  assert.equal(scenarios.warm.rate, 50);
  assert.equal(scenarios.warm.duration, '60s');
  assert.equal(scenarios.warm.startTime, undefined);
  assert.equal(scenarios.updater.exec, 'updateThroughAcl2');
  assert.equal(scenarios.updater.rate, 1);
  assert.equal(scenarios.updater.timeUnit, '5s');
  assert.equal(scenarios.updater.duration, '60s');
});

// The warm-up is a k6 run of its own: the database measures of the measured run leave its misses out.
test('warm-up runs alone', () => {
  const scenarios = scenarioOptions({ ...config, phase: 'warmup' });
  assert.deepEqual(Object.keys(scenarios), ['warmup']);
  assert.equal(scenarios.warmup.duration, '20s');
  assert.equal(scenarios.warmup.rate, 50);
});

test('churn updates through acl', () => {
  assert.equal(scenarioOptions({ ...config, scenario: 'churn' }).updater.exec, 'updateThroughAcl');
});

// A latency up to 2 s at the rate fits in the virtual users: drops then mean saturation, not a short pool.
test('virtual users follow the rate', () => {
  const scenarios = scenarioOptions(config);
  assert.equal(scenarios.warm.preAllocatedVUs, 32);
  assert.equal(scenarios.warm.maxVUs, 100);
  assert.equal(scenarioOptions({ ...config, rate: 10 }).warm.maxVUs, 32);
});

// The measured phase asks for the keys of the warm-up: if the cache holds, each request is a hit.
test('measured phase replays the warm-up', () => {
  assert.equal(replayIndex(config, 'warmup', 1234), 1234);
  assert.equal(replayIndex(config, 'warm', 999), 999);
  assert.equal(replayIndex(config, 'warm', 1000), 0);
  assert.equal(replayIndex(config, 'warm', 2345), 345);
});

test('cold runs each key once', () => {
  const cold = scenarioOptions({ ...config, scenario: 'cold' }).cold;
  assert.equal(cold.executor, 'shared-iterations');
  assert.equal(cold.iterations, 2000);
  assert.equal(cold.vus, 32);
});

// data_received has the scenario tag and no request tags: one scenario per role count keeps the wire bytes apart.
test('encoding per role count', () => {
  const scenarios = scenarioOptions({ ...config, scenario: 'encoding', encodingIterations: 20 });
  assert.deepEqual(Object.keys(scenarios), ['encoding_1role', 'encoding_2roles', 'encoding_3roles']);
  for (const scenario of Object.values(scenarios)) {
    assert.equal(scenario.executor, 'shared-iterations');
    assert.equal(scenario.exec, 'encodingRequest');
    assert.equal(scenario.vus, 1);
    assert.equal(scenario.iterations, 20);
  }
  assert.deepEqual(encodingThresholds()['decoded_body_bytes{scenario:encoding_2roles}'], ['max>=0']);
});

test('rate required for warm', () => {
  assert.throws(() => scenarioOptions({ ...config, scenario: 'warm', rate: 0 }), /RATE/);
});

// Each stage jumps to its rate and holds it: a linear ramp would mix the rates of two stages.
test('calibration steps', () => {
  assert.deepEqual(calibrationStages(20, 1.25, 3, '30s'), [
    { target: 20, duration: '0s' },
    { target: 20, duration: '30s' },
    { target: 25, duration: '0s' },
    { target: 25, duration: '30s' },
    { target: 31, duration: '0s' },
    { target: 31, duration: '30s' },
  ]);
  assert.equal(calibrationStages(20, 1.25, 20, '30s')[39].target, 1388);
});

test('thresholds per scenario and kind', () => {
  const thresholds = summaryThresholds(['warm']);
  assert.deepEqual(thresholds['http_req_duration{scenario:warm,kind:access}'], ['max>=0']);
  assert.ok('http_req_duration{scenario:warm,kind:admin}' in thresholds);
  assert.ok('http_req_duration{scenario:warm,kind:summary}' in thresholds);
  assert.ok('http_req_failed{scenario:warm}' in thresholds);
  assert.ok('dropped_iterations{scenario:warm}' in thresholds);
});
