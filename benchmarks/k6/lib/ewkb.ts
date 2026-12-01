// (c) 2026 Open Source Geospatial Foundation - all rights reserved
// This code is licensed under the GPL 2.0 license, available at the root
// application directory.

/**
 * Checks the header of the geometry files before they are loaded. The service unions and reprojects areas by
 * SRID: the files must be little-endian EWKB MultiPolygons with SRID 4326.
 */

const LITTLE_ENDIAN = 1;
const SRID_FLAG = 0x20000000;
const TYPE_MASK = 0x0fffffff;
const MULTIPOLYGON = 6;
const EXPECTED_SRID = 4326;

/** What is wrong with the header of the geometry, or null when it is an SRID 4326 MultiPolygon. */
export function ewkbProblem(bytes: Uint8Array): string | null {
  const view = new DataView(bytes.buffer, bytes.byteOffset, bytes.byteLength);
  if (view.getUint8(0) !== LITTLE_ENDIAN) {
    return 'expected little-endian WKB';
  }
  const geometryType = view.getUint32(1, true);
  if ((geometryType & SRID_FLAG) === 0) {
    return 'no SRID: expected EWKB with SRID 4326';
  }
  if ((geometryType & TYPE_MASK) !== MULTIPOLYGON) {
    return `expected a MultiPolygon, got WKB type ${geometryType & TYPE_MASK}`;
  }
  const srid = view.getUint32(5, true);
  if (srid !== EXPECTED_SRID) {
    return `SRID ${srid}: expected SRID 4326`;
  }
  return null;
}
