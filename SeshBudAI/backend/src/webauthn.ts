// WebAuthn / passkeys (2.7.0 Stage A), Node crypto only — no new
// dependency. Scope is deliberately narrow and honest:
//   * attestation format "none" only (what browsers/Android platform
//     authenticators send when the RP asks for attestation:'none');
//     any other fmt is rejected plainly, never waved through.
//   * COSE algorithms ES256 (-7, EC2 P-256) and RS256 (-257, RSA).
//   * Assertion verification checks type, challenge, origin, RP ID
//     hash, user-presence flag, signature, and sign-count regression.
// Everything here is pure (no DB, no Fastify) so unit tests can drive
// it with a generated P-256 keypair. app.ts owns storage: challenges
// are stored hashed, single-use, 5-minute expiry; credentials store
// the base64url COSE public key bytes.
import {
  createHash, createPublicKey, randomBytes, timingSafeEqual, verify as cryptoVerify,
  type KeyObject
} from 'node:crypto';

export const WEBAUTHN_CHALLENGE_TTL_MS = 5 * 60_000;
export const PASSKEYS_UNAVAILABLE = {
  error: "Passkeys aren't set up on this server yet. Sign in with your password instead.",
  code: 'passkeys_unavailable'
} as const;

// --- base64url ---------------------------------------------------------------
export const b64urlEncode = (buf: Buffer | Uint8Array): string =>
  Buffer.from(buf).toString('base64url');

/** Strict base64url decode: rejects padding/junk instead of guessing. */
export function b64urlDecode(value: unknown, maxBytes = 8192): Buffer | null {
  if (typeof value !== 'string' || value.length === 0) return null;
  if (!/^[A-Za-z0-9_-]+$/.test(value)) return null;
  try {
    const buf = Buffer.from(value, 'base64url');
    if (buf.length === 0 || buf.length > maxBytes) return null;
    // Round-trip so non-canonical encodings (ignored bits) fail closed.
    if (buf.toString('base64url') !== value) return null;
    return buf;
  } catch {
    return null;
  }
}

// --- RP configuration ----------------------------------------------------------
export interface WebauthnConfig {
  configured: boolean;
  rpId: string;
  rpName: string;
  origins: string[];
  source: 'env' | 'dev-origin' | 'none';
}

const RP_ID_RE = /^[a-z0-9]([a-z0-9-]*[a-z0-9])?(\.[a-z0-9]([a-z0-9-]*[a-z0-9])?)*$/i;

function validOrigin(origin: string): boolean {
  if (/^android:apk-key-hash:[A-Za-z0-9_-]+$/.test(origin)) return true;
  try {
    const url = new URL(origin);
    if (url.origin !== origin) return false;
    if (url.protocol === 'https:') return true;
    // Plain http only for loopback development origins.
    return url.protocol === 'http:' &&
      ['localhost', '127.0.0.1', '[::1]'].includes(url.hostname);
  } catch {
    return false;
  }
}

/**
 * Resolve RP config. Production requires WEBAUTHN_RP_ID and
 * WEBAUTHN_ORIGINS (comma-separated exact origins, e.g.
 * "https://seshbud-web.vercel.app,android:apk-key-hash:<hash>") —
 * unset or invalid means passkeys answer 503 passkeys_unavailable,
 * never a guessed RP. Outside production, a loopback Origin header
 * may supply dev defaults so localhost passkey testing works.
 */
export function resolveWebauthnConfig(
  env: Record<string, string | undefined>,
  requestOrigin?: string | null
): WebauthnConfig {
  const rpName = (env.WEBAUTHN_RP_NAME ?? '').trim() || 'SeshBudAI';
  const rpId = (env.WEBAUTHN_RP_ID ?? '').trim().toLowerCase();
  const origins = (env.WEBAUTHN_ORIGINS ?? '')
    .split(',').map(s => s.trim()).filter(Boolean);
  if (rpId || origins.length) {
    // Partial/invalid env is a misconfiguration, not a cue to guess.
    const ok = RP_ID_RE.test(rpId) && origins.length > 0 && origins.every(validOrigin);
    return ok
      ? { configured: true, rpId, rpName, origins, source: 'env' }
      : { configured: false, rpId: '', rpName, origins: [], source: 'none' };
  }
  if (env.NODE_ENV !== 'production' && requestOrigin && validOrigin(requestOrigin)) {
    try {
      const url = new URL(requestOrigin);
      if (['localhost', '127.0.0.1'].includes(url.hostname)) {
        return {
          configured: true, rpId: url.hostname, rpName,
          origins: [requestOrigin], source: 'dev-origin'
        };
      }
    } catch { /* fall through to unconfigured */ }
  }
  return { configured: false, rpId: '', rpName, origins: [], source: 'none' };
}

// --- challenges ------------------------------------------------------------------
export function generateChallenge(): { challenge: string; challengeHash: string; expiresAt: Date } {
  const challenge = b64urlEncode(randomBytes(32));
  return {
    challenge,
    challengeHash: hashChallenge(challenge),
    expiresAt: new Date(Date.now() + WEBAUTHN_CHALLENGE_TTL_MS)
  };
}

export const hashChallenge = (challenge: string): string =>
  createHash('sha256').update(challenge, 'utf8').digest('hex');

export interface ChallengeRow {
  purpose: string;
  user_id: string | null;
  expires_at: Date | string;
  used_at: Date | string | null;
}

/** Pure lifecycle decision; app.ts still claims the row atomically. */
export function isChallengeUsable(
  row: ChallengeRow | null | undefined,
  purpose: 'register' | 'auth',
  userId: string | null,
  now: Date = new Date()
): boolean {
  if (!row || row.used_at) return false;
  if (row.purpose !== purpose) return false;
  // A challenge bound to a user may only be spent by that user; an
  // unbound (discoverable sign-in) challenge may be spent by whoever
  // proves possession of a registered credential.
  if (row.user_id !== null && userId !== null && row.user_id !== userId) return false;
  if (row.user_id !== null && userId === null) return false;
  return new Date(row.expires_at).getTime() > now.getTime();
}

// --- minimal CBOR decoder ---------------------------------------------------------
// Only what attestation objects / COSE keys need: unsigned/negative
// ints, byte/text strings, arrays, maps, false/true/null. Indefinite
// lengths, floats, tags and reserved values are rejected.
export class CborError extends Error {}

export function decodeCbor(buf: Buffer, offset = 0): { value: unknown; bytesRead: number } {
  let pos = offset;
  const read = (n: number): Buffer => {
    if (pos + n > buf.length) throw new CborError('truncated');
    const out = buf.subarray(pos, pos + n);
    pos += n;
    return out;
  };
  const decode = (depth: number): unknown => {
    if (depth > 12) throw new CborError('too deep');
    const initial = read(1)[0];
    const major = initial >> 5;
    const minor = initial & 0x1f;
    let arg: number;
    if (minor < 24) arg = minor;
    else if (minor === 24) arg = read(1)[0];
    else if (minor === 25) arg = read(2).readUInt16BE(0);
    else if (minor === 26) arg = read(4).readUInt32BE(0);
    else if (minor === 27) {
      const big = read(8).readBigUInt64BE(0);
      if (big > BigInt(Number.MAX_SAFE_INTEGER)) throw new CborError('int too large');
      arg = Number(big);
    } else throw new CborError('indefinite/reserved length');
    switch (major) {
      case 0: return arg;
      case 1: return -1 - arg;
      case 2: return Buffer.from(read(arg));
      case 3: return read(arg).toString('utf8');
      case 4: return Array.from({ length: arg }, () => decode(depth + 1));
      case 5: {
        const map = new Map<unknown, unknown>();
        for (let i = 0; i < arg; i++) {
          const key = decode(depth + 1);
          map.set(key, decode(depth + 1));
        }
        return map;
      }
      case 7:
        if (arg === 20) return false;
        if (arg === 21) return true;
        if (arg === 22) return null;
        throw new CborError('unsupported simple value');
      default:
        throw new CborError('unsupported major type');
    }
  };
  const value = decode(0);
  return { value, bytesRead: pos - offset };
}

// --- COSE keys ---------------------------------------------------------------------
export interface CoseKeyInfo { alg: -7 | -257; key: KeyObject }

export function coseKeyToKeyObject(coseBytes: Buffer): CoseKeyInfo | null {
  let decoded: unknown;
  try {
    const { value, bytesRead } = decodeCbor(coseBytes);
    if (bytesRead !== coseBytes.length) return null;
    decoded = value;
  } catch {
    return null;
  }
  if (!(decoded instanceof Map)) return null;
  const kty = decoded.get(1);
  const alg = decoded.get(3);
  try {
    if (kty === 2 && alg === -7 && decoded.get(-1) === 1) {
      const x = decoded.get(-2);
      const y = decoded.get(-3);
      if (!Buffer.isBuffer(x) || !Buffer.isBuffer(y) || x.length !== 32 || y.length !== 32) return null;
      return {
        alg: -7,
        key: createPublicKey({
          key: { kty: 'EC', crv: 'P-256', x: b64urlEncode(x), y: b64urlEncode(y) },
          format: 'jwk'
        })
      };
    }
    if (kty === 3 && alg === -257) {
      const n = decoded.get(-1);
      const e = decoded.get(-2);
      if (!Buffer.isBuffer(n) || !Buffer.isBuffer(e) ||
          n.length < 128 || n.length > 1024 || e.length === 0 || e.length > 8) return null;
      return {
        alg: -257,
        key: createPublicKey({
          key: { kty: 'RSA', n: b64urlEncode(n), e: b64urlEncode(e) },
          format: 'jwk'
        })
      };
    }
  } catch {
    return null;
  }
  return null;
}

// --- authenticator data -------------------------------------------------------------
export interface AuthenticatorData {
  rpIdHash: Buffer;
  userPresent: boolean;
  userVerified: boolean;
  hasAttestedCredentialData: boolean;
  signCount: number;
  credentialId?: Buffer;
  cosePublicKey?: Buffer;
}

export function parseAuthenticatorData(buf: Buffer): AuthenticatorData | null {
  if (buf.length < 37) return null;
  const flags = buf[32];
  const out: AuthenticatorData = {
    rpIdHash: buf.subarray(0, 32),
    userPresent: (flags & 0x01) !== 0,
    userVerified: (flags & 0x04) !== 0,
    hasAttestedCredentialData: (flags & 0x40) !== 0,
    signCount: buf.readUInt32BE(33)
  };
  if (out.hasAttestedCredentialData) {
    if (buf.length < 37 + 16 + 2) return null;
    const credIdLen = buf.readUInt16BE(37 + 16);
    const credStart = 37 + 16 + 2;
    if (credIdLen === 0 || credIdLen > 1024 || credStart + credIdLen > buf.length) return null;
    out.credentialId = Buffer.from(buf.subarray(credStart, credStart + credIdLen));
    try {
      const { bytesRead } = decodeCbor(buf, credStart + credIdLen);
      out.cosePublicKey = Buffer.from(
        buf.subarray(credStart + credIdLen, credStart + credIdLen + bytesRead));
    } catch {
      return null;
    }
  }
  return out;
}

// --- clientDataJSON -------------------------------------------------------------------
export interface ClientData { type: string; challenge: string; origin: string; crossOrigin?: boolean }

export function parseClientData(buf: Buffer): ClientData | null {
  try {
    const parsed = JSON.parse(buf.toString('utf8'));
    if (typeof parsed?.type !== 'string' ||
        typeof parsed?.challenge !== 'string' ||
        typeof parsed?.origin !== 'string') return null;
    return parsed as ClientData;
  } catch {
    return null;
  }
}

function checkClientData(
  clientData: ClientData,
  expectedType: 'webauthn.create' | 'webauthn.get',
  expectedChallenge: string,
  config: WebauthnConfig
): string | null {
  if (clientData.type !== expectedType) return 'wrong ceremony type';
  if (clientData.crossOrigin === true) return 'cross-origin ceremony';
  const given = Buffer.from(clientData.challenge, 'utf8');
  const expected = Buffer.from(expectedChallenge, 'utf8');
  if (given.length !== expected.length || !timingSafeEqual(given, expected)) {
    return 'challenge mismatch';
  }
  if (!config.origins.includes(clientData.origin)) return 'origin not allowed';
  return null;
}

function checkAuthData(authData: AuthenticatorData, config: WebauthnConfig): string | null {
  const expectedHash = createHash('sha256').update(config.rpId, 'utf8').digest();
  if (!timingSafeEqual(authData.rpIdHash, expectedHash)) return 'rp id mismatch';
  if (!authData.userPresent) return 'user not present';
  return null;
}

// --- registration (attestation "none") --------------------------------------------------
export type RegistrationResult =
  | { ok: true; credentialId: string; publicKey: string; signCount: number; alg: number }
  | { ok: false; error: string };

export function verifyRegistration(input: {
  attestationObject: Buffer;
  clientDataJSON: Buffer;
  expectedChallenge: string;
  config: WebauthnConfig;
}): RegistrationResult {
  const clientData = parseClientData(input.clientDataJSON);
  if (!clientData) return { ok: false, error: 'invalid client data' };
  const clientError = checkClientData(clientData, 'webauthn.create', input.expectedChallenge, input.config);
  if (clientError) return { ok: false, error: clientError };
  let attestation: unknown;
  try {
    const { value, bytesRead } = decodeCbor(input.attestationObject);
    if (bytesRead !== input.attestationObject.length) return { ok: false, error: 'invalid attestation' };
    attestation = value;
  } catch {
    return { ok: false, error: 'invalid attestation' };
  }
  if (!(attestation instanceof Map)) return { ok: false, error: 'invalid attestation' };
  // Only "none": we asked for it, and we do not pretend to verify
  // packed/fido-u2f attestation statements we cannot check.
  if (attestation.get('fmt') !== 'none') return { ok: false, error: 'unsupported attestation format' };
  const authDataBytes = attestation.get('authData');
  if (!Buffer.isBuffer(authDataBytes)) return { ok: false, error: 'invalid attestation' };
  const authData = parseAuthenticatorData(authDataBytes);
  if (!authData?.credentialId || !authData.cosePublicKey) {
    return { ok: false, error: 'missing attested credential data' };
  }
  const authError = checkAuthData(authData, input.config);
  if (authError) return { ok: false, error: authError };
  const cose = coseKeyToKeyObject(authData.cosePublicKey);
  if (!cose) return { ok: false, error: 'unsupported credential key (ES256/RS256 only)' };
  return {
    ok: true,
    credentialId: b64urlEncode(authData.credentialId),
    publicKey: b64urlEncode(authData.cosePublicKey),
    signCount: authData.signCount,
    alg: cose.alg
  };
}

// --- assertion ----------------------------------------------------------------------------
export type AssertionResult =
  | { ok: true; newSignCount: number; userVerified: boolean }
  | { ok: false; error: string; signCountRegression?: boolean };

/**
 * Sign-count rule (WebAuthn §7.2 step 21): authenticators that always
 * report 0 are fine; once a non-zero count is seen it must strictly
 * increase, otherwise the credential may be cloned.
 */
export function checkSignCount(stored: number, presented: number):
  { ok: true; newSignCount: number } | { ok: false; signCountRegression: true } {
  if (stored === 0 && presented === 0) return { ok: true, newSignCount: 0 };
  if (presented > stored) return { ok: true, newSignCount: presented };
  return { ok: false, signCountRegression: true };
}

export function verifyAssertion(input: {
  storedPublicKey: string; // base64url COSE bytes
  storedSignCount: number;
  authenticatorData: Buffer;
  clientDataJSON: Buffer;
  signature: Buffer;
  expectedChallenge: string;
  config: WebauthnConfig;
}): AssertionResult {
  const clientData = parseClientData(input.clientDataJSON);
  if (!clientData) return { ok: false, error: 'invalid client data' };
  const clientError = checkClientData(clientData, 'webauthn.get', input.expectedChallenge, input.config);
  if (clientError) return { ok: false, error: clientError };
  const authData = parseAuthenticatorData(input.authenticatorData);
  if (!authData) return { ok: false, error: 'invalid authenticator data' };
  const authError = checkAuthData(authData, input.config);
  if (authError) return { ok: false, error: authError };
  const coseBytes = b64urlDecode(input.storedPublicKey, 4096);
  const cose = coseBytes ? coseKeyToKeyObject(coseBytes) : null;
  if (!cose) return { ok: false, error: 'stored credential key is unusable' };
  const signed = Buffer.concat([
    input.authenticatorData,
    createHash('sha256').update(input.clientDataJSON).digest()
  ]);
  let signatureOk = false;
  try {
    signatureOk = cose.alg === -7
      ? cryptoVerify('sha256', signed, { key: cose.key, dsaEncoding: 'der' }, input.signature)
      : cryptoVerify('sha256', signed, cose.key, input.signature);
  } catch {
    signatureOk = false;
  }
  if (!signatureOk) return { ok: false, error: 'signature verification failed' };
  const count = checkSignCount(input.storedSignCount, authData.signCount);
  if (!count.ok) {
    return { ok: false, error: 'sign count did not increase (possible cloned passkey)', signCountRegression: true };
  }
  return { ok: true, newSignCount: count.newSignCount, userVerified: authData.userVerified };
}

/** User handle sent at registration: the raw UUID bytes, base64url. */
export function userHandleFor(userId: string): string {
  return b64urlEncode(Buffer.from(userId.replace(/-/g, ''), 'hex'));
}
export function userIdFromHandle(handle: string): string | null {
  const buf = b64urlDecode(handle, 64);
  if (!buf || buf.length !== 16) return null;
  const hex = buf.toString('hex');
  return `${hex.slice(0, 8)}-${hex.slice(8, 12)}-${hex.slice(12, 16)}-${hex.slice(16, 20)}-${hex.slice(20)}`;
}
