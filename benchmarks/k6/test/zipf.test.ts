// (c) 2026 Open Source Geospatial Foundation - all rights reserved
// This code is licensed under the GPL 2.0 license, available at the root
// application directory.

import assert from 'node:assert/strict';
import { test } from 'node:test';

import { zipfCdf, zipfIndex } from '../lib/zipf.ts';

test('zipfCdf of five ranks', () => {
  const cdf = zipfCdf(5, 1.0);
  assert.equal(cdf.length, 5);
  assert.ok(Math.abs(cdf[0] - 0.4379562) < 1e-6, `cdf[0] = ${cdf[0]}`);
  assert.ok(Math.abs(cdf[4] - 1) < 1e-12, `cdf[4] = ${cdf[4]}`);
  for (let rank = 1; rank < cdf.length; rank++) {
    assert.ok(cdf[rank] > cdf[rank - 1], `cdf not increasing at ${rank}`);
  }
});

test('zipfIndex at the bounds', () => {
  const cdf = zipfCdf(5, 1.0);
  assert.equal(zipfIndex(cdf, 0), 0);
  assert.equal(zipfIndex(cdf, 0.4379), 0);
  assert.equal(zipfIndex(cdf, 0.438), 1);
  assert.equal(zipfIndex(cdf, 0.999999), 4);
});
