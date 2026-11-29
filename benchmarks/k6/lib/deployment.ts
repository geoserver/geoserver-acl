// (c) 2026 Open Source Geospatial Foundation - all rights reserved
// This code is licensed under the GPL 2.0 license, available at the root
// application directory.

/**
 * The generated ACL deployment of a benchmark: roles limited to German federal states, their data and admin
 * rules, and users with one to three roles. The same size and seed give the same deployment.
 */

import { mulberry32 } from './random.ts';

export type DeploymentSize = 'small' | 'large';
export type Profile = 'full' | '100m';

export interface SizeSpec {
  roles: number;
  workspaces: number;
  layersPerWorkspace: number;
  users: number;
  profile: Profile;
}

export interface ManifestFile {
  file: string;
  points: number;
  sha256: string;
}

export interface ManifestState {
  name: string;
  slug: string;
  neighbors: string[];
  profiles: Record<Profile, ManifestFile>;
}

export interface Manifest {
  release: string;
  source: string;
  license: string;
  attribution: string;
  srid: number;
  states: ManifestState[];
}

export interface RoleSpec {
  name: string;
  state: string;
}

export interface RuleSpec {
  priority: number;
  access: 'LIMIT' | 'ALLOW' | 'DENY';
  role?: string;
  workspace?: string;
  limits?: { state: string; spatialFilterType: 'INTERSECT' | 'CLIP' };
}

export interface AdminRuleSpec {
  priority: number;
  access: 'ADMIN' | 'USER';
  role: string;
  workspace?: string;
}

export interface UserSpec {
  name: string;
  roles: string[];
  sourceAddress: string;
}

export interface LayerSpec {
  workspace: string;
  layer: string;
}

export interface Deployment {
  size: DeploymentSize;
  roles: RoleSpec[];
  rules: RuleSpec[];
  adminRules: AdminRuleSpec[];
  users: UserSpec[];
  workspaces: string[];
  layers: LayerSpec[];
}

export const SIZES: Record<DeploymentSize, SizeSpec> = {
  small: { roles: 5, workspaces: 2, layersPerWorkspace: 5, users: 200, profile: '100m' },
  large: { roles: 20, workspaces: 10, layersPerWorkspace: 5, users: 2000, profile: 'full' },
};

const FIRST_STATE = 'bayern';
const CLIP_WORKSPACES_SHARE = 0.2;
const ONE_ROLE_SHARE = 0.5;
const TWO_ROLES_SHARE = 0.35;
const ADDRESSES_PER_SUBNET = 250;

export function generateDeployment(size: DeploymentSize, manifest: Manifest, seed: number): Deployment {
  const spec = SIZES[size];
  const random = mulberry32(seed);
  const workspaces = names('ws', spec.workspaces, 2);
  const roles = assignStates(names('ROLE_R', spec.roles, 2), breadthFirstStates(manifest));
  return {
    size,
    roles,
    rules: dataRules(roles, workspaces),
    adminRules: adminRules(roles, workspaces),
    users: generateUsers(spec.users, roles, manifest, random),
    workspaces,
    layers: layersOf(workspaces, spec.layersPerWorkspace),
  };
}

function names(prefix: string, count: number, digits: number): string[] {
  return Array.from({ length: count }, (_, i) => prefix + String(i + 1).padStart(digits, '0'));
}

/** The states in breadth-first order from Bayern: consecutive roles get neighboring states. */
function breadthFirstStates(manifest: Manifest): string[] {
  const neighbors = new Map(manifest.states.map(state => [state.slug, [...state.neighbors].sort()]));
  const order = [FIRST_STATE];
  const visited = new Set(order);
  for (let next = 0; next < order.length; next++) {
    for (const neighbor of neighbors.get(order[next]) ?? []) {
      if (!visited.has(neighbor)) {
        visited.add(neighbor);
        order.push(neighbor);
      }
    }
  }
  const unreachable = manifest.states.map(state => state.slug).filter(slug => !visited.has(slug)).sort();
  return order.concat(unreachable);
}

function assignStates(roleNames: string[], states: string[]): RoleSpec[] {
  return roleNames.map((name, i) => ({ name, state: states[i % states.length] }));
}

/** One LIMIT rule per role and workspace, one ALLOW rule per role, and a final DENY. */
function dataRules(roles: RoleSpec[], workspaces: string[]): RuleSpec[] {
  const clipWorkspaces = Math.max(1, Math.round(workspaces.length * CLIP_WORKSPACES_SHARE));
  const firstClipWorkspace = workspaces.length - clipWorkspaces;
  const rules: RuleSpec[] = [];
  for (const role of roles) {
    workspaces.forEach((workspace, i) => {
      const spatialFilterType = i >= firstClipWorkspace ? 'CLIP' : 'INTERSECT';
      rules.push({
        priority: rules.length + 1,
        access: 'LIMIT',
        role: role.name,
        workspace,
        limits: { state: role.state, spatialFilterType },
      });
    });
  }
  for (const role of roles) {
    rules.push({ priority: rules.length + 1, access: 'ALLOW', role: role.name });
  }
  rules.push({ priority: rules.length + 1, access: 'DENY' });
  return rules;
}

/** Each role administers one workspace and is a plain user of the others. */
function adminRules(roles: RoleSpec[], workspaces: string[]): AdminRuleSpec[] {
  const admins: AdminRuleSpec[] = roles.map((role, i) => ({
    priority: i + 1,
    access: 'ADMIN',
    role: role.name,
    workspace: workspaces[i % workspaces.length],
  }));
  const users: AdminRuleSpec[] = roles.map((role, i) => ({
    priority: roles.length + i + 1,
    access: 'USER',
    role: role.name,
  }));
  return admins.concat(users);
}

function generateUsers(count: number, roles: RoleSpec[], manifest: Manifest, random: () => number): UserSpec[] {
  const neighbors = new Map(manifest.states.map(state => [state.slug, new Set(state.neighbors)]));
  const roleCounts = shuffle(roleCountsOf(count), random);
  return names('u', count, 4).map((name, i) => ({
    name,
    roles: pickRoles(roleCounts[i], roles, neighbors, random),
    sourceAddress: sourceAddress(i),
  }));
}

/**
 * Half of the users have one role, 35% two and the rest three. The counts are shuffled: the most popular users
 * then have as many roles as the others, instead of one role each.
 */
function roleCountsOf(users: number): number[] {
  const oneRole = Math.round(users * ONE_ROLE_SHARE);
  const twoRoles = Math.round(users * TWO_ROLES_SHARE);
  const threeRoles = users - oneRole - twoRoles;
  return [...Array(oneRole).fill(1), ...Array(twoRoles).fill(2), ...Array(threeRoles).fill(3)];
}

function shuffle<T>(items: T[], random: () => number): T[] {
  const shuffled = [...items];
  for (let i = shuffled.length - 1; i > 0; i--) {
    const j = Math.floor(random() * (i + 1));
    [shuffled[i], shuffled[j]] = [shuffled[j], shuffled[i]];
  }
  return shuffled;
}

/**
 * The first role is picked among all roles. The extra roles are picked among the roles of neighboring states,
 * and among the other roles once none is left: the service then unions states along real borders.
 */
function pickRoles(count: number, roles: RoleSpec[], neighbors: Map<string, Set<string>>, random: () => number): string[] {
  const first = pickOne(roles, random);
  const firstNeighbors = neighbors.get(first.state) ?? new Set<string>();
  const picked = [first];
  while (picked.length < count) {
    const unused = roles.filter(role => !picked.includes(role));
    const neighborRoles = unused.filter(role => firstNeighbors.has(role.state));
    picked.push(pickOne(neighborRoles.length > 0 ? neighborRoles : unused, random));
  }
  return picked.map(role => role.name);
}

function pickOne<T>(items: T[], random: () => number): T {
  return items[Math.floor(random() * items.length)];
}

function sourceAddress(userIndex: number): string {
  const subnet = Math.floor(userIndex / ADDRESSES_PER_SUBNET);
  const host = (userIndex % ADDRESSES_PER_SUBNET) + 1;
  return `10.0.${subnet}.${host}`;
}

function layersOf(workspaces: string[], layersPerWorkspace: number): LayerSpec[] {
  return workspaces.flatMap(workspace =>
    Array.from({ length: layersPerWorkspace }, (_, i) => ({ workspace, layer: `l${i + 1}` })),
  );
}
