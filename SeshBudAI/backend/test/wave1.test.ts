// SeshBudAI 2.4.1 Wave 1 backend hotfix tests: timezone bucketing,
// settings schema additions, terpene validation + null clearing,
// streaming done-before-extraction ordering, regenerate dedupe, honest
// insights spend/runway, and the shared contracts/ golden fixtures.
import assert from 'node:assert/strict';
import test from 'node:test';
import { readFileSync } from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import {
  isValidTimeZone, localDayKey, localHour, resolveTimeZone, startOfLocalDay
} from '../src/timezone.js';
import {
  actionPayloadSchemas, chatSchema, galleryListSchema, isRegenerateRequest,
  proposedActionSchema, scannerEnvelopeSchema, settingsSchema,
  stashPatchSchema, strainPatchSchema
} from '../src/contracts.js';
import { finalizeStreamedTurn, planPersist, trimRegeneratedHistory } from '../src/chatTurn.js';
import { computeSweetSpot } from '../src/insights.js';
import { parseLabelExtraction } from '../src/labelScan.js';

const contractsDir = path.join(
  path.dirname(fileURLToPath(import.meta.url)), '..', '..', 'contracts');
const fixture = (name: string) =>
  JSON.parse(readFileSync(path.join(contractsDir, name), 'utf8'));

// --- timezone --------------------------------------------------------------

test('timezone validation accepts IANA names and rejects offsets/abbreviations', () => {
  assert.equal(isValidTimeZone('America/Chicago'), true);
  assert.equal(isValidTimeZone('UTC'), true);
  assert.equal(isValidTimeZone('Etc/UTC'), true);
  assert.equal(isValidTimeZone('+05:00'), false);
  assert.equal(isValidTimeZone('CST'), false);
  assert.equal(isValidTimeZone('Not/AZone'), false);
  assert.equal(isValidTimeZone(''), false);
  assert.equal(isValidTimeZone(undefined), false);
  assert.equal(resolveTimeZone('garbage'), 'UTC');
  assert.equal(resolveTimeZone(undefined), 'UTC');
  assert.equal(resolveTimeZone('Etc/UTC'), 'UTC');
});

test('Chicago evening dose buckets to local day/hour, not UTC tomorrow', () => {
  // 2026-12-31 20:30 CST = 2027-01-01 02:30 UTC.
  const evening = new Date('2027-01-01T02:30:00Z');
  assert.equal(localDayKey(evening, 'America/Chicago'), '2026-12-31');
  assert.equal(localHour(evening, 'America/Chicago'), 20);
  assert.equal(localDayKey(evening, 'UTC'), '2027-01-01');
  // Local midnight start-of-day: 2026-12-31 00:00 CST = 06:00 UTC.
  assert.equal(startOfLocalDay(evening, 'America/Chicago').toISOString(),
    '2026-12-31T06:00:00.000Z');
  // Summer DST: 2026-07-04 21:00 CDT = 2026-07-05 02:00 UTC; midnight CDT = 05:00 UTC.
  const summer = new Date('2026-07-05T02:00:00Z');
  assert.equal(localDayKey(summer, 'America/Chicago'), '2026-07-04');
  assert.equal(localHour(summer, 'America/Chicago'), 21);
  assert.equal(startOfLocalDay(summer, 'America/Chicago').toISOString(),
    '2026-07-04T05:00:00.000Z');
});

test('Sweet Spot hour buckets and check-in mood use the user timezone', () => {
  const res = computeSweetSpot({
    now: new Date('2027-01-01T04:00:00Z'), // 2026-12-31 22:00 CST
    timezone: 'America/Chicago',
    doses: [
      // 20:30 CST on Dec 31 (02:30 UTC Jan 1): evening bucket locally.
      { method: 'flower', amount_label: '0.5g', mg: null, strain_name: 'Gelato', logged_at: '2027-01-01T02:30:00Z' },
      { method: 'flower', amount_label: '0.5g', mg: null, strain_name: 'Gelato', logged_at: '2027-01-01T03:30:00Z' }
    ],
    checkins: [{ day: '2026-12-31', mood: 5, sleep: 4, pain: 1 }],
    strains: [],
    stash: [{ strain_name: 'Gelato', grams: 7, price_per_gram: 10, type: 'flower' }]
  });
  assert.equal(res.timezone, 'America/Chicago');
  assert.equal(res.bestTiming?.startHour, 18); // evening 6pm-9pm + night 9pm-12am tie -> first max wins? counts 1/1
  assert.equal(res.bestTiming?.avgMood, 5); // matched Dec 31 check-in, not Jan 1
  assert.equal(res.weeklySpend.windowEndDay, '2026-12-31');
  assert.equal(res.weeklySpend.gramsLast7Days, 1);
});

// --- settings schema -------------------------------------------------------

test('settings schema accepts depthIntensity, depthUltraMigrated, timezone, budPersona', () => {
  const parsed = settingsSchema.safeParse({
    depthIntensity: 'ultra', depthUltraMigrated: true,
    timezone: 'America/Chicago', budPersona: 'chillBud', colorMode: 'midnight'
  });
  assert.equal(parsed.success, true);
  if (parsed.success) {
    assert.equal(parsed.data.depthIntensity, 'ultra');
    assert.equal(parsed.data.timezone, 'America/Chicago');
  }
  assert.equal(settingsSchema.safeParse({ depthIntensity: 'max' }).success, false);
  assert.equal(settingsSchema.safeParse({ timezone: '+05:00' }).success, false);
  assert.equal(settingsSchema.safeParse({ timezone: 'CST' }).success, false);
  assert.equal(settingsSchema.safeParse({ nope: true }).success, false);
});

test('voice settings keys are accepted consistently and mirrored', () => {
  // Web spelling (nested) mirrors to Android top-level spelling.
  const web = settingsSchema.parse({ voice: { autoSend: false, silenceSec: 4, autoListen: true } });
  assert.equal(web.voiceSilenceSeconds, 4);
  assert.equal(web.autoListenAfterTts, true);
  assert.equal(web.voiceAutoSend, false);
  // Android spelling (top-level) mirrors to nested web spelling.
  const android = settingsSchema.parse({ voiceSilenceSeconds: 3, autoListenAfterTts: false });
  assert.equal(android.voice?.silenceSec, 3);
  assert.equal(android.voice?.autoListen, false);
  // Alias spellings inside voice work too; explicit values never overwritten.
  const alias = settingsSchema.parse({
    voiceSilenceSeconds: 5, voice: { silenceSeconds: 6, autoListenAfterTts: true }
  });
  assert.equal(alias.voiceSilenceSeconds, 5);
  assert.equal(alias.voice?.silenceSec, 5);
  assert.equal(alias.voice?.silenceSeconds, 6);
  assert.equal(alias.autoListenAfterTts, true);
  // Empty stays empty (PATCH handler rejects it).
  assert.deepEqual(settingsSchema.parse({}), {});
});

// --- terpenes + null clearing ----------------------------------------------

test('terpene array stays strict; explicit null clears thc/cbd/price/terpenes', () => {
  const ok = stashPatchSchema.parse({
    terpenes: ['Myrcene', 'myrcene', ' Limonene '],
    thcPercent: null, cbdPercent: null, pricePerGram: null
  });
  assert.deepEqual(ok.terpenes, ['myrcene', 'limonene']);
  assert.equal(ok.thcPercent, null);
  // Null terpenes = clear (handlers store []).
  assert.equal(stashPatchSchema.parse({ terpenes: null }).terpenes, null);
  assert.equal(strainPatchSchema.parse({ terpenes: null, thcPercent: null }).terpenes, null);
  // Strictness: non-strings, blanks, oversize lists, unknown keys rejected.
  assert.equal(stashPatchSchema.safeParse({ terpenes: [42] }).success, false);
  assert.equal(stashPatchSchema.safeParse({ terpenes: ['  '] }).success, false);
  assert.equal(stashPatchSchema.safeParse({
    terpenes: Array.from({ length: 21 }, (_, i) => `t${i}`)
  }).success, false);
  assert.equal(stashPatchSchema.safeParse({ terpenes: 'myrcene' }).success, false);
  assert.equal(stashPatchSchema.safeParse({ unknown: 1 }).success, false);
  assert.equal(strainPatchSchema.safeParse({ thcPercent: 101 }).success, false);
});

// --- streaming order + regenerate dedupe -----------------------------------

test('streamed done is sent before slow memory extraction finishes', async () => {
  const events: string[] = [];
  let releaseExtraction!: () => void;
  const extractionGate = new Promise<void>(resolve => { releaseExtraction = resolve; });
  const background: Promise<unknown>[] = [];
  await finalizeStreamedTurn({
    persist: async () => { events.push('persist'); return { dedupedUser: false }; },
    extract: async () => {
      events.push('extract-start');
      await extractionGate;
      events.push('extract-end');
      return ['likes gelato'];
    },
    send: payload => { events.push(`send:${JSON.stringify(payload)}`); },
    actions: [],
    logError: (error, message) => { events.push(`log:${message}`); },
    trackBackground: task => { background.push(task); }
  });
  // finalize resolved (done sent) while extraction is still gated.
  assert.equal(events[0], 'persist');
  assert.match(events[1], /"done":true/);
  assert.match(events[1], /"memoryExtraction":"pending"/);
  assert.match(events[1], /"learned":\[\]/);
  assert.equal(events.includes('extract-end'), false);
  releaseExtraction();
  await Promise.all(background);
  assert.equal(events[events.length - 1], 'extract-end');
});

test('streamed extraction failure is logged, never thrown into the reply', async () => {
  const logs: string[] = [];
  const sent: Record<string, unknown>[] = [];
  const background: Promise<unknown>[] = [];
  await finalizeStreamedTurn({
    persist: async () => ({ dedupedUser: true }),
    extract: async () => { throw new Error('provider down'); },
    send: payload => { sent.push(payload); },
    actions: [],
    logError: (_error, message) => { logs.push(message); },
    trackBackground: task => { background.push(task); }
  });
  assert.equal(sent[0].done, true);
  assert.equal(sent[0].dedupedUser, true);
  await Promise.all(background);
  assert.deepEqual(logs, ['Auto-memory extraction failed after streamed reply']);
});

test('regenerate dedupe plan replaces assistant and skips duplicate user', () => {
  const latest = [
    { id: 'a1', role: 'assistant', content: 'old reply' },
    { id: 'u1', role: 'user', content: 'tell me about gelato' }
  ];
  assert.deepEqual(planPersist(latest, 'tell me about gelato', true),
    { insertUser: false, replaceAssistantId: 'a1' });
  // No assistant yet (previous turn failed): just add the reply.
  assert.deepEqual(planPersist([latest[1]], 'tell me about gelato', true),
    { insertUser: false, replaceAssistantId: null });
  // Different message or no flag: normal insert, nothing replaced.
  assert.deepEqual(planPersist(latest, 'different question', true),
    { insertUser: true, replaceAssistantId: null });
  assert.deepEqual(planPersist(latest, 'tell me about gelato', false),
    { insertUser: true, replaceAssistantId: null });
  // History trim mirrors the same rule for the model prompt.
  const history = [...latest, { id: 'a0', role: 'assistant', content: 'earlier' }];
  assert.deepEqual(trimRegeneratedHistory(history, 'tell me about gelato').map(m => m.id), ['a0']);
  assert.deepEqual(trimRegeneratedHistory(history, 'different').map(m => m.id), ['a1', 'u1', 'a0']);
});

test('chat schema accepts regenerate/replace/dedupeKey and old clients omit them', () => {
  const base = { messages: [{ role: 'user', content: 'hi there friend' }] };
  assert.equal(isRegenerateRequest(chatSchema.parse(base)), false);
  assert.equal(isRegenerateRequest(chatSchema.parse({ ...base, regenerate: true })), true);
  assert.equal(isRegenerateRequest(chatSchema.parse({ ...base, replace: true })), true);
  assert.equal(isRegenerateRequest(chatSchema.parse({ ...base, dedupeKey: 'turn-42' })), true);
  assert.equal(chatSchema.safeParse({ ...base, dedupeKey: '' }).success, false);
});

// --- insights spend/runway honesty -----------------------------------------

test('runway excludes edible stash grams and spend labels value consumed', () => {
  const res = computeSweetSpot({
    now: new Date('2026-12-31T20:00:00Z'),
    timezone: 'America/Chicago',
    doses: [
      { method: 'flower', amount_label: '3.5g', mg: null, strain_name: 'Gelato', logged_at: '2026-12-30T20:00:00Z' },
      { method: 'edible', amount_label: '10mg', mg: 10, strain_name: 'Gummy', logged_at: '2026-12-30T21:00:00Z' },
      // Future dose must not count toward the pace.
      { method: 'flower', amount_label: '7g', mg: null, strain_name: 'Gelato', logged_at: '2027-01-02T20:00:00Z' }
    ],
    checkins: [],
    strains: [],
    stash: [
      { strain_name: 'Gelato', grams: 7, price_per_gram: 10, type: 'flower' },
      { strain_name: 'Gummies', grams: 70, price_per_gram: null, type: 'edible' }
    ]
  });
  assert.equal(res.weeklySpend.gramsLast7Days, 3.5);
  assert.equal(res.weeklySpend.estimated, 35);
  assert.equal(res.weeklySpend.estimatedValueConsumed, 35);
  assert.equal(res.weeklySpend.excludedEdibleDosesLast7Days, 1);
  assert.match(res.weeklySpend.basis, /value of logged/i);
  assert.match(res.weeklySpend.basis, /Not money spent; edibles are excluded/);
  // 7g flower / (3.5g per 7 days) = 14 days; edible 70g must not inflate it.
  assert.equal(res.stashRunway.totalGrams, 7);
  assert.equal(res.stashRunway.allStashGrams, 77);
  assert.equal(res.stashRunway.excludedEdibleGrams, 70);
  assert.equal(res.stashRunway.estimatedDaysLeft, 14);
  assert.ok(res.insights.some(line => /value consumed/i.test(line)));
});

// --- contract fixtures ------------------------------------------------------

test('contract fixtures validate against backend schemas/parsers', () => {
  const scanner = fixture('scanner-envelope.json');
  assert.equal(scannerEnvelopeSchema.safeParse(scanner).success, true);
  assert.equal(scanner.manualEntry, false);
  // The envelope extraction is exactly what the label parser produces.
  assert.deepEqual(
    parseLabelExtraction(JSON.stringify(scanner.extraction)),
    scanner.extraction);

  const stashPayload = fixture('stash-terpene-payload.json');
  const stashParsed = stashPatchSchema.parse(stashPayload);
  assert.deepEqual(stashParsed.terpenes, ['myrcene', 'limonene', 'caryophyllene']);
  assert.equal(stashParsed.thcPercent, null);
  assert.equal(stashParsed.cbdPercent, null);
  assert.equal(stashParsed.pricePerGram, null);
  assert.equal(strainPatchSchema.safeParse(stashPayload).success, true);

  const settings = fixture('settings-payload.json');
  const settingsParsed = settingsSchema.parse(settings);
  assert.equal(settingsParsed.depthIntensity, 'ultra');
  assert.equal(settingsParsed.depthUltraMigrated, true);
  assert.equal(settingsParsed.timezone, 'America/Chicago');
  assert.equal(settingsParsed.colorMode, 'midnight');

  const safeSubset = fixture('settings-safe-subset.json');
  assert.equal(settingsSchema.safeParse(safeSubset).success, true);
  assert.equal('depthIntensity' in safeSubset, false);
  assert.equal('budPersona' in safeSubset, false);
  assert.equal('timezone' in safeSubset, false);

  assert.equal(galleryListSchema.safeParse(fixture('gallery-list.json')).success, true);

  const action = fixture('chat-action.json');
  assert.equal(proposedActionSchema.safeParse(action).success, true);
  const payloadSchema = actionPayloadSchemas[action.type as keyof typeof actionPayloadSchemas];
  assert.equal(payloadSchema.safeParse(action.payload).success, true);
});
