// (c) 2026 Open Source Geospatial Foundation - all rights reserved
// This code is licensed under the GPL 2.0 license, available at the root
// application directory.

/** The ACL API client used by the benchmarks, and the mapping of generated requests to API calls. */

import encoding from 'k6/encoding';
import type { Params, Response } from 'k6/http';

import { GeoServerAccessControlListACLAPIClient } from '../target/client/geoServerAccessControlListACLAPI.ts';
import type { RequestSpec } from './requests.ts';

// The plugin's user: its {noop} password costs nothing, while bcrypt adds about 100 ms to each request.
const USER = 'geoserver';
const PASSWORD = 's3cr3t';

/**
 * A client sending the headers of the GeoServer plugin: JSON responses, compressed. The plugin's HTTP client
 * asks for gzip, and its first accepted type is JSON.
 */
export function newClient(baseUrl: string): GeoServerAccessControlListACLAPIClient {
  return new GeoServerAccessControlListACLAPIClient({
    baseUrl,
    commonRequestParameters: {
      headers: {
        Authorization: `Basic ${encoding.b64encode(`${USER}:${PASSWORD}`)}`,
        Accept: 'application/json',
        'Accept-Encoding': 'gzip',
      },
    },
  });
}

/** Sends a generated request, tagged with its kind. */
export function send(client: GeoServerAccessControlListACLAPIClient, req: RequestSpec, params: Params = {}): Response {
  const tagged: Params = { ...params, tags: { ...params.tags, kind: req.kind } };
  switch (req.kind) {
    case 'access':
      return client.getAccessInfo(
        {
          user: req.user,
          roles: req.roles,
          sourceAddress: req.sourceAddress,
          service: req.service,
          request: req.request,
          workspace: req.workspace,
          layer: req.layer,
        },
        tagged,
      ).response;
    case 'admin':
      return client.getAdminAuthorization(
        { user: req.user, roles: req.roles, sourceAddress: req.sourceAddress, workspace: req.workspace },
        tagged,
      ).response;
    case 'summary':
      return client.getUserAccessSummary({ user: req.user, roles: req.roles }, tagged).response;
  }
}
