// (c) 2026 Open Source Geospatial Foundation - all rights reserved
// This code is licensed under the GPL 2.0 license, available at the root
// application directory.

import assert from 'node:assert/strict';
import { test } from 'node:test';

import { ewkbProblem } from '../lib/ewkb.ts';

function header(byteOrder: number, geometryType: number, srid?: number): Uint8Array {
  const bytes = new Uint8Array(srid === undefined ? 9 : 13);
  const view = new DataView(bytes.buffer);
  view.setUint8(0, byteOrder);
  view.setUint32(1, geometryType, true);
  if (srid !== undefined) {
    view.setUint32(5, srid, true);
  }
  return bytes;
}

test('EWKB MultiPolygon with SRID 4326', () => {
  assert.equal(ewkbProblem(header(1, 0x20000006, 4326)), null);
});

test('EWKB with another SRID', () => {
  assert.match(ewkbProblem(header(1, 0x20000006, 3857)) ?? '', /SRID 3857/);
});

test('ISO WKB without SRID', () => {
  assert.match(ewkbProblem(header(1, 6)) ?? '', /no SRID/);
});

test('EWKB Polygon', () => {
  assert.match(ewkbProblem(header(1, 0x20000003, 4326)) ?? '', /MultiPolygon/);
});

test('big endian WKB', () => {
  assert.match(ewkbProblem(header(0, 0x20000006, 4326)) ?? '', /little-endian/);
});
