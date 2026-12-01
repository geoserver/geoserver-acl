// (c) 2026 Open Source Geospatial Foundation - all rights reserved
// This code is licensed under the GPL 2.0 license, available at the root
// application directory.

import assert from 'node:assert/strict';
import { test } from 'node:test';

import { generateDeployment } from '../lib/deployment.ts';
import { coldKeys, requestAt } from '../lib/requests.ts';
import type { RequestSpec } from '../lib/requests.ts';
import { loadManifest } from './manifest.ts';

const large = generateDeployment('large', loadManifest(), 1);
const small = generateDeployment('small', loadManifest(), 1);

function accessKey(request: RequestSpec): string {
  assert.equal(request.kind, 'access');
  return JSON.stringify([request.user, request.workspace, request.layer, request.service, request.request]);
}

test('request mix over 100k indices', () => {
  const first = requestAt(large, 12345, 7, 1.0);
  const kinds = new Map<string, number>();
  const users = new Map<string, number>();
  const servicePairs = new Set<string>();
  for (let index = 0; index < 100_000; index++) {
    const request = requestAt(large, index, 7, 1.0);
    kinds.set(request.kind, (kinds.get(request.kind) ?? 0) + 1);
    users.set(request.user, (users.get(request.user) ?? 0) + 1);
    if (request.kind === 'access') {
      servicePairs.add(`${request.service} ${request.request}`);
    }
  }
  assert.deepEqual(requestAt(large, 12345, 7, 1.0), first);
  assert.ok(Math.abs(kinds.get('access')! / 1000 - 90) < 1, `access ${kinds.get('access')}`);
  assert.ok(Math.abs(kinds.get('admin')! / 1000 - 5) < 0.5, `admin ${kinds.get('admin')}`);
  assert.ok(Math.abs(kinds.get('summary')! / 1000 - 5) < 0.5, `summary ${kinds.get('summary')}`);
  const mostFrequent = [...users.entries()].sort((a, b) => b[1] - a[1])[0][0];
  assert.equal(mostFrequent, 'u0001');
  assert.deepEqual([...servicePairs].sort(), ['WFS GetFeature', 'WMS GetFeatureInfo', 'WMS GetMap']);
});

test('requests carry the user roles and address', () => {
  for (let index = 0; index < 1000; index++) {
    const request = requestAt(large, index, 7, 1.0);
    const user = large.users.find(candidate => candidate.name === request.user)!;
    assert.deepEqual(request.roles, user.roles);
    if (request.kind !== 'summary') {
      assert.equal(request.sourceAddress, user.sourceAddress);
    }
  }
});

test('coldKeys are distinct access keys', () => {
  const largeKeys = coldKeys(large);
  assert.equal(new Set(largeKeys.map(accessKey)).size, 10_000);
  assert.equal(largeKeys.length, 10_000);
  assert.ok(largeKeys.every(key => key.kind === 'access' && key.service === 'WMS' && key.request === 'GetMap'));
  assert.equal(new Set(coldKeys(small).map(accessKey)).size, 2000);
});
