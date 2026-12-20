import { test } from 'node:test';
import assert from 'node:assert/strict';
import { createRateLimiter, decodeImage, IMAGE_EXTENSION } from '../src/security.ts';

const jpeg = Buffer.concat([Buffer.from([0xff, 0xd8, 0xff, 0xe0]), Buffer.alloc(200, 7), Buffer.from([0xff, 0xd9])]);
const png = Buffer.concat([Buffer.from([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a]), Buffer.alloc(200, 3)]);
const webp = Buffer.concat([Buffer.from('RIFF'), Buffer.from([0xc8, 0, 0, 0]), Buffer.from('WEBP'), Buffer.alloc(200, 5)]);
const notImage = Buffer.from('this is definitely not an image at all........');

test('decodeImage accepts real JPEG/PNG/WebP magic bytes', () => {
  assert.ok(decodeImage(jpeg.toString('base64'), 'image/jpeg', 1_000_000));
  assert.ok(decodeImage(png.toString('base64'), 'image/png', 1_000_000));
  assert.ok(decodeImage(webp.toString('base64'), 'image/webp', 1_000_000));
});

test('decodeImage rejects non-images and MIME/magic mismatches', () => {
  assert.equal(decodeImage(notImage.toString('base64'), 'image/jpeg', 1_000_000), null);
  assert.equal(decodeImage(jpeg.toString('base64'), 'image/png', 1_000_000), null);
  assert.equal(decodeImage(png.toString('base64'), 'image/webp', 1_000_000), null);
  assert.equal(decodeImage(jpeg.toString('base64'), 'image/gif', 1_000_000), null);
});

test('decodeImage rejects malformed base64 and oversize payloads', () => {
  assert.equal(decodeImage('!!!not-base64!!!', 'image/jpeg', 1_000_000), null);
  assert.equal(decodeImage(jpeg.toString('base64').slice(0, -3), 'image/jpeg', 1_000_000), null);
  assert.equal(decodeImage(jpeg.toString('base64'), 'image/jpeg', 100), null);
  assert.equal(decodeImage('', 'image/jpeg', 1_000_000), null);
});

test('IMAGE_EXTENSION maps every supported MIME type', () => {
  assert.deepEqual(IMAGE_EXTENSION, { 'image/jpeg': 'jpg', 'image/png': 'png', 'image/webp': 'webp' });
});

test('rate limiter allows up to the limit, then blocks', () => {
  const allow = createRateLimiter();
  assert.equal(allow('k', 3, 60_000), true);
  assert.equal(allow('k', 3, 60_000), true);
  assert.equal(allow('k', 3, 60_000), true);
  assert.equal(allow('k', 3, 60_000), false);
  assert.equal(allow('other', 3, 60_000), true);
});

test('rate limiter window slides', async () => {
  const allow = createRateLimiter();
  assert.equal(allow('k', 1, 30), true);
  assert.equal(allow('k', 1, 30), false);
  await new Promise(resolve => setTimeout(resolve, 45));
  assert.equal(allow('k', 1, 30), true);
});

test('rate limiter preserves long-window buckets during eviction', async () => {
  const allow = createRateLimiter();
  assert.equal(allow('long', 1, 60_000), true);
  await new Promise(resolve => setTimeout(resolve, 10));
  for (let i = 0; i < 10_005; i++) {
    allow(`short-${i}`, 1, 1);
  }
  assert.equal(allow('long', 1, 60_000), false);
});
