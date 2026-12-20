// Dispensary-label scan extraction (2.0.0): pure parsing/validation of the
// vision model's structured JSON. The route owns auth, rate limiting, magic
// bytes, and the provider call; this module never sees or logs the image.

export interface LabelExtraction {
  strain: string | null;
  thcPercent: number | null;
  cbdPercent: number | null;
  terpenes: string[];
  weightGrams: number | null;
  confidence: number | null; // 0..1
}

export const EMPTY_LABEL: LabelExtraction = {
  strain: null, thcPercent: null, cbdPercent: null,
  terpenes: [], weightGrams: null, confidence: null
};

const clampNumber = (value: unknown, min: number, max: number): number | null => {
  if (value === null || value === undefined || typeof value === 'boolean') return null;
  let n: number;
  if (typeof value === 'string') {
    const trimmed = value.trim().replace(/(?:%|grams?|g)$/i, '').trim();
    if (!trimmed) return null;
    n = Number(trimmed);
  } else if (typeof value === 'number') {
    n = value;
  } else {
    return null;
  }
  if (!Number.isFinite(n)) return null;
  return Math.min(max, Math.max(min, Math.round(n * 100) / 100));
};

const cleanTerpenes = (value: unknown): string[] => {
  const list = Array.isArray(value) ? value
    : typeof value === 'string' ? value.split(/[,;/]/)
    : [];
  const seen = new Set<string>();
  const out: string[] = [];
  for (const item of list) {
    if (typeof item !== 'string') continue;
    const name = item.trim().toLowerCase().slice(0, 60);
    if (!name || seen.has(name)) continue;
    seen.add(name);
    out.push(name);
    if (out.length >= 20) break;
  }
  return out;
};

/** Parse the model's reply (bare JSON or fenced/prose-wrapped) into a
 *  validated extraction. Returns null when nothing usable is present so
 *  the route can answer with the manual-entry fallback. */
export function parseLabelExtraction(raw: string): LabelExtraction | null {
  if (!raw || typeof raw !== 'string') return null;
  const match = raw.match(/\{[\s\S]*\}/);
  if (!match) return null;
  let data: Record<string, unknown>;
  try {
    const parsed = JSON.parse(match[0]) as unknown;
    if (!parsed || typeof parsed !== 'object' || Array.isArray(parsed)) return null;
    data = parsed as Record<string, unknown>;
  } catch {
    return null;
  }
  const strainRaw = data.strain ?? data.strainName ?? data.name;
  const strain = typeof strainRaw === 'string' && strainRaw.trim()
    ? strainRaw.trim().slice(0, 120) : null;
  let confidence = clampNumber(data.confidence, 0, 100);
  if (confidence !== null && confidence > 1) confidence = Math.round((confidence / 100) * 100) / 100;
  const extraction: LabelExtraction = {
    strain,
    thcPercent: clampNumber(data.thcPercent ?? data.thc_percent ?? data.thc, 0, 100),
    cbdPercent: clampNumber(data.cbdPercent ?? data.cbd_percent ?? data.cbd, 0, 100),
    terpenes: cleanTerpenes(data.terpenes),
    weightGrams: clampNumber(data.weightGrams ?? data.weight_grams ?? data.weight, 0, 100000),
    confidence
  };
  const hasAnything = extraction.strain !== null || extraction.thcPercent !== null
    || extraction.cbdPercent !== null || extraction.terpenes.length > 0
    || extraction.weightGrams !== null;
  return hasAnything ? extraction : null;
}
