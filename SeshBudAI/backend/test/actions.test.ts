import { test } from 'node:test';
import assert from 'node:assert/strict';
import { parseActions } from '../src/actions.ts';
import { computeSweetSpot, gramsFromLabel } from '../src/insights.ts';
import { parseLabelExtraction } from '../src/labelScan.ts';

// --- parser: propose-only, deterministic ----------------------------------

test('parser proposes an edible dose with a default 90-minute timer', () => {
  const [action] = parseActions('log a 10mg edible');
  assert.equal(action.type, 'log_dose');
  assert.equal(action.requiresConfirmation, true);
  assert.ok(action.id);
  assert.equal(action.payload.method, 'edible');
  assert.equal(action.payload.mg, 10);
  assert.equal(action.payload.timerMinutes, 90);
});

test('parser honours a named edible timer', () => {
  const [action] = parseActions('I just took a 5mg gummy, set a timer for 60 minutes');
  assert.equal(action.type, 'log_dose');
  assert.equal(action.payload.mg, 5);
  assert.equal(action.payload.timerMinutes, 60);
});

test('parser handles sesh start/end, stash, check-in, journal, memory', () => {
  assert.equal(parseActions('start a sesh with Blue Dream')[0].type, 'start_sesh');
  assert.equal(parseActions('start a sesh with Blue Dream')[0].payload.strainName, 'Blue Dream');
  assert.equal(parseActions('end my sesh')[0].type, 'end_sesh');

  const add = parseActions('add 3.5 grams of Blue Dream to my stash')[0];
  assert.equal(add.type, 'adjust_stash');
  assert.equal(add.payload.deltaGrams, 3.5);
  assert.equal(add.payload.strainName, 'Blue Dream');
  const sub = parseActions('subtract 1g from Blue Dream stash')[0];
  assert.equal(sub.payload.deltaGrams, -1);

  const checkin = parseActions('check in, mood 4, sleep 3')[0];
  assert.equal(checkin.type, 'checkin');
  assert.equal(checkin.payload.mood, 4);
  assert.equal(checkin.payload.sleep, 3);
  assert.equal(parseActions('feeling great today, check in')[0].payload.mood, 5);

  const journal = parseActions('add to journal: Gelato, sleepy and calm, 5 stars')[0];
  assert.equal(journal.type, 'add_journal');
  assert.equal(journal.payload.strain, 'Gelato');
  assert.equal(journal.payload.rating, 5);

  const memory = parseActions('remember that I prefer indica at night')[0];
  assert.equal(memory.type, 'add_memory');
  assert.match(String(memory.payload.content), /prefer indica/);
});

test('parser proposes multiple actions from one message', () => {
  const actions = parseActions('log a 10mg gummy and start a sesh');
  assert.deepEqual(actions.map(a => a.type), ['log_dose', 'start_sesh']);
});

test('parser never proposes for questions, negations, or small talk', () => {
  assert.deepEqual(parseActions('should I log a 10mg edible?'), []);
  assert.deepEqual(parseActions("don't log that dose"), []);
  assert.deepEqual(parseActions('what strain should I try tonight?'), []);
  assert.deepEqual(parseActions('hey, how is it going'), []);
  assert.deepEqual(parseActions(''), []);
});

// --- insights --------------------------------------------------------------

test('insights empty state is safe and honest', () => {
  const out = computeSweetSpot({ doses: [], checkins: [], strains: [], stash: [] });
  assert.deepEqual(out.sampleCounts, { doses: 0, edibleDoses: 0, checkins: 0, strainLogs: 0, stashItems: 0 });
  assert.equal(out.idealDoseMg, null);
  assert.equal(out.idealAmountGrams, null);
  assert.equal(out.bestTiming, null);
  assert.deepEqual(out.topTerpenes, []);
  assert.deepEqual(out.topStrains, []);
  assert.equal(out.weeklySpend.estimated, null);
  assert.ok(out.insights.length >= 1);
});

test('insights aggregate dose, timing, terpenes, strains, and spend', () => {
  const now = new Date('2026-12-19T20:00:00Z');
  const dose = (daysAgo: number, hour: number, extra: object = {}) => ({
    method: 'edible', amount_label: '10mg', mg: 10, strain_name: 'Gelato',
    logged_at: new Date(now.getTime() - daysAgo * 86_400_000).toISOString().slice(0, 11)
      + `${String(hour).padStart(2, '0')}:00:00Z`,
    ...extra
  });
  const out = computeSweetSpot({
    now,
    doses: [
      dose(1, 19), dose(2, 20, { mg: 20, amount_label: '20mg' }), dose(3, 19),
      dose(1, 19, { method: 'flower', amount_label: '0.5g', mg: null }),
      dose(2, 18, { method: 'flower', amount_label: '1g', mg: null })
    ],
    checkins: [
      { day: dose(1, 0).logged_at.slice(0, 10), mood: 5, sleep: 4, pain: 1 },
      { day: dose(2, 0).logged_at.slice(0, 10), mood: 4, sleep: 4, pain: 2 },
      { day: dose(3, 0).logged_at.slice(0, 10), mood: 5, sleep: 5, pain: 1 }
    ],
    strains: [
      { strain: 'Gelato', rating: 5, terpenes: ['caryophyllene', 'limonene'] },
      { strain: 'Blue Dream', rating: 4, terpenes: ['myrcene', 'limonene'] }
    ],
    stash: [{ strain_name: 'Gelato', grams: 7, price_per_gram: 10, terpenes: ['limonene'] }]
  });
  assert.equal(out.sampleCounts.doses, 5);
  assert.equal(out.idealDoseMg, 10); // median of good-day edible mg [10,20,10]
  assert.equal(out.idealAmountGrams, 0.75); // median of [0.5, 1]
  assert.equal(out.bestTiming?.startHour, 18);
  assert.equal(out.topTerpenes[0].name, 'limonene');
  assert.equal(out.topStrains[0].strain, 'Gelato');
  assert.equal(out.weeklySpend.avgPricePerGram, 10);
  assert.equal(out.weeklySpend.gramsLast7Days, 1.5);
  assert.equal(out.weeklySpend.estimated, 15);
  assert.ok(out.insights.some(i => i.includes('10mg')));
});

test('gramsFromLabel parses gram amounts only', () => {
  assert.equal(gramsFromLabel('0.5g'), 0.5);
  assert.equal(gramsFromLabel('2 grams'), 2);
  assert.equal(gramsFromLabel('10mg'), null);
  assert.equal(gramsFromLabel('1 bowl'), null);
});

// --- label scanner extraction ----------------------------------------------

test('label extraction parses structured JSON and clamps values', () => {
  const out = parseLabelExtraction(
    '{"strain":"Blue Dream","thcPercent":24.5,"cbdPercent":0.1,"terpenes":["Myrcene","myrcene","Pinene"],"weightGrams":3.5,"confidence":0.9}');
  assert.equal(out?.strain, 'Blue Dream');
  assert.equal(out?.thcPercent, 24.5);
  assert.deepEqual(out?.terpenes, ['myrcene', 'pinene']);
  assert.equal(out?.weightGrams, 3.5);
  assert.equal(out?.confidence, 0.9);
});

test('label extraction tolerates fenced JSON and percent strings', () => {
  const out = parseLabelExtraction('```json\n{"strain":"Gelato","thc":"28%","confidence":85}\n```');
  assert.equal(out?.thcPercent, 28);
  assert.equal(out?.confidence, 0.85);
});

test('label extraction returns null for unusable replies (manual fallback)', () => {
  assert.equal(parseLabelExtraction('I cannot read this label'), null);
  assert.equal(parseLabelExtraction('{"strain":null,"thcPercent":null,"terpenes":[]}'), null);
  assert.equal(parseLabelExtraction('{"strain":null,"thcPercent":"","cbd":null,"confidence":null}'), null);
  assert.equal(parseLabelExtraction(''), null);
});

test('label extraction preserves null confidence instead of coercing to 0', () => {
  const out = parseLabelExtraction('{"strain":"Gelato","thcPercent":22,"cbdPercent":false,"confidence":null}');
  assert.equal(out?.strain, 'Gelato');
  assert.equal(out?.thcPercent, 22);
  assert.equal(out?.cbdPercent, null);
  assert.equal(out?.confidence, null);
});

test('actions regression tests for wave 1 safety and splitting fixes', () => {
  assert.deepEqual(parseActions('add 3.5g to my stash'), []);
  assert.deepEqual(parseActions("I didn't take a 10mg gummy"), []);
  assert.deepEqual(parseActions('maybe log 10mg edible?'), []);
  assert.deepEqual(parseActions('log 0mg edible'), []);
  const split = parseActions('log a 10mg gummy and then start a sesh');
  assert.deepEqual(split.map(a => a.type), ['log_dose', 'start_sesh']);
  const remembered = parseActions('remember that I eat dinner then relax');
  assert.equal(remembered.length, 1);
  assert.equal(remembered[0].type, 'add_memory');
  const journal = parseActions('journal:   Blue   Dream, sleepy');
  assert.equal(journal[0].payload.strain, 'Blue Dream');
  assert.equal(journal[0].payload.effects, 'sleepy');
});

test('insights exclude gram-labeled edibles from weeklySpend and merge strain casing', () => {
  const now = new Date('2026-12-19T20:00:00Z');
  const out = computeSweetSpot({
    now,
    doses: [
      { method: 'edible', amount_label: '1g gummy', mg: 10, strain_name: 'Gelato', logged_at: '2026-12-19T18:00:00Z' },
      { method: 'flower', amount_label: '0.5g', mg: null, strain_name: 'Gelato', logged_at: '2026-12-19T19:00:00Z' }
    ],
    checkins: [],
    strains: [
      { strain: 'Blue Dream', rating: 4 },
      { strain: 'blue dream', rating: 5 }
    ],
    stash: [{ strain_name: 'Gelato', grams: 7, price_per_gram: 10 }]
  });
  assert.equal(out.weeklySpend.gramsLast7Days, 0.5);
  assert.equal(out.weeklySpend.estimated, 5);
  assert.equal(out.topStrains.length, 1);
  assert.equal(out.topStrains[0].count, 2);
  assert.equal(out.topStrains[0].avgRating, 4.5);
});
