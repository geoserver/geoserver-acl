// (c) 2026 Open Source Geospatial Foundation - all rights reserved
// This code is licensed under the GPL 2.0 license, available at the root
// application directory.

/**
 * Zipf popularity: the item of rank k (from 1) is picked with a weight of 1 / k^s. Real traffic favors a few
 * users and layers, and a uniform pick would understate the cache hit ratio.
 */

/** The cumulative probabilities of ranks 0 to n - 1. The last one is exactly 1. */
export function zipfCdf(n: number, s: number): Float64Array {
  const cdf = new Float64Array(n);
  let total = 0;
  for (let rank = 0; rank < n; rank++) {
    total += 1 / Math.pow(rank + 1, s);
    cdf[rank] = total;
  }
  for (let rank = 0; rank < n; rank++) {
    cdf[rank] /= total;
  }
  cdf[n - 1] = 1;
  return cdf;
}

/** The rank picked by a uniform number u in [0, 1): the first rank whose cumulative probability exceeds u. */
export function zipfIndex(cdf: Float64Array, u: number): number {
  let low = 0;
  let high = cdf.length - 1;
  while (low < high) {
    const middle = (low + high) >>> 1;
    if (u < cdf[middle]) {
      high = middle;
    } else {
      low = middle + 1;
    }
  }
  return low;
}
