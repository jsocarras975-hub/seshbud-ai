// Security helpers shared by the API server and its unit tests.

// Per-account / per-identity sliding-window rate limiter, layered on top of
// the global per-IP limiter. In-memory, so limits are per instance: move to
// Redis (or the database) before running more than one API instance.
export function createRateLimiter() {
  const rateBuckets = new Map<string, number[]>();
  return function allowRate(key: string, limit: number, windowMs: number): boolean {
    const now = Date.now();
    const hits = (rateBuckets.get(key) ?? []).filter(ts => now - ts < windowMs);
    if (hits.length >= limit) { rateBuckets.set(key, hits); return false; }
    hits.push(now);
    rateBuckets.set(key, hits);
    if (rateBuckets.size > 10_000) {
      for (const [k, v] of rateBuckets) {
        if (!v.length || now - v[v.length - 1] >= windowMs) rateBuckets.delete(k);
        if (rateBuckets.size <= 10_000) break;
      }
    }
    return true;
  };
}

export const allowRate = createRateLimiter();

// Strict base64 + magic-byte check so the declared MIME type is never trusted.
const IMAGE_MAGIC: Record<string, (b: Buffer) => boolean> = {
  'image/jpeg': b => b.length > 3 && b[0] === 0xff && b[1] === 0xd8 && b[2] === 0xff,
  'image/png': b => b.length > 8 && b.subarray(0, 8).equals(Buffer.from([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a])),
  'image/webp': b => b.length > 12 && b.subarray(0, 4).toString('ascii') === 'RIFF' && b.subarray(8, 12).toString('ascii') === 'WEBP'
};
export const IMAGE_EXTENSION: Record<string, string> = {
  'image/jpeg': 'jpg', 'image/png': 'png', 'image/webp': 'webp'
};
export function decodeImage(base64: string, mime: string, maxBytes: number): Buffer | null {
  if (!/^[A-Za-z0-9+/]+={0,2}$/.test(base64) || base64.length % 4 !== 0) return null;
  const buffer = Buffer.from(base64, 'base64');
  if (!buffer.length || buffer.length > maxBytes) return null;
  return IMAGE_MAGIC[mime]?.(buffer) ? buffer : null;
}
