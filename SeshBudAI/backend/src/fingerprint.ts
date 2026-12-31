// SeshBudAI 2.9.0 Stage C: terpene fingerprint + menu ranking —
// pure scoring logic (unit-tested in test/stagec.test.ts), mirrored
// by contracts/menu-ranking.json so Android/web local computation
// and this backend reference share one semantics. No I/O here.
//
// Honesty rules baked into every output:
//   - sample-size label on the fingerprint and every ranked item
//     ("Anecdotal — based on N rated strains in your journal");
//     a personal journal is not evidence about anyone else
//   - unknown is unknown: an item with no terpene data gets
//     matchScore/similarity null, never a punishing zero
//   - no medical or effect claims anywhere in explain strings —
//     they only describe overlap with the user's own ratings and
//     relative menu price

export interface RatedStrainInput {
  strain?: string;
  /** Journal rating, 1-5. Out-of-range entries are ignored. */
  rating: number;
  terpenes?: string[] | null;
}

export interface MenuItemInput {
  id?: string;
  /** Display name; `strainName` accepted as the stash spelling. */
  name?: string;
  strainName?: string;
  terpenes?: string[] | null;
  thcPercent?: number | null;
  /** Direct price per gram, or derived from price + grams. */
  pricePerGram?: number | null;
  price?: number | null;
  grams?: number | null;
}

export interface TerpeneWeight { name: string; weight: number }

export type FingerprintConfidence = 'none' | 'low' | 'moderate' | 'higher';

export interface TerpeneFingerprint {
  /** Unit-normalized signed weights by canonical terpene name. */
  weights: Record<string, number>;
  /** Rated strains that carried terpene data (the real sample). */
  sampleSize: number;
  /** All rated strains considered, with or without terpenes. */
  totalRated: number;
  confidence: FingerprintConfidence;
  /** Anecdotal/sample-size label, safe to show verbatim. */
  label: string;
  /** Strongest positive affinities, strongest first (max 5). */
  topTerpenes: TerpeneWeight[];
  /** Terpenes tied to lower ratings, most negative first (max 5). */
  avoidTerpenes: TerpeneWeight[];
}

export interface RankedMenuItem {
  id: string | null;
  name: string;
  /** Combined 0-100 score, or null when nothing can be scored. */
  score: number | null;
  /** Terpene match 0-100, or null when match is unknown. */
  matchScore: number | null;
  /** Price value 0-100 vs this menu, or null without a price. */
  valueScore: number | null;
  /** Cosine similarity -1..1, or null when unknown. */
  similarity: number | null;
  pricePerGram: number | null;
  /** Item terpenes the fingerprint leans toward, strongest first. */
  matchedTerpenes: string[];
  /** Item terpenes tied to the user's lower ratings. */
  cautionTerpenes: string[];
  /** Plain-language reasons; overlap + price only, no effect claims. */
  explain: string[];
  /** Same anecdotal/sample-size label as the fingerprint. */
  label: string;
}

export interface MenuRanking {
  fingerprint: TerpeneFingerprint;
  items: RankedMenuItem[];
}

/** Match dominates the combined score; price is a tie-breaker nudge. */
export const MENU_MATCH_WEIGHT = 0.8;
export const MENU_VALUE_WEIGHT = 0.2;

/**
 * Canonical terpene name: lowercase, Greek/alpha/beta prefixes folded
 * away (alpha-pinene and pinene are the same signal here, matching
 * the COA parser's canonicalization), separators normalized.
 */
export function normalizeTerpene(raw: unknown): string | null {
  if (typeof raw !== 'string') return null;
  const cleaned = raw.trim().toLowerCase()
    .replace(/α/g, 'alpha-').replace(/β/g, 'beta-')
    .replace(/[\s_]+/g, '-')
    .replace(/^(alpha|beta)-/, '')
    .replace(/[^a-z0-9-]/g, '')
    .replace(/^-+|-+$/g, '');
  return cleaned.length >= 2 && cleaned.length <= 60 ? cleaned : null;
}

export function normalizeTerpenes(list: unknown): string[] {
  if (!Array.isArray(list)) return [];
  const out: string[] = [];
  for (const entry of list) {
    const name = normalizeTerpene(entry);
    if (name && !out.includes(name)) out.push(name);
    if (out.length >= 20) break;
  }
  return out;
}

function confidenceFor(sampleSize: number): FingerprintConfidence {
  if (sampleSize <= 0) return 'none';
  if (sampleSize <= 2) return 'low';
  if (sampleSize <= 5) return 'moderate';
  return 'higher';
}

export function fingerprintLabel(sampleSize: number): string {
  if (sampleSize <= 0) {
    return 'No rated strains with terpene data yet — rate a few strains to build your fingerprint.';
  }
  const noun = sampleSize === 1 ? 'rated strain' : 'rated strains';
  return `Anecdotal — based on ${sampleSize} ${noun} in your journal, not a general rule.`;
}

const round3 = (n: number): number => Math.round(n * 1000) / 1000;

/**
 * Build the fingerprint from rated strains. Each strain contributes
 * (rating - 3) to every terpene it lists: 5-star terpenes pull
 * positive, 1-2 star terpenes pull negative, 3 stars is neutral.
 * Weights are unit-normalized so similarity is a plain cosine.
 */
export function buildFingerprint(rated: RatedStrainInput[]): TerpeneFingerprint {
  const raw = new Map<string, number>();
  let sampleSize = 0;
  let totalRated = 0;
  for (const entry of Array.isArray(rated) ? rated : []) {
    const rating = Number(entry?.rating);
    if (!Number.isFinite(rating) || rating < 1 || rating > 5) continue;
    totalRated += 1;
    const terpenes = normalizeTerpenes(entry.terpenes);
    if (!terpenes.length) continue;
    sampleSize += 1;
    const contribution = rating - 3;
    if (contribution === 0) continue;
    for (const name of terpenes) {
      raw.set(name, (raw.get(name) ?? 0) + contribution);
    }
  }
  const norm = Math.sqrt([...raw.values()].reduce((sum, w) => sum + w * w, 0));
  const weights: Record<string, number> = {};
  if (norm > 0) {
    for (const [name, w] of [...raw.entries()].sort((a, b) => a[0].localeCompare(b[0]))) {
      if (w !== 0) weights[name] = round3(w / norm);
    }
  }
  const sorted = Object.entries(weights)
    .map(([name, weight]) => ({ name, weight }))
    .sort((a, b) => b.weight - a.weight || a.name.localeCompare(b.name));
  return {
    weights,
    sampleSize,
    totalRated,
    confidence: confidenceFor(sampleSize),
    label: fingerprintLabel(sampleSize),
    topTerpenes: sorted.filter(t => t.weight > 0).slice(0, 5),
    avoidTerpenes: sorted.filter(t => t.weight < 0).reverse().slice(0, 5)
  };
}

export interface TerpeneSimilarity {
  /** Cosine similarity -1..1, or null when it cannot be known. */
  similarity: number | null;
  matchedTerpenes: string[];
  cautionTerpenes: string[];
}

/**
 * Cosine similarity between the fingerprint and an item's terpene
 * list (presence vector). Null — not zero — when the fingerprint is
 * empty or the item lists no terpenes: absence of data is not a
 * bad match.
 */
export function terpeneSimilarity(
  fingerprint: TerpeneFingerprint,
  terpenes: string[] | null | undefined
): TerpeneSimilarity {
  const names = normalizeTerpenes(terpenes);
  const weighted = names
    .map(name => ({ name, weight: fingerprint.weights[name] ?? 0 }))
    .sort((a, b) => b.weight - a.weight || a.name.localeCompare(b.name));
  const matchedTerpenes = weighted.filter(t => t.weight > 0).map(t => t.name);
  const cautionTerpenes = weighted.filter(t => t.weight < 0).reverse().map(t => t.name);
  if (!names.length || !Object.keys(fingerprint.weights).length) {
    return { similarity: null, matchedTerpenes, cautionTerpenes };
  }
  // Fingerprint weights are already unit-normalized; the presence
  // vector normalizes by sqrt(count).
  const dot = weighted.reduce((sum, t) => sum + t.weight, 0);
  const similarity = Math.max(-1, Math.min(1, dot / Math.sqrt(names.length)));
  return { similarity: round3(similarity), matchedTerpenes, cautionTerpenes };
}

function pricePerGramOf(item: MenuItemInput): number | null {
  const direct = Number(item.pricePerGram);
  if (Number.isFinite(direct) && direct > 0) return round3(direct);
  const price = Number(item.price);
  const grams = Number(item.grams);
  if (Number.isFinite(price) && price > 0 && Number.isFinite(grams) && grams > 0) {
    return round3(price / grams);
  }
  return null;
}

const money = (n: number): string => `$${n.toFixed(2)}`;
const listNames = (names: string[]): string =>
  names.length <= 1 ? (names[0] ?? '')
    : `${names.slice(0, -1).join(', ')} and ${names[names.length - 1]}`;

/**
 * Rank menu items against the fingerprint. Combined score is
 * 80% terpene match + 20% price value when both are known; a known
 * match alone scores as itself. An unknown match scores null no
 * matter how cheap the item is — price alone must never outrank a
 * known match — and unknown-match items sort after scored ones,
 * ordered by value. Ties break by name so ordering is deterministic.
 */
export function rankMenu(
  items: MenuItemInput[],
  fingerprint: TerpeneFingerprint
): MenuRanking {
  const list = (Array.isArray(items) ? items : []).slice(0, 200);
  const prices = list.map(pricePerGramOf)
    .filter((p): p is number => p !== null)
    .sort((a, b) => a - b);
  const minPrice = prices[0] ?? null;
  const maxPrice = prices[prices.length - 1] ?? null;
  const medianPrice = prices.length
    ? prices[Math.floor(prices.length / 2)] : null;

  const ranked: RankedMenuItem[] = list.map(item => {
    const name = String(item.name ?? item.strainName ?? '').trim() || 'Unnamed item';
    const pricePerGram = pricePerGramOf(item);
    const { similarity, matchedTerpenes, cautionTerpenes } =
      terpeneSimilarity(fingerprint, item.terpenes);
    const matchScore = similarity === null
      ? null : Math.round(((similarity + 1) / 2) * 100);
    let valueScore: number | null = null;
    if (pricePerGram !== null && minPrice !== null && maxPrice !== null) {
      valueScore = maxPrice === minPrice
        ? 50
        : Math.round(((maxPrice - pricePerGram) / (maxPrice - minPrice)) * 100);
    }
    let score: number | null = null;
    if (matchScore !== null && valueScore !== null) {
      score = Math.round(matchScore * MENU_MATCH_WEIGHT + valueScore * MENU_VALUE_WEIGHT);
    } else if (matchScore !== null) {
      score = matchScore;
    }
    // matchScore null -> score stays null (see rankMenu doc).

    const explain: string[] = [];
    if (similarity === null) {
      explain.push(fingerprint.sampleSize === 0
        ? 'No fingerprint yet, so terpene match is unknown for this item.'
        : 'No terpene data listed, so match is unknown — that is missing data, not a bad match.');
    } else if (matchedTerpenes.length) {
      explain.push(
        `Shares ${listNames(matchedTerpenes.slice(0, 3))} with strains you rated highly.`);
    } else if (!cautionTerpenes.length) {
      explain.push('None of its listed terpenes show up in your rated strains yet.');
    }
    if (cautionTerpenes.length) {
      explain.push(
        `Contains ${listNames(cautionTerpenes.slice(0, 3))}, which shows up in strains you rated lower.`);
    }
    if (pricePerGram !== null && medianPrice !== null && prices.length > 1) {
      if (pricePerGram < medianPrice) {
        explain.push(`Priced below this menu's median (${money(pricePerGram)}/g vs ${money(medianPrice)}/g median).`);
      } else if (pricePerGram > medianPrice) {
        explain.push(`Priced above this menu's median (${money(pricePerGram)}/g vs ${money(medianPrice)}/g median).`);
      } else {
        explain.push(`Priced at this menu's median (${money(pricePerGram)}/g).`);
      }
    } else if (pricePerGram === null) {
      explain.push('No price listed, so value is not scored.');
    }

    return {
      id: typeof item.id === 'string' && item.id ? item.id : null,
      name,
      score,
      matchScore,
      valueScore,
      similarity,
      pricePerGram,
      matchedTerpenes,
      cautionTerpenes,
      explain,
      label: fingerprint.label
    };
  });

  ranked.sort((a, b) => {
    if (a.score === null && b.score === null) {
      const byValue = (b.valueScore ?? -1) - (a.valueScore ?? -1);
      return byValue !== 0 ? byValue : a.name.localeCompare(b.name);
    }
    if (a.score === null) return 1;
    if (b.score === null) return -1;
    return b.score - a.score || a.name.localeCompare(b.name);
  });
  return { fingerprint, items: ranked };
}
