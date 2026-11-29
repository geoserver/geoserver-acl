// (c) 2026 Open Source Geospatial Foundation - all rights reserved
// This code is licensed under the GPL 2.0 license, available at the root
// application directory.

import assert from 'node:assert/strict';
import { test } from 'node:test';

import { mulberry32, randomAt } from '../lib/random.ts';

test('mulberry32 repeats for a seed', () => {
  const first = mulberry32(42);
  const second = mulberry32(42);
  const values = [first(), first(), first()];
  assert.deepEqual([second(), second(), second()], values);
  assert.equal(new Set(values).size, 3);
  for (const value of values) {
    assert.ok(value >= 0 && value < 1, `${value} out of [0, 1)`);
  }
});

test('randomAt is stateless', () => {
  const value = randomAt(7, 12345, 1);
  randomAt(7, 1, 1);
  randomAt(8, 12345, 1);
  assert.equal(randomAt(7, 12345, 1), value);
  assert.notEqual(randomAt(7, 12345, 2), value);
  assert.notEqual(randomAt(7, 12346, 1), value);
  assert.notEqual(randomAt(8, 12345, 1), value);
});

test('randomAt stays in [0, 1)', () => {
  for (let index = 0; index < 10_000; index++) {
    const value = randomAt(1, index, 3);
    assert.ok(value >= 0 && value < 1, `${value} out of [0, 1)`);
  }
});
