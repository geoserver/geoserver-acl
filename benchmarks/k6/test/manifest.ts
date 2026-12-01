// (c) 2026 Open Source Geospatial Foundation - all rights reserved
// This code is licensed under the GPL 2.0 license, available at the root
// application directory.

import { readFileSync } from 'node:fs';

import type { Manifest } from '../lib/deployment.ts';

export function loadManifest(): Manifest {
  const path = new URL('../../data/de-states/manifest.json', import.meta.url);
  return JSON.parse(readFileSync(path, 'utf-8'));
}
