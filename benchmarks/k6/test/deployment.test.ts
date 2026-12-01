// (c) 2026 Open Source Geospatial Foundation - all rights reserved
// This code is licensed under the GPL 2.0 license, available at the root
// application directory.

import assert from 'node:assert/strict';
import { test } from 'node:test';

import { generateDeployment } from '../lib/deployment.ts';
import type { Deployment, Manifest, RoleSpec } from '../lib/deployment.ts';
import { loadManifest } from './manifest.ts';

const manifest: Manifest = loadManifest();

function countBy<T>(items: T[], key: (item: T) => string | number): Map<string | number, number> {
  const counts = new Map<string | number, number>();
  for (const item of items) {
    counts.set(key(item), (counts.get(key(item)) ?? 0) + 1);
  }
  return counts;
}

function neighborsOf(state: string): string[] {
  const found = manifest.states.find(candidate => candidate.slug === state);
  assert.ok(found, `no state ${state}`);
  return found.neighbors;
}

// Each extra role neighbors the first role's state, unless no unused neighbor role was left.
function assertNeighborRule(deployment: Deployment): void {
  const roleByName = new Map<string, RoleSpec>(deployment.roles.map(role => [role.name, role]));
  for (const user of deployment.users) {
    const first = roleByName.get(user.roles[0]);
    assert.ok(first);
    const neighborStates = new Set(neighborsOf(first.state));
    const used = new Set([first.name]);
    for (const extra of user.roles.slice(1)) {
      const unusedNeighborRoles = deployment.roles.filter(role => !used.has(role.name) && neighborStates.has(role.state));
      if (unusedNeighborRoles.length > 0) {
        assert.ok(neighborStates.has(roleByName.get(extra)!.state), `${user.name}: ${extra} is not a neighbor role`);
      }
      assert.ok(!used.has(extra), `${user.name}: ${extra} twice`);
      used.add(extra);
    }
  }
}

test('large deployment', () => {
  const deployment = generateDeployment('large', manifest, 1);

  assert.equal(deployment.roles.length, 20);
  assert.equal(deployment.roles[0].state, 'bayern');
  const rolesPerState = countBy(deployment.roles, role => role.state);
  assert.equal([...rolesPerState.values()].filter(count => count === 2).length, 4);

  assert.equal(deployment.rules.length, 221);
  assert.deepEqual(Object.fromEntries(countBy(deployment.rules, rule => rule.access)), { LIMIT: 200, ALLOW: 20, DENY: 1 });
  const deny = deployment.rules.find(rule => rule.access === 'DENY')!;
  assert.equal(deny.priority, Math.max(...deployment.rules.map(rule => rule.priority)));
  const clip = deployment.rules.filter(rule => rule.limits?.spatialFilterType === 'CLIP');
  assert.equal(clip.length, 40);
  assert.deepEqual([...new Set(clip.map(rule => rule.workspace))].sort(), ['ws09', 'ws10']);

  assert.equal(deployment.adminRules.length, 40);
  assert.equal(deployment.users.length, 2000);
  assert.deepEqual(Object.fromEntries(countBy(deployment.users, user => user.roles.length)), { 1: 1000, 2: 700, 3: 300 });
  assert.equal(new Set(deployment.users.map(user => user.sourceAddress)).size, 2000);
  assert.equal(deployment.users[0].name, 'u0001');
  assert.equal(deployment.users[0].sourceAddress, '10.0.0.1');
  assert.equal(deployment.users[1999].sourceAddress, '10.0.7.250');
  assertNeighborRule(deployment);
});

test('rules in priority order', () => {
  const deployment = generateDeployment('large', manifest, 1);
  const byPriority = [...deployment.rules].sort((a, b) => a.priority - b.priority);
  const accessOrder = byPriority.map(rule => rule.access).filter((access, i, all) => i === 0 || all[i - 1] !== access);
  assert.deepEqual(accessOrder, ['LIMIT', 'ALLOW', 'DENY']);
  assert.equal(new Set(deployment.rules.map(rule => rule.priority)).size, 221);
  const limit = byPriority[0];
  assert.ok(limit.role && limit.workspace && limit.limits, 'a LIMIT rule has a role, a workspace and limits');
  const allow = byPriority[200];
  assert.ok(allow.role && !allow.workspace, 'an ALLOW rule has a role and no workspace');
  assert.ok(!deny(byPriority).role && !deny(byPriority).workspace, 'the DENY rule matches anyone');
});

function deny(rules: Deployment['rules']) {
  return rules[rules.length - 1];
}

test('admin rules per role', () => {
  const deployment = generateDeployment('large', manifest, 1);
  const admin = deployment.adminRules.filter(rule => rule.access === 'ADMIN');
  const user = deployment.adminRules.filter(rule => rule.access === 'USER');
  assert.equal(admin.length, 20);
  assert.equal(user.length, 20);
  assert.ok(admin.every(rule => rule.workspace), 'ADMIN rules name a workspace');
  assert.ok(user.every(rule => !rule.workspace), 'USER rules apply to any workspace');
  assert.ok(Math.max(...admin.map(rule => rule.priority)) < Math.min(...user.map(rule => rule.priority)));
});

// Zipf makes the first users the most popular: they must have as many roles as the others.
test('popular users have several roles', () => {
  const deployment = generateDeployment('large', manifest, 1);
  const popular = deployment.users.slice(0, 100);
  const multiRole = popular.filter(user => user.roles.length > 1).length;
  assert.ok(multiRole >= 30 && multiRole <= 70, `${multiRole} of the 100 most popular users have several roles`);
});

test('same seed, same deployment', () => {
  assert.deepEqual(generateDeployment('large', manifest, 1), generateDeployment('large', manifest, 1));
  assert.notDeepEqual(generateDeployment('large', manifest, 2).users, generateDeployment('large', manifest, 1).users);
});

test('small deployment', () => {
  const deployment = generateDeployment('small', manifest, 1);
  assert.equal(deployment.roles.length, 5);
  assert.equal(new Set(deployment.roles.map(role => role.state)).size, 5);
  assert.equal(deployment.rules.length, 16);
  const clip = deployment.rules.filter(rule => rule.limits?.spatialFilterType === 'CLIP');
  assert.equal(clip.length, 5);
  assert.deepEqual([...new Set(clip.map(rule => rule.workspace))], ['ws02']);
  assert.equal(deployment.adminRules.length, 10);
  assert.equal(deployment.users.length, 200);
  assert.deepEqual(Object.fromEntries(countBy(deployment.users, user => user.roles.length)), { 1: 100, 2: 70, 3: 30 });
  assert.equal(deployment.layers.length, 10);
  assertNeighborRule(deployment);
});
