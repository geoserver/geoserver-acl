// (c) 2026 Open Source Geospatial Foundation - all rights reserved
// This code is licensed under the GPL 2.0 license, available at the root
// application directory.

/**
 * Seeded pseudo-random numbers. Benchmarks need the same data and the same requests in each run: Math.random()
 * cannot be seeded.
 */

const UINT32_RANGE = 4294967296;
const GOLDEN_RATIO_32 = 0x9e3779b9;

/** A generator of numbers in [0, 1), the same sequence for the same seed. */
export function mulberry32(seed: number): () => number {
  let state = seed >>> 0;
  return () => {
    state = (state + 0x6d2b79f5) >>> 0;
    let t = state;
    t = Math.imul(t ^ (t >>> 15), t | 1);
    t ^= t + Math.imul(t ^ (t >>> 7), t | 61);
    return ((t ^ (t >>> 14)) >>> 0) / UINT32_RANGE;
  };
}

/**
 * A number in [0, 1) for a position in a sequence, without state. Virtual users can compute request number n in
 * any order and get the same request. Each stream gives an independent number for the same position.
 */
export function randomAt(seed: number, index: number, stream: number): number {
  let hash = mix32(seed + GOLDEN_RATIO_32);
  hash = mix32((hash ^ index) + GOLDEN_RATIO_32);
  hash = mix32((hash ^ Math.imul(stream, GOLDEN_RATIO_32)) + GOLDEN_RATIO_32);
  return hash / UINT32_RANGE;
}

/** The finalizer of MurmurHash3: spreads each input bit over the 32 output bits. */
function mix32(value: number): number {
  let hash = value >>> 0;
  hash ^= hash >>> 16;
  hash = Math.imul(hash, 0x85ebca6b);
  hash ^= hash >>> 13;
  hash = Math.imul(hash, 0xc2b2ae35);
  hash ^= hash >>> 16;
  return hash >>> 0;
}
