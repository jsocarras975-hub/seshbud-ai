// SeshBudAI 2.6.0 Wave 3 backend tests: COA URL/IP/parse guards, cure
// validation, chat context gating (contextSources x exclude*/pause),
// Wave 3 settings keys, and the new contracts/ golden fixtures.
import assert from 'node:assert/strict';
import test from 'node:test';
import { readFileSync } from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import {
  fetchCoa, htmlToText, isPrivateIp, jsonToText, parseCoaText, validateCoaUrl
} from '../src/coa.js';
import {
  coaResponseSchema, cureCreateSchema, cureEntrySchema, cureListSchema,
  resolveContextGates, settingsSchema
} from '../src/contracts.js';

const contractsDir = path.join(
  path.dirname(fileURLToPath(import.meta.url)), '..', '..', 'contracts');
const fixture = (name: string) =>
  JSON.parse(readFileSync(path.join(contractsDir, name), 'utf8'));

// --- COA URL validation -------------------------------------------------------

test('validateCoaUrl accepts a plain public https COA link', () => {
  const r = validateCoaUrl('https://coa.example-lab.test/results/ABC-123?x=1');
  assert.equal(r.ok, true);
  if (r.ok) assert.equal(r.url.hostname, 'coa.example-lab.test');
  assert.equal(validateCoaUrl('https://8.8.8.8/coa').ok, true);
  assert.equal(validateCoaUrl('https://lab.example:443/coa').ok, true);
});

test('validateCoaUrl rejects http, credentials, odd ports, junk', () => {
  for (const bad of [
    'http://coa.example-lab.test/results/1',
    'ftp://coa.example-lab.test/coa',
    'https://user:pass@coa.example-lab.test/coa',
    'https://coa.example-lab.test:8443/coa',
    'not a url', '', '   ', 42, null, undefined,
    'https://' + 'a'.repeat(2100) + '.example/coa'
  ]) {
    assert.equal(validateCoaUrl(bad).ok, false, String(bad).slice(0, 60));
  }
});

test('validateCoaUrl rejects localhost, .local and private IP literals', () => {
  for (const bad of [
    'https://localhost/coa',
    'https://localhost./coa',
    'https://printer.local/coa',
    'https://127.0.0.1/coa',
    'https://10.0.0.5/coa',
    'https://192.168.1.1/coa',
    'https://169.254.169.254/latest/meta-data/',
    'https://[::1]/coa',
    'https://[fe80::1]/coa',
    'https://[::ffff:127.0.0.1]/coa'
  ]) {
    assert.equal(validateCoaUrl(bad).ok, false, bad);
  }
});

// --- private IP classification --------------------------------------------------

test('isPrivateIp flags private/loopback/link-local/reserved IPv4', () => {
  for (const ip of [
    '0.0.0.0', '10.1.2.3', '100.64.0.1', '100.127.255.255', '127.0.0.1',
    '169.254.169.254', '172.16.0.1', '172.31.255.255', '192.0.0.1',
    '192.0.2.1', '192.168.0.1', '198.18.0.1', '198.51.100.1',
    '203.0.113.1', '224.0.0.1', '240.0.0.1', '255.255.255.255'
  ]) assert.equal(isPrivateIp(ip), true, ip);
});

test('isPrivateIp allows public IPv4 just outside the private ranges', () => {
  for (const ip of [
    '8.8.8.8', '1.1.1.1', '100.63.255.255', '100.128.0.1',
    '172.15.0.1', '172.32.0.1', '192.167.0.1', '192.169.0.1', '223.255.255.255'
  ]) assert.equal(isPrivateIp(ip), false, ip);
});

test('isPrivateIp flags special IPv6 and judges mapped IPv4 by the embed', () => {
  for (const ip of [
    '::', '::1', 'fc00::1', 'fd12:3456::1', 'fe80::1', 'febf::1',
    'ff02::1', '2001:db8::1', '100::1', '64:ff9b::a9fe:a9fe',
    '2001::1', '::ffff:127.0.0.1', '::ffff:10.0.0.1', '::ffff:7f00:1'
  ]) assert.equal(isPrivateIp(ip), true, ip);
  for (const ip of ['2606:4700:4700::1111', '2001:4860:4860::8888', '::ffff:8.8.8.8']) {
    assert.equal(isPrivateIp(ip), false, ip);
  }
});

test('isPrivateIp fails closed on non-IP input', () => {
  for (const bad of ['', 'example.com', '999.1.1.1', '::ffff:999.1.1.1', '1.2.3']) {
    assert.equal(isPrivateIp(bad), true, bad);
  }
});

// --- COA text parsing -----------------------------------------------------------

const COA_TEXT = [
  'Certificate of Analysis',
  'Strain: Gelato',
  'Batch #: GLT-2026-0114',
  'Tested by: Example Analytical Labs',
  'Test Date: 12/20/2026',
  'Total THC: 24.5%',
  'Total CBD: 0.1%',
  'THCa: 27.0%',
  'Terpenes: Myrcene 0.8%, Limonene 0.4%, Caryophyllene 0.3%'
].join('\n');

test('parseCoaText extracts a full COA without reading THCa as THC', () => {
  const x = parseCoaText(COA_TEXT);
  assert.equal(x.strain, 'Gelato');
  assert.equal(x.thcPercent, 24.5);
  assert.equal(x.cbdPercent, 0.1);
  assert.deepEqual(x.terpenes, ['myrcene', 'limonene', 'caryophyllene']);
  assert.equal(x.batch, 'GLT-2026-0114');
  assert.equal(x.labName, 'Example Analytical Labs');
  assert.equal(x.testDate, '2026-12-20');
  assert.equal(x.confidence, 1);
});

test('parseCoaText never guesses: empty/irrelevant text stays null', () => {
  const x = parseCoaText('Welcome to our dispensary! Deals every Friday.');
  assert.deepEqual(x, {
    strain: null, thcPercent: null, cbdPercent: null, terpenes: [],
    batch: null, labName: null, testDate: null, confidence: 0
  });
  // A terpene-sounding word alone is not evidence of a terpene profile.
  assert.deepEqual(parseCoaText('Our Limonene Dream strain is back!').terpenes, []);
  // Plain mg (per serving) is not converted to a percent.
  assert.equal(parseCoaText('THC: 10 mg per gummy').thcPercent, null);
  // ND / out-of-range values stay null.
  assert.equal(parseCoaText('THC: ND').thcPercent, null);
  assert.equal(parseCoaText('THC: 240%').thcPercent, null);
});

test('parseCoaText handles reverse %, mg/g, ISO dates, partial pages', () => {
  assert.equal(parseCoaText('24.5% THC by weight').thcPercent, 24.5);
  assert.equal(parseCoaText('THC 245 mg/g').thcPercent, 24.5);
  assert.equal(parseCoaText('Analysis Date: 2026-01-05').testDate, '2026-01-05');
  assert.equal(parseCoaText('Test Date: 02/30/2026').testDate, null);
  const partial = parseCoaText('Lot: ABC123\nCBD: 12%');
  assert.equal(partial.batch, 'ABC123');
  assert.equal(partial.cbdPercent, 12);
  assert.equal(partial.thcPercent, null);
  assert.ok(partial.confidence !== null && partial.confidence > 0 && partial.confidence < 1);
});

test('htmlToText strips script/style/tags; jsonToText flattens for parsing', () => {
  const html = '<html><head><style>.x{}</style><script>THC: 99%</script></head>' +
    '<body><h1>COA</h1><p>Total THC: 21.0%</p><p>Strain: Kush &amp; Co</p></body></html>';
  const text = htmlToText(html);
  assert.equal(parseCoaText(text).thcPercent, 21.0);
  assert.equal(parseCoaText(text).strain, 'Kush & Co');
  const jsonText = jsonToText({ strain: 'Haze', potency: { thc: '22.5%' }, terpenes: ['pinene'] });
  assert.equal(parseCoaText(jsonText).strain, 'Haze');
  assert.equal(parseCoaText(jsonText).thcPercent, 22.5);
});

test('fetchCoa degrades to manualEntry for blocked URLs without network', async () => {
  for (const bad of ['http://example.com/coa', 'https://127.0.0.1/coa', 'junk']) {
    const out = await fetchCoa(bad);
    assert.equal(out.manualEntry, true, bad);
    assert.equal(out.extraction.thcPercent, null);
    assert.ok(out.message && out.message.length > 0);
    assert.equal(coaResponseSchema.safeParse(out).success, true);
  }
});

// --- cure validation --------------------------------------------------------------

test('cureCreateSchema accepts full and minimal entries, applies defaults', () => {
  const full = cureCreateSchema.parse({
    stashItemId: 'item-1', humidityPercent: 62, note: 'burped', burped: true
  });
  assert.deepEqual(full, {
    stashItemId: 'item-1', humidityPercent: 62, note: 'burped', burped: true
  });
  const minimal = cureCreateSchema.parse({ stashItemId: 'item-1' });
  assert.deepEqual(minimal, { stashItemId: 'item-1', note: '', burped: false });
  assert.equal(cureCreateSchema.parse({ stashItemId: 'x', humidityPercent: null })
    .humidityPercent, null);
});

test('cureCreateSchema rejects out-of-range humidity and unknown keys', () => {
  for (const bad of [
    {}, { stashItemId: '' }, { stashItemId: 'x'.repeat(129) },
    { stashItemId: 'x', humidityPercent: -1 },
    { stashItemId: 'x', humidityPercent: 101 },
    { stashItemId: 'x', note: 'n'.repeat(1001) },
    { stashItemId: 'x', burped: 'yes' },
    { stashItemId: 'x', userId: 'someone-else' }
  ]) assert.equal(cureCreateSchema.safeParse(bad).success, false, JSON.stringify(bad).slice(0, 60));
});

// --- context gating -----------------------------------------------------------------

test('resolveContextGates defaults everything on (pre-Wave-3 behavior)', () => {
  assert.deepEqual(resolveContextGates({}, true), {
    useMemories: true, useJournal: true, useStash: true,
    useSesh: true, useCheckins: true, extractMemories: true
  });
  assert.deepEqual(resolveContextGates(null, true), resolveContextGates({}, true));
  assert.equal(resolveContextGates({}, false).extractMemories, false);
});

test('resolveContextGates: either switch disabling journal/stash wins', () => {
  assert.equal(resolveContextGates({ excludeJournalFromContext: true }, true).useJournal, false);
  assert.equal(resolveContextGates({ contextSources: { journal: false } }, true).useJournal, false);
  assert.equal(resolveContextGates(
    { contextSources: { journal: true }, excludeJournalFromContext: true }, true).useJournal, false);
  assert.equal(resolveContextGates(
    { contextSources: { journal: false }, excludeJournalFromContext: false }, true).useJournal, false);
  assert.equal(resolveContextGates({ excludeStashFromContext: true }, true).useStash, false);
  assert.equal(resolveContextGates({ contextSources: { stash: false } }, true).useStash, false);
  // Excluding one source never touches the others.
  const g = resolveContextGates({ excludeJournalFromContext: true }, true);
  assert.equal(g.useStash, true);
  assert.equal(g.useMemories, true);
});

test('resolveContextGates: pauseAutoMemory stops extraction, not injection', () => {
  const paused = resolveContextGates({ pauseAutoMemory: true }, true);
  assert.equal(paused.extractMemories, false);
  assert.equal(paused.useMemories, true); // existing memories still inject
  const pausedAndHidden = resolveContextGates(
    { pauseAutoMemory: true, contextSources: { memories: false } }, true);
  assert.equal(pausedAndHidden.extractMemories, false);
  assert.equal(pausedAndHidden.useMemories, false);
  // Column master switch wins over an unpaused setting.
  assert.equal(resolveContextGates({ pauseAutoMemory: false }, false).extractMemories, false);
});

// --- Wave 3 settings keys -------------------------------------------------------------

test('settingsSchema accepts every Wave 3 key at its bounds', () => {
  const parsed = settingsSchema.parse({
    autoLockTimeoutMinutes: 0, pauseAutoMemory: true,
    excludeJournalFromContext: true, excludeStashFromContext: false,
    unitsSystem: 'imperial', currencyCode: 'eur', dailySoftCapMg: 10000,
    redoseBufferMinutes: 720, shaderBudget: 'quality',
    groundMeContactName: 'RJ'
  });
  assert.equal(parsed.autoLockTimeoutMinutes, 0);
  assert.equal(parsed.currencyCode, 'EUR'); // normalized upper-case
  assert.equal(settingsSchema.parse({ autoLockTimeoutMinutes: 120 }).autoLockTimeoutMinutes, 120);
  assert.equal(settingsSchema.parse({ dailySoftCapMg: 0 }).dailySoftCapMg, 0);
  assert.equal(settingsSchema.parse({ redoseBufferMinutes: 0 }).redoseBufferMinutes, 0);
});

test('settingsSchema rejects out-of-bounds Wave 3 values', () => {
  for (const bad of [
    { autoLockTimeoutMinutes: -1 }, { autoLockTimeoutMinutes: 121 },
    { autoLockTimeoutMinutes: 2.5 }, { pauseAutoMemory: 'yes' },
    { unitsSystem: 'kelvin' }, { currencyCode: 'US' },
    { currencyCode: 'USDD' }, { currencyCode: 'U1D' },
    { dailySoftCapMg: -5 }, { dailySoftCapMg: 10001 },
    { redoseBufferMinutes: -1 }, { redoseBufferMinutes: 721 },
    { shaderBudget: 'max' }, { groundMeContactName: 'x'.repeat(81) }
  ]) assert.equal(settingsSchema.safeParse(bad).success, false, JSON.stringify(bad));
});

test('settingsSchema rejects groundMeContactPhone (local-only, never synced)', () => {
  assert.equal(settingsSchema.safeParse({ groundMeContactPhone: '+1-555-0100' }).success, false);
  assert.equal(settingsSchema.safeParse({
    groundMeContactName: 'RJ', groundMeContactPhone: '+1-555-0100'
  }).success, false);
});

// --- contracts fixtures -----------------------------------------------------------------

test('contracts: settings payload fixture carries the Wave 3 keys', () => {
  const settings = fixture('settings-payload.json');
  for (const key of [
    'autoLockTimeoutMinutes', 'pauseAutoMemory', 'excludeJournalFromContext',
    'excludeStashFromContext', 'unitsSystem', 'currencyCode',
    'dailySoftCapMg', 'redoseBufferMinutes', 'shaderBudget', 'groundMeContactName'
  ]) assert.ok(key in settings, key);
  assert.ok(!('groundMeContactPhone' in settings));
  assert.equal(settingsSchema.safeParse(settings).success, true);
});

test('contracts: COA extraction fixture parses as the fetch envelope', () => {
  const coa = fixture('coa-extraction.json');
  assert.equal(coaResponseSchema.safeParse(coa).success, true);
  assert.equal(coa.manualEntry, false);
  // The manual-failure shape parses too.
  assert.equal(coaResponseSchema.safeParse({
    extraction: {
      strain: null, thcPercent: null, cbdPercent: null, terpenes: [],
      batch: null, labName: null, testDate: null, confidence: null
    },
    sourceUrl: 'https://coa.example-lab.test/x',
    manualEntry: true,
    message: 'Could not load that COA page — enter the details manually.'
  }).success, true);
});

test('contracts: cure entry fixture parses (single + list shapes)', () => {
  const cure = fixture('cure-entry.json');
  assert.equal(cureEntrySchema.safeParse(cure.entry).success, true);
  assert.equal(cureListSchema.safeParse({ entries: cure.entries }).success, true);
  assert.equal(cure.entries[1].humidityPercent, null);
});
