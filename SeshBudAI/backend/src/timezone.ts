// Per-user timezone helpers (2.4.1). The user's IANA zone lives in
// users.settings.timezone (JSONB, no schema migration). Every "today"
// boundary — check-in day, dosesToday, Sweet Spot hour buckets, day
// rollover — is the user's local midnight in that zone. Missing or
// invalid values fall back to UTC so old clients keep working.

export const FALLBACK_TIME_ZONE = 'UTC';

// IANA names only: "America/Chicago", "Etc/UTC", plain "UTC". Bare offsets
// ("+05:00") and abbreviations ("CST") are rejected even though Intl would
// accept some of them — offsets don't follow DST and abbreviations are
// ambiguous, so neither is a safe stored value.
const IANA_PATTERN = /^(?:UTC|GMT|[A-Za-z][A-Za-z0-9_+-]*(?:\/[A-Za-z0-9_+-]+)+)$/;

export function isValidTimeZone(value: unknown): value is string {
  if (typeof value !== 'string' || !IANA_PATTERN.test(value)) return false;
  try {
    new Intl.DateTimeFormat('en-US', { timeZone: value });
    return true;
  } catch {
    return false;
  }
}

/** Canonical IANA name (e.g. Etc/UTC -> UTC), or null when invalid. */
export function canonicalTimeZone(value: unknown): string | null {
  if (!isValidTimeZone(value)) return null;
  try {
    return new Intl.DateTimeFormat('en-US', { timeZone: value }).resolvedOptions().timeZone;
  } catch {
    return null;
  }
}

/** Stored value -> usable zone, UTC when missing/invalid. */
export function resolveTimeZone(value: unknown): string {
  return canonicalTimeZone(value) ?? FALLBACK_TIME_ZONE;
}

interface LocalParts { year: number; month: number; day: number; hour: number; minute: number; second: number }

export function localParts(date: Date, timeZone: string): LocalParts {
  const parts = new Intl.DateTimeFormat('en-US', {
    timeZone: resolveTimeZone(timeZone),
    year: 'numeric', month: '2-digit', day: '2-digit',
    hour: '2-digit', minute: '2-digit', second: '2-digit',
    hourCycle: 'h23'
  }).formatToParts(date);
  const get = (type: string) => Number(parts.find(p => p.type === type)?.value ?? 0);
  return {
    year: get('year'), month: get('month'), day: get('day'),
    hour: get('hour') % 24, minute: get('minute'), second: get('second')
  };
}

const pad2 = (n: number) => String(n).padStart(2, '0');

/** Local calendar day as YYYY-MM-DD in the given zone. */
export function localDayKey(date: Date, timeZone: string): string {
  const p = localParts(date, timeZone);
  return `${p.year}-${pad2(p.month)}-${pad2(p.day)}`;
}

/** Local hour 0-23 in the given zone (Sweet Spot buckets). */
export function localHour(date: Date, timeZone: string): number {
  return localParts(date, timeZone).hour;
}

/** Shift a YYYY-MM-DD day key by whole days (pure calendar arithmetic). */
export function addDaysToDayKey(dayKey: string, days: number): string {
  const [y, m, d] = dayKey.split('-').map(Number);
  const dt = new Date(Date.UTC(y, m - 1, d + days));
  return `${dt.getUTCFullYear()}-${pad2(dt.getUTCMonth() + 1)}-${pad2(dt.getUTCDate())}`;
}

/** Whole calendar days from a to b (b - a), both YYYY-MM-DD. */
export function dayKeyDiff(a: string, b: string): number {
  const toMs = (k: string) => {
    const [y, m, d] = k.split('-').map(Number);
    return Date.UTC(y, m - 1, d);
  };
  return Math.round((toMs(b) - toMs(a)) / 86_400_000);
}

/**
 * Instant of local midnight at the start of `date`'s local day in `timeZone`.
 * Iteratively corrects a UTC-midnight guess by the zone offset at that guess,
 * which handles DST transition days (23/25-hour local days).
 */
export function startOfLocalDay(date: Date, timeZone: string): Date {
  const tz = resolveTimeZone(timeZone);
  const p = localParts(date, tz);
  let guess = Date.UTC(p.year, p.month - 1, p.day);
  for (let i = 0; i < 3; i++) {
    const gp = localParts(new Date(guess), tz);
    const guessAsLocalUtc = Date.UTC(gp.year, gp.month - 1, gp.day, gp.hour, gp.minute, gp.second);
    const offsetMs = guessAsLocalUtc - guess; // local clock minus UTC clock
    const corrected = Date.UTC(p.year, p.month - 1, p.day) - offsetMs;
    if (corrected === guess) break;
    guess = corrected;
  }
  return new Date(guess);
}

/** Calendar days between an instant and now, in the user's zone (>= 0). */
export function localDaysSince(instant: Date, now: Date, timeZone: string): number {
  return Math.max(0, dayKeyDiff(localDayKey(instant, timeZone), localDayKey(now, timeZone)));
}
