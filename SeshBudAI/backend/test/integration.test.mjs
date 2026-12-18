// Integration tests against a running API + real PostgreSQL.
// CI starts both; locally: start Postgres, run `npm run db:init`,
// `JWT_SECRET=... npm start`, then `npm run test:integration`.
// No GROQ_API_KEY / OPENAI_API_KEY / S3 is configured, so provider-backed
// routes are asserted at their "not configured" boundary (503) after auth,
// validation, and rate-limit checks have passed.
import { test, before } from 'node:test';
import assert from 'node:assert/strict';
import { randomUUID } from 'node:crypto';

const base = process.env.TEST_BASE_URL ?? 'http://127.0.0.1:8787';
const email = `ci-${randomUUID()}@test.dev`;
let token;
let freshToken;

async function call(method, path, body, auth) {
  const res = await fetch(base + path, {
    method,
    headers: {
      ...(body ? { 'Content-Type': 'application/json' } : {}),
      ...(auth ? { Authorization: `Bearer ${auth}` } : {})
    },
    body: body ? JSON.stringify(body) : undefined
  });
  let json = {};
  try { json = JSON.parse(await res.text()); } catch { /* 204 etc. */ }
  return { status: res.status, json };
}

const JPEG = Buffer.concat([Buffer.from([0xff, 0xd8, 0xff, 0xe0]), Buffer.alloc(200, 7), Buffer.from([0xff, 0xd9])]).toString('base64');
const NOT_IMAGE = Buffer.from('this is definitely not an image at all........').toString('base64');

before(async () => {
  const health = await call('GET', '/health');
  assert.equal(health.status, 200, 'API must be running for integration tests');
});

test('register, then authenticated request works', async () => {
  const r = await call('POST', '/v1/auth/register', { email, password: 'password-1234' });
  assert.equal(r.status, 201);
  token = r.json.token;
  assert.ok(token);
  const me = await call('GET', '/v1/me', null, token);
  assert.equal(me.status, 200);
  assert.equal(me.json.user.email, email);
});

test('unauthenticated and bad-token requests are rejected', async () => {
  assert.equal((await call('GET', '/v1/me')).status, 401);
  assert.equal((await call('GET', '/v1/me', null, 'not-a-token')).status, 401);
});

test('password change revokes the old token and returns a fresh one', async () => {
  const r = await call('PATCH', '/v1/me/password',
    { currentPassword: 'password-1234', newPassword: 'password-5678' }, token);
  assert.equal(r.status, 200);
  freshToken = r.json.token;
  assert.ok(freshToken && freshToken !== token);
  assert.equal((await call('GET', '/v1/me', null, token)).status, 401);
  assert.equal((await call('POST', '/v1/chat', { messages: [{ role: 'user', content: 'hi' }] }, token)).status, 401);
  assert.equal((await call('GET', '/v1/me', null, freshToken)).status, 200);
});

test('login works with the new password and fails with the old', async () => {
  assert.equal((await call('POST', '/v1/auth/login', { email, password: 'password-1234' })).status, 401);
  const r = await call('POST', '/v1/auth/login', { email, password: 'password-5678' });
  assert.equal(r.status, 200);
  freshToken = r.json.token;
});

test('image validation rejects fakes and accepts real magic bytes', async () => {
  const fake = await call('POST', '/v1/chat',
    { messages: [{ role: 'user', content: 'what is this' }], imageData: NOT_IMAGE, imageMime: 'image/jpeg' }, freshToken);
  assert.equal(fake.status, 400);
  const real = await call('POST', '/v1/chat',
    { messages: [{ role: 'user', content: 'what is this' }], imageData: JPEG, imageMime: 'image/jpeg' }, freshToken);
  assert.equal(real.status, 503); // valid image, Groq not configured in CI
  const galleryFake = await call('POST', '/v1/gallery',
    { fileName: 'x.jpg', mimeType: 'image/jpeg', imageBase64: NOT_IMAGE }, freshToken);
  assert.equal(galleryFake.status, 400);
});

test('chat rejects trailing assistant messages', async () => {
  const r = await call('POST', '/v1/chat',
    { messages: [{ role: 'user', content: 'hi' }, { role: 'assistant', content: 'trailing' }] }, freshToken);
  assert.equal(r.status, 400);
});

test('conversations and memories round-trip with ownership checks', async () => {
  const created = await call('POST', '/v1/conversations', { title: 'CI chat' }, freshToken);
  assert.equal(created.status, 201);
  const id = created.json.conversation.id;
  assert.equal((await call('GET', `/v1/conversations/${id}/messages`, null, freshToken)).status, 200);
  assert.equal((await call('DELETE', `/v1/conversations/${id}`, null, freshToken)).status, 204);
  assert.equal((await call('DELETE', `/v1/conversations/${id}`, null, freshToken)).status, 404);

  const memory = await call('POST', '/v1/memories', { content: 'likes CI', category: 'preference' }, freshToken);
  assert.equal(memory.status, 201);
  assert.equal((await call('DELETE', `/v1/memories/${memory.json.memory.id}`, null, freshToken)).status, 204);
});

test('ready reports database capability without secrets', async () => {
  const r = await call('GET', '/ready');
  assert.equal(r.json.database, true);
  assert.equal(r.json.providers.groq, false);
  assert.equal(r.status, 503);
});

test('account deletion immediately revokes its token', async () => {
  assert.equal((await call('DELETE', '/v1/me', { password: 'password-5678' }, freshToken)).status, 204);
  assert.equal((await call('GET', '/v1/me', null, freshToken)).status, 401);
  assert.equal((await call('POST', '/v1/images/generate', { prompt: 'a cat' }, freshToken)).status, 401);
});
