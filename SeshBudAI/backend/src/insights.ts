// Sweet-spot insights (2.0.0): pure aggregation over the user's own logged
// doses, check-ins, strain journal, and stash. No I/O — the route fetches
// rows and hands them here, so empty-state and math are unit-testable.
// Everything is descriptive statistics over self-reported logs, never
// medical advice; insight strings are worded that way.
//
// 2.4.1: day/hour bucketing uses the user's timezone (input.timezone,
// UTC fallback) instead of UTC, and spend/runway labels say exactly what
// was counted — estimated value of logged non-edible consumption, with
// edibles excluded from BOTH the pace and the stash grams it divides
// into, so the runway denominator and numerator describe the same thing.
import { addDaysToDayKey, localDayKey, localHour, resolveTimeZone } from './timezone.js';

export interface InsightDose {
  method: string;
  amount_label: string;
  mg: number | string | null;
  strain_name: string;
  logged_at: string | Date;
}
export interface InsightCheckin { day: string | Date; mood: number; sleep: number; pain: number }
export interface InsightStrain { strain: string; rating: number; terpenes?: string[] | null }
export interface InsightStash {
  strain_name: string;
  grams: number | string;
  price_per_gram: number | string | null;
  terpenes?: string[] | null;
  /** Stash item type; 'edible' grams are excluded from gram runway. */
  type?: string | null;
}

const num = (v: number | string | null | undefined): number | null => {
  if (v === null || v === undefined) return null;
  const n = Number(v);
  return Number.isFinite(n) ? n : null;
};
const round1 = (n: number) => Math.round(n * 10) / 10;
const round2 = (n: number) => Math.round(n * 100) / 100;

function median(values: number[]): number | null {
  if (!values.length) return null;
  const sorted = [...values].sort((a, b) => a - b);
  const mid = Math.floor(sorted.length / 2);
  return sorted.length % 2 ? sorted[mid] : (sorted[mid - 1] + sorted[mid]) / 2;
}

/** Grams mentioned in a free-text amount label like "0.5g" or "1 gram". */
export function gramsFromLabel(label: string): number | null {
  const m = String(label ?? '').match(/(\d+(?:\.\d+)?)\s*(?:g|grams?)\b/i);
  return m ? Number(m[1]) : null;
}

const BUCKETS = [
  { start: 0, label: 'late night (12am–3am)' },
  { start: 3, label: 'early morning (3am–6am)' },
  { start: 6, label: 'morning (6am–9am)' },
  { start: 9, label: 'late morning (9am–12pm)' },
  { start: 12, label: 'afternoon (12pm–3pm)' },
  { start: 15, label: 'late afternoon (3pm–6pm)' },
  { start: 18, label: 'evening (6pm–9pm)' },
  { start: 21, label: 'night (9pm–12am)' }
];

export function computeSweetSpot(input: {
  doses: InsightDose[];
  checkins: InsightCheckin[];
  strains: InsightStrain[];
  stash: InsightStash[];
  now?: Date;
  /** IANA zone for day/hour bucketing; missing/invalid falls back to UTC. */
  timezone?: string | null;
}) {
  const now = input.now ?? new Date();
  const timezone = resolveTimeZone(input.timezone);
  const todayKey = localDayKey(now, timezone);
  const doses = input.doses ?? [];
  const checkins = input.checkins ?? [];
  const strains = input.strains ?? [];
  const stash = input.stash ?? [];

  // Check-in `day` values are already local calendar days; dose instants
  // map to the local day they fell on in the user's zone, so an evening
  // dose in Chicago matches that evening's check-in, not tomorrow's UTC day.
  // Check-in days are calendar days already (DATE column); dose instants
  // convert to the local day they fell on.
  const checkinDayKey = (d: string | Date) =>
    typeof d === 'string' ? d.slice(0, 10) : d.toISOString().slice(0, 10);
  const dayKey = (d: string | Date) => localDayKey(new Date(d), timezone);
  const moodByDay = new Map<string, number>();
  for (const c of checkins) moodByDay.set(checkinDayKey(c.day), Number(c.mood));

  // Ideal edible dose: median mg on days the user later rated mood >= 4,
  // falling back to the overall median when there aren't enough good days.
  const edibleMg = doses.filter(d => d.method === 'edible').map(d => num(d.mg)).filter((v): v is number => v !== null && v > 0);
  const goodDayMg = doses
    .filter(d => d.method === 'edible' && (moodByDay.get(dayKey(d.logged_at)) ?? 0) >= 4)
    .map(d => num(d.mg)).filter((v): v is number => v !== null && v > 0);
  const idealDoseMgRaw = goodDayMg.length >= 3 ? median(goodDayMg) : median(edibleMg);
  const idealDoseMg = idealDoseMgRaw === null ? null : round1(idealDoseMgRaw);

  const gramAmounts = doses.map(d => gramsFromLabel(d.amount_label)).filter((v): v is number => v !== null && v > 0);
  const idealAmountRaw = median(gramAmounts);
  const idealAmountGrams = idealAmountRaw === null ? null : round2(idealAmountRaw);

  // Best timing: 3-hour bucket (local hour of logged_at) with the most doses;
  // avgMood is the mean same-day check-in mood for doses in that bucket.
  let bestTiming: { hourBucket: string; startHour: number; doseCount: number; avgMood: number | null } | null = null;
  if (doses.length) {
    const perBucket = BUCKETS.map(b => ({ ...b, count: 0, moods: [] as number[] }));
    for (const d of doses) {
      const dt = new Date(d.logged_at);
      if (Number.isNaN(dt.getTime())) continue;
      const hour = localHour(dt, timezone);
      const bucket = perBucket[Math.floor(hour / 3)];
      if (!bucket) continue;
      bucket.count += 1;
      const mood = moodByDay.get(dayKey(d.logged_at));
      if (mood !== undefined) bucket.moods.push(mood);
    }
    const best = perBucket.reduce((a, b) => (b.count > a.count ? b : a));
    if (best.count > 0) {
      bestTiming = {
        hourBucket: best.label,
        startHour: best.start,
        doseCount: best.count,
        avgMood: best.moods.length ? round1(best.moods.reduce((s, m) => s + m, 0) / best.moods.length) : null
      };
    }
  }

  // Top terpenes: from journal entries (weighted by rating) plus stash tags.
  const terpeneStats = new Map<string, { count: number; ratingSum: number; rated: number }>();
  const addTerpene = (name: string, rating?: number) => {
    const key = name.trim().toLowerCase();
    if (!key) return;
    const s = terpeneStats.get(key) ?? { count: 0, ratingSum: 0, rated: 0 };
    s.count += 1;
    if (rating !== undefined) { s.ratingSum += rating; s.rated += 1; }
    terpeneStats.set(key, s);
  };
  for (const s of strains) for (const t of s.terpenes ?? []) addTerpene(t, Number(s.rating));
  for (const s of stash) for (const t of s.terpenes ?? []) addTerpene(t);
  const topTerpenes = [...terpeneStats.entries()]
    .map(([name, s]) => ({
      name, count: s.count,
      avgRating: s.rated ? round1(s.ratingSum / s.rated) : null
    }))
    .sort((a, b) => b.count - a.count || (b.avgRating ?? 0) - (a.avgRating ?? 0))
    .slice(0, 5);

  const strainStats = new Map<string, { display: string; count: number; ratingSum: number }>();
  for (const s of strains) {
    const rawName = s.strain.trim();
    if (!rawName) continue;
    const key = rawName.toLowerCase();
    const cur = strainStats.get(key) ?? { display: rawName, count: 0, ratingSum: 0 };
    cur.count += 1;
    cur.ratingSum += Number(s.rating);
    strainStats.set(key, cur);
  }
  const topStrains = [...strainStats.values()]
    .map(s => ({ strain: s.display, count: s.count, avgRating: round1(s.ratingSum / s.count) }))
    .sort((a, b) => b.avgRating - a.avgRating || b.count - a.count)
    .slice(0, 5);

  // Estimated value consumed in the last 7 local days (today + previous
  // 6 calendar days in the user's zone): grams from amount labels
  // (flower/vape/dab doses without a gram amount count as an assumed
  // 0.5g) times the grams-weighted average stash price per gram. This is
  // the estimated value of what was consumed, not money spent, and
  // edibles are excluded (priced per mg, not per gram) — the basis and
  // the additive fields say so. `estimated` keeps its old meaning for
  // backward compatibility.
  const priced = stash
    .map(s => ({ grams: Math.max(0, num(s.grams) ?? 0), price: num(s.price_per_gram) }))
    .filter((s): s is { grams: number; price: number } => s.price !== null && s.price > 0);
  const pricedGrams = priced.reduce((sum, s) => sum + s.grams, 0);
  const avgPricePerGram = !priced.length ? null
    : pricedGrams > 0
      ? round2(priced.reduce((sum, s) => sum + s.price * s.grams, 0) / pricedGrams)
      // All priced items are empty: plain mean, no phantom 0.01g weights.
      : round2(priced.reduce((sum, s) => sum + s.price, 0) / priced.length);
  const weekStartKey = addDaysToDayKey(todayKey, -6);
  let weeklyGrams = 0;
  let assumedDoses = 0;
  let countedDoses = 0;
  let excludedEdibleDoses = 0;
  for (const d of doses) {
    const ts = new Date(d.logged_at).getTime();
    if (!Number.isFinite(ts) || ts > now.getTime()) continue;
    const key = dayKey(d.logged_at);
    if (key < weekStartKey || key > todayKey) continue;
    if (d.method === 'edible') { excludedEdibleDoses += 1; continue; }
    countedDoses += 1;
    const grams = gramsFromLabel(d.amount_label);
    if (grams) weeklyGrams += grams;
    else { weeklyGrams += 0.5; assumedDoses += 1; }
  }
  const estimatedValueConsumed = avgPricePerGram === null
    ? null : round2(weeklyGrams * avgPricePerGram);
  const weeklySpend = {
    estimated: estimatedValueConsumed,
    estimatedValueConsumed,
    currency: 'USD',
    avgPricePerGram,
    gramsLast7Days: round2(weeklyGrams),
    doseCountLast7Days: countedDoses,
    assumedDoseCount: assumedDoses,
    excludedEdibleDosesLast7Days: excludedEdibleDoses,
    windowStartDay: weekStartKey,
    windowEndDay: todayKey,
    timezone,
    basis: avgPricePerGram === null
      ? 'Add price-per-gram to stash items to estimate the value consumed.'
      : `Estimated value of logged flower/vape/dab consumed over the last 7 days (${weekStartKey} to ${todayKey}, ${timezone}): ${round2(weeklyGrams)}g${assumedDoses ? `, incl. ${assumedDoses} dose(s) assumed at 0.5g` : ''} \u00d7 your average stash price of $${avgPricePerGram}/g. Not money spent; edibles are excluded.`
  };

  // 30-day wellness averages over daily check-ins (today + previous 29
  // local calendar days).
  const monthStartKey = addDaysToDayKey(todayKey, -29);
  let moodSum = 0, sleepSum = 0, painSum = 0, wellnessDays = 0;
  for (const c of checkins) {
    const key = checkinDayKey(c.day);
    if (key < monthStartKey || key > todayKey) continue;
    const m = num(c.mood), sl = num(c.sleep), p = num(c.pain);
    if (m === null || sl === null || p === null) continue;
    moodSum += m; sleepSum += sl; painSum += p; wellnessDays += 1;
  }
  const wellnessAverages = {
    days: wellnessDays,
    mood: wellnessDays ? round1(moodSum / wellnessDays) : null,
    sleep: wellnessDays ? round1(sleepSum / wellnessDays) : null,
    pain: wellnessDays ? round1(painSum / wellnessDays) : null
  };

  // Stash runway: non-edible stash grams divided by the same 7-day
  // non-edible pace above. Edible stash grams are excluded from the
  // numerator because edible doses are excluded from the pace — mixing
  // them would inflate the runway. `totalGrams` is the runway-eligible
  // (non-edible) total; `allStashGrams` keeps the full stash total.
  const allStashGrams = round2(stash.reduce((sum, s) => sum + Math.max(0, num(s.grams) ?? 0), 0));
  const excludedEdibleGrams = round2(stash
    .filter(s => s.type === 'edible')
    .reduce((sum, s) => sum + Math.max(0, num(s.grams) ?? 0), 0));
  const totalGrams = round2(allStashGrams - excludedEdibleGrams);
  const dailyRateGrams = weeklyGrams > 0 ? round2(weeklyGrams / 7) : null;
  const estimatedDaysLeft = weeklyGrams > 0
    ? (totalGrams > 0 ? Math.round(totalGrams / (weeklyGrams / 7)) : 0)
    : null;
  const stashRunway = {
    totalGrams,
    allStashGrams,
    excludedEdibleGrams,
    dailyRateGrams,
    estimatedDaysLeft,
    basis: weeklyGrams > 0
      ? `${totalGrams}g of non-edible stash at your last-7-days pace of ${round2(weeklyGrams / 7)}g/day${excludedEdibleGrams > 0 ? `; ${excludedEdibleGrams}g of edibles excluded` : ''}.`
      : 'Log flower/vape/dab doses to estimate stash runway.'
  };

  const insights: string[] = [];
  if (!doses.length && !checkins.length && !strains.length) {
    insights.push('Log a few doses, check-ins, and strain ratings and your sweet spot will show up here.');
  } else {
    if (idealDoseMg !== null) {
      insights.push(goodDayMg.length >= 3
        ? `On your higher-mood days, your edible dose was usually around ${idealDoseMg}mg.`
        : `Your typical edible dose is around ${idealDoseMg}mg — check in on dose days to see which amount treats you best.`);
    }
    if (idealAmountGrams !== null) insights.push(`Your typical logged amount is about ${idealAmountGrams}g.`);
    if (bestTiming) {
      insights.push(`Most of your doses land in the ${bestTiming.hourBucket}${bestTiming.avgMood !== null ? `, where your same-day mood averaged ${bestTiming.avgMood}/5` : ''}.`);
    }
    if (topTerpenes.length) insights.push(`Terpenes showing up most in your journal and stash: ${topTerpenes.slice(0, 3).map(t => t.name).join(', ')}.`);
    if (topStrains.length) insights.push(`Your highest-rated strain so far is ${topStrains[0].strain} (${topStrains[0].avgRating}/5 across ${topStrains[0].count} log${topStrains[0].count === 1 ? '' : 's'}).`);
    if (weeklySpend.estimated !== null) insights.push(`Estimated value consumed over the last 7 days: about $${weeklySpend.estimated} (edibles excluded).`);
    if (stashRunway.estimatedDaysLeft !== null && stashRunway.totalGrams > 0) {
      insights.push(`At your 7-day pace (~${stashRunway.dailyRateGrams}g/day), your ${stashRunway.totalGrams}g of non-edible stash has roughly ${stashRunway.estimatedDaysLeft} day${stashRunway.estimatedDaysLeft === 1 ? '' : 's'} of runway.`);
    }
    if (wellnessAverages.days >= 3) {
      insights.push(`30-day check-in averages (${wellnessAverages.days} days): mood ${wellnessAverages.mood}/5, sleep ${wellnessAverages.sleep}/5, pain ${wellnessAverages.pain}/5.`);
    }
    if (!insights.length) insights.push('Keep logging — a few more entries will sharpen these patterns.');
  }

  return {
    timezone,
    sampleCounts: {
      doses: doses.length,
      edibleDoses: edibleMg.length,
      checkins: checkins.length,
      strainLogs: strains.length,
      stashItems: stash.length
    },
    idealDoseMg,
    idealAmountGrams,
    bestTiming,
    topTerpenes,
    topStrains,
    weeklySpend,
    wellnessAverages,
    stashRunway,
    insights
  };
}
