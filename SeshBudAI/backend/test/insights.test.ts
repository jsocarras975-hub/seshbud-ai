import assert from 'node:assert/strict';
import test from 'node:test';
import { computeSweetSpot, gramsFromLabel } from '../src/insights.js';
import { parseLabelExtraction } from '../src/labelScan.js';

test('gramsFromLabel parses decimal and integer gram labels', () => {
  assert.equal(gramsFromLabel('0.5g'), 0.5);
  assert.equal(gramsFromLabel('1.25 grams'), 1.25);
  assert.equal(gramsFromLabel('2 gram'), 2);
  assert.equal(gramsFromLabel('25mg'), null);
  assert.equal(gramsFromLabel(''), null);
});

test('computeSweetSpot returns helpful empty state when no logs exist', () => {
  const res = computeSweetSpot({ doses: [], checkins: [], strains: [], stash: [] });
  assert.equal(res.idealDoseMg, null);
  assert.equal(res.idealAmountGrams, null);
  assert.equal(res.bestTiming, null);
  assert.deepEqual(res.topStrains, []);
  assert.deepEqual(res.topTerpenes, []);
  assert.equal(res.weeklySpend.estimated, null);
  assert.deepEqual(res.wellnessAverages, { days: 0, mood: null, sleep: null, pain: null });
  assert.equal(res.stashRunway.totalGrams, 0);
  assert.equal(res.stashRunway.dailyRateGrams, null);
  assert.equal(res.stashRunway.estimatedDaysLeft, null);
  assert.equal(res.insights.length, 1);
  assert.match(res.insights[0], /Log a few doses/i);
});

test('computeSweetSpot excludes edibles from weekly spend and merges strains case-insensitively', () => {
  const now = new Date('2026-12-20T18:00:00Z');
  const res = computeSweetSpot({
    now,
    doses: [
      { method: 'edible', amount_label: '10mg gummy', mg: 10, strain_name: 'Kush', logged_at: '2026-12-19T20:00:00Z' },
      { method: 'edible', amount_label: '2g edible pack', mg: 20, strain_name: 'Kush', logged_at: '2026-12-18T20:00:00Z' },
      { method: 'edible', amount_label: '15mg', mg: 15, strain_name: 'Kush', logged_at: '2026-12-17T20:00:00Z' },
      { method: 'flower', amount_label: '1g', mg: null, strain_name: 'Blue Dream', logged_at: '2026-12-19T19:00:00Z' },
      { method: 'vape', amount_label: '2 puffs', mg: null, strain_name: 'Blue Dream', logged_at: 'not-a-date' }
    ],
    checkins: [
      { day: '2026-12-19', mood: 5, sleep: 4, pain: 1 },
      { day: '2026-12-18', mood: 4, sleep: 4, pain: 2 },
      { day: '2026-12-17', mood: 4, sleep: 3, pain: 2 }
    ],
    strains: [
      { strain: 'Blue Dream', rating: 5, terpenes: ['Myrcene', 'Pinene'] },
      { strain: 'blue dream', rating: 3, terpenes: ['myrcene'] }
    ],
    stash: [
      { strain_name: 'Blue Dream', grams: 10, price_per_gram: 10, terpenes: ['Limonene'] }
    ]
  });

  // Median of [10, 15, 20] on good-mood days (>= 4) is 15mg.
  assert.equal(res.idealDoseMg, 15);
  // Edibles (including '2g edible pack') are excluded; invalid date is skipped -> only 1g flower counts.
  assert.equal(res.weeklySpend.gramsLast7Days, 1);
  assert.equal(res.weeklySpend.estimated, 10);
  // Case-insensitive strain merge keeps first display casing.
  assert.equal(res.topStrains.length, 1);
  assert.equal(res.topStrains[0].strain, 'Blue Dream');
  assert.equal(res.topStrains[0].count, 2);
  assert.equal(res.topStrains[0].avgRating, 4);
  // Invalid logged_at is skipped without throwing.
  assert.equal(res.bestTiming?.startHour, 18);
  assert.equal(res.bestTiming?.doseCount, 4);
  assert.equal(res.bestTiming?.avgMood, 4.5);
  assert.equal(res.topTerpenes[0].name, 'myrcene');
  assert.equal(res.topTerpenes[0].count, 2);
  // 30-day wellness averages and stash runway.
  assert.deepEqual(res.wellnessAverages, { days: 3, mood: 4.3, sleep: 3.7, pain: 1.7 });
  assert.equal(res.stashRunway.totalGrams, 10);
  assert.equal(res.stashRunway.allStashGrams, 10);
  assert.equal(res.stashRunway.excludedEdibleGrams, 0);
  assert.equal(res.stashRunway.dailyRateGrams, 0.14);
  assert.equal(res.stashRunway.estimatedDaysLeft, 70);
  assert.ok(res.insights.some(line => /runway/i.test(line)));
  assert.ok(res.insights.some(line => /30-day check-in averages/i.test(line)));
});

test('parseLabelExtraction rejects null/boolean/empty coercions and strips units', () => {
  const parsed = parseLabelExtraction('```json\n{"strain":" Gelato ","thc":"24.5%","cbd":"","weight":"3.5 grams","terpenes":"Myrcene, Limonene; myrcene","confidence":88}\n```');
  assert.deepEqual(parsed, {
    strain: 'Gelato',
    thcPercent: 24.5,
    cbdPercent: null,
    terpenes: ['myrcene', 'limonene'],
    weightGrams: 3.5,
    confidence: 0.88
  });

  assert.equal(parseLabelExtraction('{"thc":null,"cbd":false,"weight":true}'), null);
  assert.equal(parseLabelExtraction('no json here'), null);
  assert.equal(parseLabelExtraction('["array"]'), null);
});
