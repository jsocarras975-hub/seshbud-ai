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
  assert.equal(health.json.version, '3.0.2', '/health reports the backend release');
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


test('password reset without a mailer is an honest, non-enumerating 503 (2.5.0)', async () => {
  // CI configures no RESEND_API_KEY/MAIL_FROM, so reset email is
  // unavailable — identically for the real account and a stranger.
  for (const addr of [email, `nobody-${randomUUID()}@test.dev`]) {
    const r = await call('POST', '/v1/auth/password-reset/request', { email: addr });
    assert.equal(r.status, 503);
    assert.equal(r.json.code, 'reset_unavailable');
    assert.match(r.json.error, /isn't set up on this server yet/);
  }
  // Confirm with a bogus token is a plain 400 with no enumeration detail.
  const confirm = await call('POST', '/v1/auth/password-reset/confirm',
    { token: 'not-a-real-token-value', newPassword: 'password-9999' });
  assert.equal(confirm.status, 400);
  assert.match(confirm.json.error, /invalid or has expired/);
  // Short new password is called out plainly.
  const short = await call('POST', '/v1/auth/password-reset/confirm',
    { token: 'not-a-real-token-value', newPassword: 'short' });
  assert.equal(short.status, 400);
  assert.match(short.json.error, /at least 10 characters/);
});

test('gallery list carries usage; binaries require signed token or Bearer (2.5.0)', async () => {
  const list = await call('GET', '/v1/gallery', null, freshToken);
  assert.equal(list.status, 200);
  assert.deepEqual(list.json.images, []);
  assert.equal(list.json.usage.count, 0);
  assert.equal(list.json.usage.bytes, 0);
  assert.ok(list.json.usage.maxCount > 0);
  assert.ok(list.json.usage.maxBytes > 0);
  // No auth at all, and a forged signed token, are both 401.
  const id = '00000000-0000-4000-8000-000000000000';
  assert.equal((await call('GET', `/v1/gallery/${id}/thumb`)).status, 401);
  assert.equal((await call('GET', `/v1/gallery/${id}/content?t=forged.token`)).status, 401);
  // Bearer auth reaches the handler (image simply does not exist here;
  // with no S3 in CI the honest answer is 503, never a fake binary).
  const bearer = await call('GET', `/v1/gallery/${id}/thumb`, null, freshToken);
  assert.ok([404, 503].includes(bearer.status));
});

test('memories report source; manual saves are manual (2.5.0)', async () => {
  const created = await call('POST', '/v1/memories',
    { content: 'source check memory', category: 'other' }, freshToken);
  assert.equal(created.status, 201);
  assert.equal(created.json.memory.source, 'manual');
  const list = await call('GET', '/v1/memories', null, freshToken);
  const found = list.json.memories.find(m => m.id === created.json.memory.id);
  assert.equal(found?.source, 'manual');
  assert.equal((await call('DELETE', `/v1/memories/${created.json.memory.id}`, null, freshToken)).status, 204);
});

test('failed logins stay generic for wrong password and unknown email (2.5.0)', async () => {
  const wrong = await call('POST', '/v1/auth/login', { email, password: 'wrong-password' });
  assert.equal(wrong.status, 401);
  assert.equal(wrong.json.error, 'Email or password is incorrect');
  const unknown = await call('POST', '/v1/auth/login',
    { email: `ghost-${randomUUID()}@test.dev`, password: 'wrong-password' });
  assert.equal(unknown.status, 401);
  assert.equal(unknown.json.error, wrong.json.error);
});

test('sign-out-all revokes the old token and keeps this device in (2.5.0)', async () => {
  const oldToken = freshToken;
  const r = await call('POST', '/v1/auth/sign-out-all', {}, oldToken);
  assert.equal(r.status, 200);
  assert.equal(r.json.message, 'Signed out on all other devices. This device stays signed in.');
  assert.equal(r.json.user.email, email);
  assert.ok(r.json.token && r.json.token !== oldToken);
  assert.equal((await call('GET', '/v1/me', null, oldToken)).status, 401);
  freshToken = r.json.token;
  assert.equal((await call('GET', '/v1/me', null, freshToken)).status, 200);
  // Unauthenticated sign-out-all is rejected.
  assert.equal((await call('POST', '/v1/auth/sign-out-all', {})).status, 401);
});

test('Wave 3 settings keys round-trip; contact phone is rejected (2.6.0)', async () => {
  const r = await call('PATCH', '/v1/me', { settings: {
    autoLockTimeoutMinutes: 5, pauseAutoMemory: true,
    excludeJournalFromContext: true, excludeStashFromContext: false,
    unitsSystem: 'metric', currencyCode: 'USD', dailySoftCapMg: 50,
    redoseBufferMinutes: 90, shaderBudget: 'auto', groundMeContactName: 'RJ'
  } }, freshToken);
  assert.equal(r.status, 200);
  assert.equal(r.json.user.settings.pauseAutoMemory, true);
  assert.equal(r.json.user.settings.groundMeContactName, 'RJ');
  // Local-only: the strict schema must refuse to sync a phone number.
  assert.equal((await call('PATCH', '/v1/me',
    { settings: { groundMeContactPhone: '+1-555-0100' } }, freshToken)).status, 400);
  assert.equal((await call('PATCH', '/v1/me',
    { settings: { autoLockTimeoutMinutes: 121 } }, freshToken)).status, 400);
});

test('cure log CRUD is own-only and validates humidity (2.6.0)', async () => {
  const created = await call('POST', '/v1/cure',
    { stashItemId: 'ci-stash-1', humidityPercent: 62, note: 'burped', burped: true }, freshToken);
  assert.equal(created.status, 201);
  assert.equal(created.json.entry.humidityPercent, 62);
  assert.equal(created.json.entry.burped, true);
  const id = created.json.entry.id;
  const list = await call('GET', '/v1/cure?stashItemId=ci-stash-1', null, freshToken);
  assert.equal(list.status, 200);
  assert.ok(list.json.entries.some(e => e.id === id));
  const other = await call('GET', '/v1/cure?stashItemId=someone-elses-item', null, freshToken);
  assert.deepEqual(other.json.entries, []);
  assert.equal((await call('POST', '/v1/cure',
    { stashItemId: 'ci-stash-1', humidityPercent: 140 }, freshToken)).status, 400);
  assert.equal((await call('GET', '/v1/cure')).status, 401);
  assert.equal((await call('DELETE', `/v1/cure/${id}`, null, freshToken)).status, 204);
  assert.equal((await call('DELETE', `/v1/cure/${id}`, null, freshToken)).status, 404);
});

test('COA fetch degrades to manualEntry, never 500 (2.6.0)', async () => {
  assert.equal((await call('POST', '/v1/coa/fetch', { url: 'https://example.com/coa' })).status, 401);
  assert.equal((await call('POST', '/v1/coa/fetch', {}, freshToken)).status, 400);
  for (const url of ['http://example.com/coa', 'https://127.0.0.1/coa', 'https://169.254.169.254/']) {
    const r = await call('POST', '/v1/coa/fetch', { url }, freshToken);
    assert.equal(r.status, 200, url);
    assert.equal(r.json.manualEntry, true, url);
    assert.equal(r.json.extraction.thcPercent, null, url);
    assert.ok(r.json.message, url);
  }
});

test('ephemeral sesh rooms: create/join/message/poll/kick/block/report (2.8.0 Stage B)', async () => {
  // Second account joins by code; rooms carry only posted text + the
  // display name each member chose — never email/dose/health fields.
  const guestEmail = `ci-room-${randomUUID()}@test.dev`;
  const guest = await call('POST', '/v1/auth/register',
    { email: guestEmail, password: 'password-1234' });
  assert.equal(guest.status, 201);
  const guestToken = guest.json.token;

  assert.equal((await call('GET', '/v1/rooms')).status, 401);
  const created = await call('POST', '/v1/rooms',
    { title: 'CI room', displayName: 'HostBud', ttlHours: 1, maxMembers: 2 }, freshToken);
  assert.equal(created.status, 201);
  const room = created.json.room;
  assert.match(room.code, /^[ABCDEFGHJKMNPQRSTUVWXYZ23456789]{6}$/);
  assert.equal(room.role, 'host');
  assert.equal(created.json.pollAfterMs, 5000);
  assert.equal(JSON.stringify(created.json).includes('@test.dev'), false);

  // Join is case/hyphen forgiving; re-join is idempotent.
  const joined = await call('POST', '/v1/rooms/join',
    { code: room.code.toLowerCase(), displayName: 'GuestBud' }, guestToken);
  assert.equal(joined.status, 200);
  assert.equal(joined.json.room.memberCount, 2);
  assert.equal((await call('POST', '/v1/rooms/join',
    { code: room.code, displayName: 'GuestBud' }, guestToken)).status, 200);

  // Cap: maxMembers=2 and both seats are taken.
  const thirdEmail = `ci-room3-${randomUUID()}@test.dev`;
  const third = await call('POST', '/v1/auth/register',
    { email: thirdEmail, password: 'password-1234' });
  assert.equal(third.status, 201);
  const full = await call('POST', '/v1/rooms/join',
    { code: room.code, displayName: 'ThirdBud' }, third.json.token);
  assert.equal(full.status, 409);
  assert.equal(full.json.code, 'room_full');

  // Message + cursor poll: only newer messages come back.
  const posted = await call('POST', `/v1/rooms/${room.id}/messages`,
    { body: 'hello room' }, guestToken);
  assert.equal(posted.status, 201);
  assert.equal(posted.json.message.displayName, 'GuestBud');
  const poll = await call('GET',
    `/v1/rooms/${room.id}?since=${posted.json.nextCursor}`, null, freshToken);
  assert.equal(poll.status, 200);
  assert.deepEqual(poll.json.messages, []);
  assert.equal(poll.json.nextCursor, posted.json.nextCursor);
  const all = await call('GET', `/v1/rooms/${room.id}`, null, freshToken);
  assert.equal(all.json.messages.length, 1);
  assert.equal((await call('POST', `/v1/rooms/${room.id}/messages`,
    { body: 'x'.repeat(501) }, guestToken)).status, 400);
  assert.equal((await call('POST', `/v1/rooms/${room.id}/messages`,
    { body: '   ' }, guestToken)).status, 400);
  // Non-member cannot read or post.
  assert.equal((await call('GET', `/v1/rooms/${room.id}`, null, third.json.token)).status, 403);

  // My rooms lists it for both members.
  const mine = await call('GET', '/v1/rooms', null, guestToken);
  assert.ok(mine.json.rooms.some(r => r.id === room.id && r.role === 'member'));

  // Report, then host kicks: kicked member cannot rejoin.
  const guestId = joined.json.members.find(m => m.isSelf).userId;
  const report = await call('POST', `/v1/rooms/${room.id}/report`,
    { userId: guestId, reason: 'CI report' }, freshToken);
  assert.equal(report.status, 201);
  assert.equal((await call('POST', `/v1/rooms/${room.id}/kick`,
    { userId: room.hostUserId }, guestToken)).status, 403); // member cannot kick
  assert.equal((await call('POST', `/v1/rooms/${room.id}/kick`,
    { userId: guestId }, freshToken)).status, 200);
  const rejoin = await call('POST', '/v1/rooms/join',
    { code: room.code, displayName: 'GuestBud' }, guestToken);
  assert.equal(rejoin.status, 403);
  assert.equal(rejoin.json.code, 'room_kicked');

  // Block: host blocks the third user, who then cannot join a new
  // room the host creates (vague room_unavailable, never "blocked").
  const room2 = await call('POST', '/v1/rooms',
    { displayName: 'HostBud', ttlHours: 1 }, freshToken);
  assert.equal(room2.status, 201);
  const thirdJoin = await call('POST', '/v1/rooms/join',
    { code: room2.json.room.code, displayName: 'ThirdBud' }, third.json.token);
  assert.equal(thirdJoin.status, 200);
  const thirdId = thirdJoin.json.members.find(m => m.isSelf).userId;
  assert.equal((await call('POST', `/v1/rooms/${room2.json.room.id}/block`,
    { userId: thirdId }, freshToken)).status, 200);
  assert.equal((await call('POST', `/v1/rooms/${room2.json.room.id}/leave`,
    {}, third.json.token)).status, 200);
  const blockedJoin = await call('POST', '/v1/rooms/join',
    { code: room2.json.room.code, displayName: 'ThirdBud' }, third.json.token);
  assert.equal(blockedJoin.status, 403);
  assert.equal(blockedJoin.json.code, 'room_unavailable');

  // Host close deletes the room for everyone: plain 404 after.
  assert.equal((await call('DELETE', `/v1/rooms/${room2.json.room.id}`,
    null, freshToken)).status, 200);
  assert.equal((await call('GET', `/v1/rooms/${room2.json.room.id}`,
    null, freshToken)).status, 404);
  assert.equal((await call('DELETE', `/v1/rooms/${room.id}`,
    null, freshToken)).status, 200);

  assert.equal((await call('DELETE', '/v1/me',
    { password: 'password-1234' }, guestToken)).status, 204);
  assert.equal((await call('DELETE', '/v1/me',
    { password: 'password-1234' }, third.json.token)).status, 204);
});

test('account deletion immediately revokes its token', async () => {
  assert.equal((await call('DELETE', '/v1/me', { password: 'password-5678' }, freshToken)).status, 204);
  assert.equal((await call('GET', '/v1/me', null, freshToken)).status, 401);
  assert.equal((await call('POST', '/v1/images/generate', { prompt: 'a cat' }, freshToken)).status, 401);
});
