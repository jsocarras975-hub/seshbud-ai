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
  const text = await res.text();
  let json = {};
  try { json = JSON.parse(text); } catch { /* 204 or csv etc. */ }
  return { status: res.status, json, headers: res.headers, text };
}

const JPEG = Buffer.concat([Buffer.from([0xff, 0xd8, 0xff, 0xe0]), Buffer.alloc(200, 7), Buffer.from([0xff, 0xd9])]).toString('base64');
const NOT_IMAGE = Buffer.from('this is definitely not an image at all........').toString('base64');

before(async () => {
  const health = await call('GET', '/health');
  assert.equal(health.status, 200, 'API must be running for integration tests');
  assert.equal(health.json.version, '2.1.0', '/health reports the backend release');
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


test('sesh sessions, dose log, and check-ins round-trip (1.6.0)', async () => {
  const started = await call('POST', '/v1/sesh/start',
    { method: 'flower', strainName: 'CI Kush' }, freshToken);
  assert.equal(started.status, 201);
  const sessionId = started.json.session.id;
  assert.ok(sessionId && !started.json.session.ended_at);

  const dose = await call('POST', '/v1/doses',
    { sessionId, method: 'flower', amountLabel: '1 bowl', strainName: 'CI Kush' }, freshToken);
  assert.equal(dose.status, 201);
  const edible = await call('POST', '/v1/doses',
    { method: 'edible', amountLabel: '1 gummy', mg: 10 }, freshToken);
  assert.equal(edible.status, 201);
  assert.equal((await call('POST', '/v1/doses', { method: 'bogus' }, freshToken)).status, 400);
  assert.equal((await call('POST', '/v1/doses',
    { sessionId: '00000000-0000-4000-8000-000000000000' }, freshToken)).status, 404);

  const overview = await call('GET', '/v1/sesh', null, freshToken);
  assert.equal(overview.status, 200);
  assert.equal(overview.json.active.id, sessionId);
  assert.equal(overview.json.stats.dosesToday, 2);
  assert.equal(overview.json.stats.daysSinceLastDose, 0);
  assert.ok(overview.json.stats.sessionsThisWeek >= 1);

  const checkin = await call('POST', '/v1/checkins',
    { mood: 4, sleep: 3, pain: 2, note: 'ci day' }, freshToken);
  assert.equal(checkin.status, 201);
  const updated = await call('POST', '/v1/checkins',
    { mood: 5, sleep: 4, pain: 1, note: 'better' }, freshToken);
  assert.equal(updated.status, 201);
  assert.equal((await call('POST', '/v1/checkins',
    { mood: 9, sleep: 3, pain: 2 }, freshToken)).status, 400);
  const checkins = await call('GET', '/v1/checkins?days=30', null, freshToken);
  assert.equal(checkins.json.checkins.length, 1);
  assert.equal(checkins.json.checkins[0].mood, 5);

  const ended = await call('POST', `/v1/sesh/${sessionId}/end`, {}, freshToken);
  assert.equal(ended.status, 200);
  assert.ok(ended.json.session.ended_at);
  assert.equal((await call('GET', '/v1/sesh', null, freshToken)).json.active, null);

  assert.equal((await call('DELETE', `/v1/doses/${dose.json.dose.id}`, null, freshToken)).status, 204);
  assert.equal((await call('DELETE', `/v1/doses/${dose.json.dose.id}`, null, freshToken)).status, 404);
  const doses = await call('GET', '/v1/doses?days=7', null, freshToken);
  assert.equal(doses.json.doses.length, 1);
});

test('image edit without a provider configured is an honest 503', async () => {
  const r = await call('POST', '/v1/images/edit',
    { prompt: 'make it purple', imageData: JPEG, imageMime: 'image/jpeg' }, freshToken);
  assert.equal(r.status, 503);
});

test('settings PATCH merges, deep-merges contextSources, and GET returns them (1.9.0)', async () => {
  const first = await call('PATCH', '/v1/me', {
    displayName: 'CI Bud',
    settings: {
      customInstructions: 'Keep it playful',
      responseLength: 'brief',
      contextSources: { stash: false, journal: true },
      colorMode: 'oled',
      smokeMode: 'subtle',
      defaultMethod: 'vape',
      edibleTimerMinutes: 90
    }
  }, freshToken);
  assert.equal(first.status, 200);
  assert.equal(first.json.user.display_name, 'CI Bud');
  assert.equal(first.json.user.settings.customInstructions, 'Keep it playful');
  assert.equal(first.json.user.settings.contextSources.stash, false);

  // Second PATCH touches one nested toggle + one new key: everything else
  // from the first PATCH must survive (merge, not replace).
  const second = await call('PATCH', '/v1/me', {
    settings: { contextSources: { memories: false }, textScale: 1.1 }
  }, freshToken);
  assert.equal(second.status, 200);
  const s = second.json.user.settings;
  assert.equal(s.customInstructions, 'Keep it playful');
  assert.equal(s.responseLength, 'brief');
  assert.equal(s.colorMode, 'oled');
  assert.equal(s.textScale, 1.1);
  assert.deepEqual(s.contextSources, { stash: false, journal: true, memories: false });

  const me = await call('GET', '/v1/me', null, freshToken);
  assert.deepEqual(me.json.user.settings, s);

  // Validation: unknown keys, bad enums, out-of-range numbers, empty patch.
  assert.equal((await call('PATCH', '/v1/me', { settings: { bogusKey: 1 } }, freshToken)).status, 400);
  assert.equal((await call('PATCH', '/v1/me', { settings: { responseLength: 'novel' } }, freshToken)).status, 400);
  assert.equal((await call('PATCH', '/v1/me', { settings: {} }, freshToken)).status, 400);
});

test('memory and strain PATCH edit in place with ownership checks (1.9.0)', async () => {
  const memory = await call('POST', '/v1/memories', { content: 'likes sativa', category: 'preference' }, freshToken);
  assert.equal(memory.status, 201);
  const mid = memory.json.memory.id;
  const edited = await call('PATCH', `/v1/memories/${mid}`, { content: 'likes indica at night' }, freshToken);
  assert.equal(edited.status, 200);
  assert.equal(edited.json.memory.content, 'likes indica at night');
  assert.equal(edited.json.memory.category, 'preference'); // untouched field survives
  assert.equal((await call('PATCH', '/v1/memories/00000000-0000-4000-8000-000000000000',
    { content: 'nope' }, freshToken)).status, 404);

  const strain = await call('POST', '/v1/strains',
    { strain: 'CI Kush', effects: 'giggly', rating: 4, notes: 'first try' }, freshToken);
  assert.equal(strain.status, 201);
  const sid = strain.json.strain.id;
  const reRated = await call('PATCH', `/v1/strains/${sid}`, { rating: 5 }, freshToken);
  assert.equal(reRated.status, 200);
  assert.equal(reRated.json.strain.rating, 5);
  assert.equal(reRated.json.strain.effects, 'giggly'); // partial: no default reset
  assert.equal(reRated.json.strain.notes, 'first try');
  assert.equal((await call('PATCH', `/v1/strains/${sid}`, { rating: 9 }, freshToken)).status, 400);
});

test('data export returns the user\'s data without secrets (1.9.0)', async () => {
  const r = await call('GET', '/v1/me/export', null, freshToken);
  assert.equal(r.status, 200);
  assert.equal(r.json.user.email, email);
  assert.equal(r.json.user.password_hash, undefined);
  assert.equal(r.json.user.token_version, undefined);
  assert.equal(r.json.user.settings.responseLength, 'brief');
  assert.ok(Array.isArray(r.json.memories) && r.json.memories.some(m => m.content === 'likes indica at night'));
  assert.ok(Array.isArray(r.json.strains) && r.json.strains.some(s => s.strain === 'CI Kush' && s.rating === 5));
  assert.ok(Array.isArray(r.json.conversations));
  assert.ok(Array.isArray(r.json.messages));
  assert.ok(Array.isArray(r.json.stash));
  assert.ok(Array.isArray(r.json.seshSessions) && r.json.seshSessions.length >= 1);
  assert.ok(Array.isArray(r.json.doses) && r.json.doses.length >= 1);
  assert.ok(Array.isArray(r.json.checkins) && r.json.checkins.length >= 1);
  assert.equal(r.json.truncated.memories, false);
});

test('stash and strain budget/potency fields round-trip (2.0.0)', async () => {
  const created = await call('POST', '/v1/stash', {
    strainName: 'CI Gelato', grams: 7, type: 'flower',
    thcPercent: 24.5, cbdPercent: 0.2, terpenes: ['Caryophyllene', 'limonene'], pricePerGram: 10
  }, freshToken);
  assert.equal(created.status, 201);
  assert.equal(created.json.item.thc_percent, 24.5);
  assert.equal(created.json.item.price_per_gram, 10);
  assert.deepEqual(created.json.item.terpenes, ['caryophyllene', 'limonene']);
  const itemId = created.json.item.id;

  const patched = await call('PATCH', `/v1/stash/${itemId}`, { pricePerGram: 12, thcPercent: null }, freshToken);
  assert.equal(patched.status, 200);
  assert.equal(patched.json.item.price_per_gram, 12);
  assert.equal(patched.json.item.thc_percent, null); // explicit null clears
  assert.equal(patched.json.item.cbd_percent, 0.2); // untouched survives
  assert.equal((await call('POST', '/v1/stash',
    { strainName: 'Bad', thcPercent: 140 }, freshToken)).status, 400);

  const strain = await call('POST', '/v1/strains', {
    strain: 'CI Gelato', rating: 5, effects: 'calm',
    thcPercent: 24.5, terpenes: ['caryophyllene'], pricePerGram: 12
  }, freshToken);
  assert.equal(strain.status, 201);
  assert.equal(strain.json.strain.thc_percent, 24.5);
  assert.deepEqual(strain.json.strain.terpenes, ['caryophyllene']);
  const list = await call('GET', '/v1/strains', null, freshToken);
  assert.ok(list.json.strains.some(s => s.id === strain.json.strain.id && s.price_per_gram === 12));
});

test('actions propose without executing, execute only on confirm (2.0.0)', async () => {
  const before = await call('GET', '/v1/doses?days=7', null, freshToken);
  const proposed = await call('POST', '/v1/actions/propose',
    { message: 'log a 10mg edible' }, freshToken);
  assert.equal(proposed.status, 200);
  assert.equal(proposed.json.actions.length, 1);
  const action = proposed.json.actions[0];
  assert.equal(action.type, 'log_dose');
  assert.equal(action.requiresConfirmation, true);
  assert.equal(action.payload.timerMinutes, 90);

  // Propose alone must not write anything.
  const afterPropose = await call('GET', '/v1/doses?days=7', null, freshToken);
  assert.equal(afterPropose.json.doses.length, before.json.doses.length);

  const executed = await call('POST', '/v1/actions/execute',
    { type: action.type, payload: action.payload }, freshToken);
  assert.equal(executed.status, 201);
  assert.ok(executed.json.result.dose.id);
  // A prior edible was logged earlier in this suite, so the guardrail fires.
  assert.equal(executed.json.edibleGuardrail.warnRedose, true);
  assert.equal(executed.json.edibleGuardrail.timerMinutes, 90);
  const afterExecute = await call('GET', '/v1/doses?days=7', null, freshToken);
  assert.equal(afterExecute.json.doses.length, before.json.doses.length + 1);

  assert.equal((await call('POST', '/v1/actions/execute',
    { type: 'bogus', payload: {} }, freshToken)).status, 400);
  assert.equal((await call('POST', '/v1/actions/execute',
    { type: 'adjust_stash', payload: { deltaGrams: 1 } }, freshToken)).status, 400);
  const adjusted = await call('POST', '/v1/actions/execute',
    { type: 'adjust_stash', payload: { strainName: 'CI Gelato', deltaGrams: -0.5 } }, freshToken);
  assert.equal(adjusted.status, 200);
  assert.equal(adjusted.json.result.item.grams, 6.5);

  const memory = await call('POST', '/v1/actions/execute',
    { type: 'add_memory', payload: { content: 'likes CI gelato', category: 'preference' } }, freshToken);
  assert.equal(memory.status, 201);
});

test('dose onset stamps feeling/peaking with ownership checks (2.0.0)', async () => {
  const dose = await call('POST', '/v1/doses', { method: 'edible', mg: 5 }, freshToken);
  assert.equal(dose.status, 201);
  const id = dose.json.dose.id;
  assert.equal(dose.json.dose.onset_feeling_at, null);
  const feeling = await call('PATCH', `/v1/doses/${id}/onset`, { phase: 'feeling' }, freshToken);
  assert.equal(feeling.status, 200);
  assert.ok(feeling.json.dose.onset_feeling_at);
  assert.equal(feeling.json.dose.onset_peak_at, null);
  const peaking = await call('PATCH', `/v1/doses/${id}/onset`, { phase: 'peaking' }, freshToken);
  assert.ok(peaking.json.dose.onset_peak_at);
  assert.equal((await call('PATCH', `/v1/doses/${id}/onset`, { phase: 'bogus' }, freshToken)).status, 400);
  assert.equal((await call('PATCH', '/v1/doses/00000000-0000-4000-8000-000000000000/onset',
    { phase: 'feeling' }, freshToken)).status, 404);
});

test('gallery meta, filters, scanner fallback, insights (2.0.0)', async () => {
  // No S3 in CI, so no image rows exist: meta on a missing image is a 404,
  // and filtered lists are empty rather than errors.
  assert.equal((await call('PATCH', '/v1/gallery/00000000-0000-4000-8000-000000000000/meta',
    { favorite: true, tags: ['ci'] }, freshToken)).status, 404);
  assert.equal((await call('PATCH', '/v1/gallery/00000000-0000-4000-8000-000000000000/meta',
    {}, freshToken)).status, 400);
  const favorites = await call('GET', '/v1/gallery?favorite=true', null, freshToken);
  assert.equal(favorites.status, 200);
  assert.deepEqual(favorites.json.images, []);
  assert.equal((await call('GET', '/v1/gallery?tag=ci', null, freshToken)).status, 200);
  assert.equal((await call('GET', '/v1/gallery?favorite=maybe', null, freshToken)).status, 400);

  // Scanner: auth + magic bytes first, then honest manual fallback (no Groq key in CI).
  assert.equal((await call('POST', '/v1/scan/label',
    { imageBase64: JPEG, mimeType: 'image/jpeg' })).status, 401);
  assert.equal((await call('POST', '/v1/scan/label',
    { imageBase64: NOT_IMAGE, mimeType: 'image/jpeg' }, freshToken)).status, 400);
  const scan = await call('POST', '/v1/scan/label',
    { imageBase64: JPEG, mimeType: 'image/jpeg' }, freshToken);
  assert.equal(scan.status, 503);
  assert.equal(scan.json.manualEntry, true);
  assert.equal(scan.json.extraction.strain, null);
  assert.deepEqual(scan.json.extraction.terpenes, []);

  const insights = await call('GET', '/v1/insights/sweet-spot', null, freshToken);
  assert.equal(insights.status, 200);
  assert.ok(insights.json.sampleCounts.doses >= 1);
  assert.ok(insights.json.sampleCounts.strainLogs >= 1);
  assert.ok(Array.isArray(insights.json.insights) && insights.json.insights.length >= 1);
  assert.ok(insights.json.topTerpenes.some(t => t.name === 'caryophyllene'));
  assert.equal(insights.json.weeklySpend.avgPricePerGram, 12);
});

test('insights empty state for a brand-new user (2.0.0)', async () => {
  const email2 = `ci-empty-${randomUUID()}@test.dev`;
  const reg = await call('POST', '/v1/auth/register', { email: email2, password: 'password-1234' });
  assert.equal(reg.status, 201);
  const insights = await call('GET', '/v1/insights/sweet-spot', null, reg.json.token);
  assert.equal(insights.status, 200);
  assert.equal(insights.json.sampleCounts.doses, 0);
  assert.equal(insights.json.idealDoseMg, null);
  assert.equal(insights.json.bestTiming, null);
  assert.equal(insights.json.weeklySpend.estimated, null);
  assert.ok(insights.json.insights.length >= 1);
  assert.equal((await call('DELETE', '/v1/me', { password: 'password-1234' }, reg.json.token)).status, 204);
});

test('Wave 2/3: X-Request-Id, conversation rename, strict patches, CSV export, and analytics', async () => {
  const health = await call('GET', '/health');
  assert.ok(health.headers.get('x-request-id'));
  const me = await call('GET', '/v1/me', null, freshToken);
  assert.ok(me.headers.get('x-request-id'));

  const created = await call('POST', '/v1/conversations', { title: 'Original' }, freshToken);
  assert.equal(created.status, 201);
  const convId = created.json.conversation.id;
  const renamed = await call('PATCH', `/v1/conversations/${convId}`, { title: 'Renamed Chat' }, freshToken);
  assert.equal(renamed.status, 200);
  assert.equal(renamed.json.conversation.title, 'Renamed Chat');
  assert.equal((await call('PATCH', `/v1/conversations/${convId}`, { title: '   ' }, freshToken)).status, 400);
  assert.equal((await call('PATCH', `/v1/conversations/${convId}`, { title: 'a'.repeat(121) }, freshToken)).status, 400);
  assert.equal((await call('PATCH', `/v1/conversations/${convId}`, { title: 'Ok', extra: true }, freshToken)).status, 400);
  assert.equal((await call('PATCH', '/v1/conversations/00000000-0000-4000-8000-000000000000', { title: 'Ghost' }, freshToken)).status, 404);
  assert.equal((await call('DELETE', `/v1/conversations/${convId}`, null, freshToken)).status, 204);

  assert.equal((await call('PATCH', '/v1/me', { unexpectedField: 1 }, freshToken)).status, 400);
  assert.equal((await call('PATCH', '/v1/stash/00000000-0000-4000-8000-000000000000', { unexpectedField: 1 }, freshToken)).status, 400);

  const csv = await call('GET', '/v1/me/export/csv?type=doses', null, freshToken);
  assert.equal(csv.status, 200);
  assert.match(csv.headers.get('content-type') ?? '', /^text\/csv/i);
  assert.match(csv.text, /^logged_at,method,strain_name,amount_label,mg,onset_feeling_at,onset_peak_at/);
  assert.equal((await call('GET', '/v1/me/export/csv?type=invalid', null, freshToken)).status, 400);

  const insights = await call('GET', '/v1/insights/sweet-spot', null, freshToken);
  assert.equal(insights.status, 200);
  assert.ok(insights.json.wellnessAverages && typeof insights.json.wellnessAverages.days === 'number');
  assert.ok(insights.json.stashRunway && typeof insights.json.stashRunway.totalGrams === 'number');
});

test('account deletion immediately revokes its token', async () => {
  assert.equal((await call('DELETE', '/v1/me', { password: 'password-5678' }, freshToken)).status, 204);
  assert.equal((await call('GET', '/v1/me', null, freshToken)).status, 401);
  assert.equal((await call('POST', '/v1/images/generate', { prompt: 'a cat' }, freshToken)).status, 401);
});
