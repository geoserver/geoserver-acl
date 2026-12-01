// (c) 2026 Open Source Geospatial Foundation - all rights reserved
// This code is licensed under the GPL 2.0 license, available at the root
// application directory.

/**
 * The requests of a benchmark, computed from their position instead of being stored: the same index gives the
 * same request in each run, whichever virtual user sends it, and no request list lives in memory.
 */

import type { Deployment, LayerSpec, UserSpec } from './deployment.ts';
import { randomAt } from './random.ts';
import { zipfCdf, zipfIndex } from './zipf.ts';

export interface AccessRequestSpec {
  kind: 'access';
  user: string;
  roles: string[];
  sourceAddress: string;
  service: string;
  request: string;
  workspace: string;
  layer: string;
}

export interface AdminRequestSpec {
  kind: 'admin';
  user: string;
  roles: string[];
  sourceAddress: string;
  workspace: string;
}

export interface SummaryRequestSpec {
  kind: 'summary';
  user: string;
  roles: string[];
}

export type RequestSpec = AccessRequestSpec | AdminRequestSpec | SummaryRequestSpec;

export const SERVICE_PAIRS = [
  { service: 'WMS', request: 'GetMap' },
  { service: 'WMS', request: 'GetFeatureInfo' },
  { service: 'WFS', request: 'GetFeature' },
] as const;

const ACCESS_SHARE = 0.9;
const ADMIN_SHARE = 0.05;
const COLD_USERS = 200;

const KIND_STREAM = 1;
const USER_STREAM = 2;
const LAYER_STREAM = 3;
const SERVICE_STREAM = 4;

const cdfCache = new Map<string, Float64Array>();

/** Request number index: 90% access requests, 5% admin authorizations, 5% access summaries. */
export function requestAt(d: Deployment, index: number, seed: number, zipfS: number): RequestSpec {
  const user = d.users[zipfPick(d.users.length, zipfS, randomAt(seed, index, USER_STREAM))];
  const kind = randomAt(seed, index, KIND_STREAM);
  if (kind >= ACCESS_SHARE + ADMIN_SHARE) {
    return { kind: 'summary', user: user.name, roles: user.roles };
  }
  const layer = d.layers[zipfPick(d.layers.length, zipfS, randomAt(seed, index, LAYER_STREAM))];
  if (kind >= ACCESS_SHARE) {
    return { kind: 'admin', user: user.name, roles: user.roles, sourceAddress: user.sourceAddress, workspace: layer.workspace };
  }
  const pair = SERVICE_PAIRS[Math.floor(randomAt(seed, index, SERVICE_STREAM) * SERVICE_PAIRS.length)];
  return accessRequest(user, layer, pair.service, pair.request);
}

/** Distinct access requests for a cold cache: the first 200 users on each layer, with WMS GetMap. */
export function coldKeys(d: Deployment): RequestSpec[] {
  const users = d.users.slice(0, COLD_USERS);
  return users.flatMap(user => d.layers.map(layer => accessRequest(user, layer, 'WMS', 'GetMap')));
}

function zipfPick(n: number, s: number, u: number): number {
  const key = `${n}:${s}`;
  let cdf = cdfCache.get(key);
  if (cdf === undefined) {
    cdf = zipfCdf(n, s);
    cdfCache.set(key, cdf);
  }
  return zipfIndex(cdf, u);
}

function accessRequest(user: UserSpec, layer: LayerSpec, service: string, request: string): AccessRequestSpec {
  return {
    kind: 'access',
    user: user.name,
    roles: user.roles,
    sourceAddress: user.sourceAddress,
    service,
    request,
    workspace: layer.workspace,
    layer: layer.layer,
  };
}
