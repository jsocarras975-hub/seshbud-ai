// SeshBudAI 2.9.0 Stage C: email verification — pure logic only
// (unit-tested in test/stagec.test.ts). No I/O here; app.ts owns DB,
// auth, rate-limit, and Resend wiring, mirroring the 2.5.0 password
// reset pattern in hardening.ts.
//
// Posture: verification is additive and never a lockout. An unverified
// account signs in and uses the app exactly as before; emailVerified
// is a status flag clients can show and nudge on. Tokens are 32 random
// bytes, only their SHA-256 hash is stored, 24-hour expiry,
// single-use, and issuing a new one invalidates prior unused tokens
// (app.ts). Resends are throttled per account: a cooldown between
// sends plus a daily cap, decided here from the account's recent
// issue times so the math is testable without a database.
import { createHash, randomBytes, timingSafeEqual } from 'node:crypto';
import { mailerConfigured } from './hardening.js';

export const EMAIL_VERIFICATION_TTL_MS = 24 * 60 * 60_000;
/** Minimum gap between two verification emails to the same account. */
export const EMAIL_VERIFICATION_COOLDOWN_MS = 60_000;
/** Max verification emails per account per rolling 24 hours. */
export const EMAIL_VERIFICATION_DAILY_CAP = 5;
export const EMAIL_VERIFICATION_WINDOW_MS = 24 * 60 * 60_000;

/** SHA-256 hex of a verification token; only this hash is ever stored. */
export function hashVerificationToken(token: string): string {
  return createHash('sha256').update(token).digest('hex');
}

/** Fresh single-use verification token: 32 random bytes, base64url. */
export function generateVerificationToken(nowMs: number = Date.now()): {
  token: string; tokenHash: string; expiresAt: Date;
} {
  const token = randomBytes(32).toString('base64url');
  return {
    token,
    tokenHash: hashVerificationToken(token),
    expiresAt: new Date(nowMs + EMAIL_VERIFICATION_TTL_MS)
  };
}

/**
 * Timing-safe check of a presented token against a stored hash.
 * (The route looks the row up by hash; this is the belt-and-braces
 * comparison so a hash-prefix timing signal can never be the oracle.)
 */
export function verificationTokenMatches(token: unknown, storedHash: unknown): boolean {
  if (typeof token !== 'string' || !token) return false;
  if (typeof storedHash !== 'string' || !/^[0-9a-f]{64}$/.test(storedHash)) return false;
  const presented = Buffer.from(hashVerificationToken(token), 'hex');
  const stored = Buffer.from(storedHash, 'hex');
  return presented.length === stored.length && timingSafeEqual(presented, stored);
}

export interface VerificationTokenRow {
  token_hash: string;
  expires_at: string | Date;
  used_at: string | Date | null;
}

export type VerificationDecision =
  | { ok: true }
  | { ok: false; reason: 'invalid' | 'expired' | 'used' };

/**
 * Single-use + expiry decision for a confirm attempt. `row` is the
 * stored token row found by hash lookup (null when no row matched).
 * The route still claims the token atomically in SQL, so concurrent
 * confirms cannot both succeed; this decides the plain outcome and
 * the reason (the HTTP layer deliberately answers all failures with
 * one generic message — no oracle about which check failed).
 */
export function decideVerificationToken(
  row: VerificationTokenRow | null | undefined,
  presentedToken: unknown,
  nowMs: number = Date.now()
): VerificationDecision {
  if (!row || !verificationTokenMatches(presentedToken, row.token_hash)) {
    return { ok: false, reason: 'invalid' };
  }
  if (row.used_at) return { ok: false, reason: 'used' };
  const expires = row.expires_at instanceof Date
    ? row.expires_at.getTime() : Date.parse(row.expires_at);
  if (!Number.isFinite(expires) || expires <= nowMs) {
    return { ok: false, reason: 'expired' };
  }
  return { ok: true };
}

export function isVerificationTokenUsable(
  row: { expires_at: string | Date; used_at: string | Date | null },
  nowMs: number = Date.now()
): boolean {
  if (row.used_at) return false;
  const expires = row.expires_at instanceof Date
    ? row.expires_at.getTime() : Date.parse(row.expires_at);
  return Number.isFinite(expires) && expires > nowMs;
}

/** Verification mail uses the same Resend env as password reset. */
export function verificationMailerConfigured(
  env: Record<string, string | undefined> = process.env
): boolean {
  return mailerConfigured(env);
}

/**
 * Emailed verification link: <base>/?verify=<token>. Base comes from
 * EMAIL_VERIFICATION_URL_BASE, falling back to the password-reset
 * base (same web app), then the deployed web origin.
 */
export function emailVerificationLink(
  env: Record<string, string | undefined>,
  token: string
): string {
  const base = (env.EMAIL_VERIFICATION_URL_BASE?.trim()
    || env.PASSWORD_RESET_URL_BASE?.trim()
    || 'https://seshbud-web.vercel.app').replace(/\/+$/, '');
  return `${base}/?verify=${encodeURIComponent(token)}`;
}

/** Additive status flag for /me and session payloads. */
export function isEmailVerified(
  emailVerifiedAt: string | Date | null | undefined
): boolean {
  if (!emailVerifiedAt) return false;
  const at = emailVerifiedAt instanceof Date
    ? emailVerifiedAt.getTime() : Date.parse(emailVerifiedAt);
  return Number.isFinite(at);
}

export type ResendDecision =
  | { action: 'send' }
  | { action: 'already_verified' }
  | { action: 'unavailable' }
  | { action: 'cooldown'; retryAfterSeconds: number }
  | { action: 'cap'; retryAfterSeconds: number };

/**
 * Resend throttle decision for one account. `recentIssueTimesMs` is
 * every token issue time for the account inside the rolling window
 * (any order; app.ts reads them from email_verification_tokens).
 * Order matters for honesty: an already-verified account is told so
 * even when no mailer is configured, and a missing mailer is reported
 * before throttle state so the client shows the real blocker.
 */
export function decideVerificationResend(input: {
  alreadyVerified: boolean;
  mailerAvailable: boolean;
  recentIssueTimesMs: number[];
  nowMs?: number;
}): ResendDecision {
  const nowMs = input.nowMs ?? Date.now();
  if (input.alreadyVerified) return { action: 'already_verified' };
  if (!input.mailerAvailable) return { action: 'unavailable' };
  const inWindow = input.recentIssueTimesMs
    .filter(t => Number.isFinite(t) && t > nowMs - EMAIL_VERIFICATION_WINDOW_MS && t <= nowMs)
    .sort((a, b) => a - b);
  if (inWindow.length >= EMAIL_VERIFICATION_DAILY_CAP) {
    // The cap lifts when the oldest in-window send ages out.
    const retryAfterMs = inWindow[0] + EMAIL_VERIFICATION_WINDOW_MS - nowMs;
    return { action: 'cap', retryAfterSeconds: Math.max(1, Math.ceil(retryAfterMs / 1000)) };
  }
  const last = inWindow[inWindow.length - 1];
  if (last !== undefined && nowMs - last < EMAIL_VERIFICATION_COOLDOWN_MS) {
    const retryAfterMs = EMAIL_VERIFICATION_COOLDOWN_MS - (nowMs - last);
    return { action: 'cooldown', retryAfterSeconds: Math.max(1, Math.ceil(retryAfterMs / 1000)) };
  }
  return { action: 'send' };
}
