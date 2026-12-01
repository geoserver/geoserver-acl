// (c) 2026 Open Source Geospatial Foundation - all rights reserved
// This code is licensed under the GPL 2.0 license, available at the root
// application directory.

/**
 * Loads a generated deployment through the API, and checks that it was loaded whole. A partial load would
 * measure fewer rules and look fast.
 */

import { fail } from 'k6';
import type { Params, Response } from 'k6/http';

import type { GeoServerAccessControlListACLAPIClient } from '../target/client/geoServerAccessControlListACLAPI.ts';
import type { AdminRuleSpec, Deployment, RuleSpec } from './deployment.ts';

type Client = GeoServerAccessControlListACLAPIClient;

export interface SeedResult {
  limitRuleIds: string[];
  denyRuleId: string;
}

// The benchmark scenarios discard response bodies: the setup calls need them.
const TEXT: Params = { responseType: 'text' };
const FIXED_PRIORITY = { position: 'FIXED' } as const;
const EXPECTED_AREA_PREFIX = 'SRID=4326;MULTIPOLYGON';

/**
 * Replaces the rules and admin rules with those of the deployment. The geometries are the base64 EWKB of each
 * state, by slug.
 */
export function seedDeployment(client: Client, d: Deployment, geometries: Record<string, string>): SeedResult {
  deleteAllRules(client);
  const result = createRules(client, d.rules, geometries);
  createAdminRules(client, d.adminRules);
  verifyCounts(client, d);
  verifyArea(client, result.limitRuleIds[0]);
  return result;
}

/** The id of the deployment's DENY rule, after checking that the deployment was seeded. */
export function findSeededDenyRule(client: Client, d: Deployment): string {
  verifyCounts(client, d);
  const found = client.findOneRuleByPriority(d.rules.length, TEXT);
  expectSuccess(found.response, `find the rule at priority ${d.rules.length}`);
  if (found.data.access !== 'DENY') {
    fail(`the rule at priority ${d.rules.length} is not the DENY rule: seed this size first`);
  }
  return found.data.id as string;
}

function deleteAllRules(client: Client): void {
  expectSuccess(client.deleteAllRules(TEXT).response, 'delete all rules');
  expectSuccess(client.deleteAllAdminRules(TEXT).response, 'delete all admin rules');
}

function createRules(client: Client, rules: RuleSpec[], geometries: Record<string, string>): SeedResult {
  const limitRuleIds: string[] = [];
  let denyRuleId = '';
  for (const rule of rules) {
    const created = client.createRule(
      { priority: rule.priority, access: rule.access, role: rule.role, workspace: rule.workspace },
      FIXED_PRIORITY,
      TEXT,
    );
    expectSuccess(created.response, `create rule ${rule.priority}`);
    const id = created.data.id as string;
    if (rule.limits) {
      setLimits(client, id, rule, geometries);
      limitRuleIds.push(id);
    }
    if (rule.access === 'DENY') {
      denyRuleId = id;
    }
  }
  return { limitRuleIds, denyRuleId };
}

function setLimits(client: Client, id: string, rule: RuleSpec, geometries: Record<string, string>): void {
  const limits = rule.limits!;
  const wkb = geometries[limits.state];
  if (wkb === undefined) {
    fail(`no geometry for state ${limits.state}`);
  }
  const response = client.setRuleLimits(id, { allowedArea: { wkb }, spatialFilterType: limits.spatialFilterType }, TEXT).response;
  expectSuccess(response, `set the limits of rule ${rule.priority}`);
}

function createAdminRules(client: Client, adminRules: AdminRuleSpec[]): void {
  for (const rule of adminRules) {
    const created = client.createAdminRule(
      { priority: rule.priority, access: rule.access, role: rule.role, workspace: rule.workspace },
      FIXED_PRIORITY,
      TEXT,
    );
    expectSuccess(created.response, `create admin rule ${rule.priority}`);
  }
}

function verifyCounts(client: Client, d: Deployment): void {
  const rules = client.countAllRules(TEXT).data;
  if (rules !== d.rules.length) {
    fail(`expected ${d.rules.length} rules, found ${rules}`);
  }
  const adminRules = client.countAllAdminRules(TEXT).data;
  if (adminRules !== d.adminRules.length) {
    fail(`expected ${d.adminRules.length} admin rules, found ${adminRules}`);
  }
}

/** The service needs the SRID to union and reproject areas: a geometry stored without it breaks decisions. */
function verifyArea(client: Client, limitRuleId: string): void {
  const read = client.getRuleById(limitRuleId, TEXT);
  expectSuccess(read.response, `read rule ${limitRuleId}`);
  const area = read.data.limits?.allowedArea as { wkt?: string } | undefined;
  const wkt = area?.wkt ?? '';
  if (!wkt.startsWith(EXPECTED_AREA_PREFIX)) {
    fail(`the area of rule ${limitRuleId} is not an SRID 4326 MultiPolygon: ${wkt.slice(0, 40)}`);
  }
}

function expectSuccess(response: Response, what: string): void {
  if (response.status < 200 || response.status >= 300) {
    const body = typeof response.body === 'string' ? response.body.slice(0, 500) : '';
    fail(`${what}: HTTP ${response.status} ${body}`);
  }
}
