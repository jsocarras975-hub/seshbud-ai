// SeshBudAI 2.7.0 Stage A backend tests: dose idempotency logic,
// WebAuthn challenge lifecycle + registration/assertion verification
// with generated keypair test vectors (authenticatorData /
// clientDataJSON / signature constructed here, ES256 and RS256),
// sign-count regression, RP-env gating, session shapes, and the new
// contracts/ golden fixtures.
import assert from 'node:assert/strict';
import test from 'node:test';
import { readFileSync } from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import {
  createHash, generateKeyPairSync, sign as cryptoSign, type KeyObject
} from 'node:crypto';
import {
  doseCreateResponseSchema, doseCreateSchema, doseInsertOutcome,
  passkeyAuthOptionsSchema, passkeyListSchema, passkeyRegisterOptionsSchema,
  passkeysUnavailableSchema, resolveIdempotencyKey, revokeOthersResponseSchema,
  sessionListSchema
} from '../src/contracts.js';
import {
  b64urlDecode, b64urlEncode, checkSignCount, decodeCbor, generateChallenge,
  hashChallenge, isChallengeUsable, resolveWebauthnConfig, userHandleFor,
  userIdFromHandle, verifyAssertion, verifyRegistration, type WebauthnConfig
} from '../src/webauthn.js';

const contractsDir = path.join(
  path.dirname(fileURLToPath(import.meta.url)), '..', '..', 'contracts');
const fixture = (name: string) =>
  JSON.parse(readFileSync(path.join(contractsDir, name), 'utf8'));

const CONFIG: WebauthnConfig = {
  configured: true, rpId: 'seshbud-web.vercel.app', rpName: 'SeshBudAI',
  origins: ['https://seshbud-web.vercel.app'], source: 'env'
};
const ORIGIN = 'https://seshbud-web.vercel.app';
const CHALLENGE = b64urlEncode(Buffer.alloc(32, 7));

// --- idempotency logic --------------------------------------------------------

test('resolveIdempotencyKey: none, body only, header only, agreeing both', () => {
  const key = '7d8f2a1c-4b3e-4a9d-8c6f-1e2b3c4d5e6f';
  assert.deepEqual(resolveIdempotencyKey(undefined, undefined), { ok: true, key: null });
  assert.deepEqual(resolveIdempotencyKey(key, undefined), { ok: true, key });
  assert.deepEqual(resolveIdempotencyKey(undefined, key), { ok: true, key });
  assert.deepEqual(resolveIdempotencyKey(key, key.toUpperCase()), { ok: true, key });
  assert.deepEqual(resolveIdempotencyKey(undefined, '  '), { ok: true, key: null });
});

test('resolveIdempotencyKey: mismatched or non-UUID header fails plainly', () => {
  const a = '7d8f2a1c-4b3e-4a9d-8c6f-1e2b3c4d5e6f';
  const b = '8d8f2a1c-4b3e-4a9d-8c6f-1e2b3c4d5e6f';
  assert.equal(resolveIdempotencyKey(a, b).ok, false);
  assert.equal(resolveIdempotencyKey(undefined, 'not-a-uuid').ok, false);
  assert.equal(resolveIdempotencyKey(undefined, ['not-a-uuid']).ok, false);
});

test('doseCreateSchema accepts optional UUID key, rejects junk keys', () => {
  assert.equal(doseCreateSchema.safeParse({ method: 'flower' }).success, true);
  assert.equal(doseCreateSchema.safeParse({
    method: 'flower', idempotencyKey: '7d8f2a1c-4b3e-4a9d-8c6f-1e2b3c4d5e6f'
  }).success, true);
  assert.equal(doseCreateSchema.safeParse({
    method: 'flower', idempotencyKey: 'retry-1'
  }).success, false);
});

test('doseInsertOutcome: insert 201, duplicate 200 deduped, neither null', () => {
  const row = { id: 'x' };
  assert.deepEqual(doseInsertOutcome(row, null), { dose: row, deduped: false, status: 201 });
  assert.deepEqual(doseInsertOutcome(null, row), { dose: row, deduped: true, status: 200 });
  assert.equal(doseInsertOutcome(null, null), null);
});

// --- RP config gating -----------------------------------------------------------

test('resolveWebauthnConfig: production without env is unconfigured (503 path)', () => {
  const c = resolveWebauthnConfig({ NODE_ENV: 'production' }, ORIGIN);
  assert.equal(c.configured, false);
  assert.equal(c.source, 'none');
});

test('resolveWebauthnConfig: full env configures, partial/invalid env does not guess', () => {
  const ok = resolveWebauthnConfig({
    NODE_ENV: 'production',
    WEBAUTHN_RP_ID: 'seshbud-web.vercel.app',
    WEBAUTHN_ORIGINS: 'https://seshbud-web.vercel.app,android:apk-key-hash:abc_DEF-123'
  });
  assert.equal(ok.configured, true);
  assert.equal(ok.origins.length, 2);
  assert.equal(resolveWebauthnConfig({
    NODE_ENV: 'production', WEBAUTHN_RP_ID: 'seshbud-web.vercel.app'
  }).configured, false);
  assert.equal(resolveWebauthnConfig({
    NODE_ENV: 'production',
    WEBAUTHN_RP_ID: 'https://seshbud-web.vercel.app',
    WEBAUTHN_ORIGINS: 'https://seshbud-web.vercel.app'
  }).configured, false);
  assert.equal(resolveWebauthnConfig({
    NODE_ENV: 'production',
    WEBAUTHN_RP_ID: 'seshbud-web.vercel.app',
    WEBAUTHN_ORIGINS: 'http://evil.example.com'
  }).configured, false);
});

test('resolveWebauthnConfig: dev loopback origin derives defaults, remote origin does not', () => {
  const dev = resolveWebauthnConfig({ NODE_ENV: 'development' }, 'http://localhost:8080');
  assert.equal(dev.configured, true);
  assert.equal(dev.rpId, 'localhost');
  assert.equal(dev.source, 'dev-origin');
  assert.equal(resolveWebauthnConfig({}, ORIGIN).configured, false);
  assert.equal(resolveWebauthnConfig({ NODE_ENV: 'production' }, 'http://localhost:8080').configured, false);
});

// --- challenge lifecycle ----------------------------------------------------------

test('generateChallenge: 32 random bytes, hash is sha256 of the string, 5-min expiry', () => {
  const a = generateChallenge();
  const b = generateChallenge();
  assert.notEqual(a.challenge, b.challenge);
  assert.equal(b64urlDecode(a.challenge)?.length, 32);
  assert.equal(a.challengeHash, hashChallenge(a.challenge));
  assert.equal(a.challengeHash,
    createHash('sha256').update(a.challenge, 'utf8').digest('hex'));
  const ttl = a.expiresAt.getTime() - Date.now();
  assert.ok(ttl > 4 * 60_000 && ttl <= 5 * 60_000);
});

test('isChallengeUsable: expiry, single-use, purpose and user binding', () => {
  const now = new Date('2026-12-31T15:00:00Z');
  const base = {
    purpose: 'auth', user_id: null,
    expires_at: new Date(now.getTime() + 60_000), used_at: null
  };
  assert.equal(isChallengeUsable(base, 'auth', 'user-1', now), true);
  assert.equal(isChallengeUsable(base, 'register', 'user-1', now), false);
  assert.equal(isChallengeUsable({ ...base, used_at: now }, 'auth', 'user-1', now), false);
  assert.equal(isChallengeUsable(
    { ...base, expires_at: new Date(now.getTime() - 1) }, 'auth', 'user-1', now), false);
  const bound = { ...base, user_id: 'user-1' };
  assert.equal(isChallengeUsable(bound, 'auth', 'user-1', now), true);
  assert.equal(isChallengeUsable(bound, 'auth', 'user-2', now), false);
  assert.equal(isChallengeUsable(bound, 'auth', null, now), false);
  assert.equal(isChallengeUsable(null, 'auth', 'user-1', now), false);
});

// --- WebAuthn test vectors ----------------------------------------------------------
// Minimal CBOR encoder for building attestation objects / COSE keys.
function cborEncode(value: unknown): Buffer {
  if (typeof value === 'number') {
    if (value >= 0 && value < 24) return Buffer.from([value]);
    if (value >= 0 && value < 256) return Buffer.from([0x18, value]);
    if (value < 0 && value >= -24) return Buffer.from([0x20 + (-1 - value)]);
    if (value < 0 && value >= -256) return Buffer.from([0x38, -1 - value]);
    if (value < 0 && value >= -65536) {
      const arg = -1 - value;
      return Buffer.from([0x39, arg >> 8, arg & 0xff]);
    }
    throw new Error('test encoder int range');
  }
  if (typeof value === 'string') {
    const body = Buffer.from(value, 'utf8');
    return Buffer.concat([cborHead(3, body.length), body]);
  }
  if (Buffer.isBuffer(value)) return Buffer.concat([cborHead(2, value.length), value]);
  if (value instanceof Map) {
    const parts = [cborHead(5, value.size)];
    for (const [k, v] of value) parts.push(cborEncode(k), cborEncode(v));
    return Buffer.concat(parts);
  }
  throw new Error('test encoder type');
}
function cborHead(major: number, arg: number): Buffer {
  if (arg < 24) return Buffer.from([(major << 5) | arg]);
  if (arg < 256) return Buffer.from([(major << 5) | 24, arg]);
  return Buffer.from([(major << 5) | 25, arg >> 8, arg & 0xff]);
}

const clientData = (type: string, challenge = CHALLENGE, origin = ORIGIN) =>
  Buffer.from(JSON.stringify({ type, challenge, origin, crossOrigin: false }), 'utf8');

function authData(opts: {
  rpId?: string; flags?: number; signCount?: number;
  credentialId?: Buffer; coseKey?: Buffer;
} = {}): Buffer {
  const rpHash = createHash('sha256').update(opts.rpId ?? CONFIG.rpId, 'utf8').digest();
  const flags = Buffer.from([opts.flags ?? 0x45]); // UP | UV | AT
  const count = Buffer.alloc(4);
  count.writeUInt32BE(opts.signCount ?? 0);
  const parts = [rpHash, flags, count];
  if (opts.credentialId && opts.coseKey) {
    const len = Buffer.alloc(2);
    len.writeUInt16BE(opts.credentialId.length);
    parts.push(Buffer.alloc(16), len, opts.credentialId, opts.coseKey);
  }
  return Buffer.concat(parts);
}

function es256Vector() {
  const { publicKey, privateKey } = generateKeyPairSync('ec', { namedCurve: 'P-256' });
  const jwk = publicKey.export({ format: 'jwk' }) as { x: string; y: string };
  const cose = cborEncode(new Map<number, unknown>([
    [1, 2], [3, -7], [-1, 1],
    [-2, Buffer.from(jwk.x, 'base64url')],
    [-3, Buffer.from(jwk.y, 'base64url')]
  ]));
  return { publicKey, privateKey, cose, credentialId: Buffer.from('test-credential-id-es256') };
}

function signAssertion(privateKey: KeyObject, data: Buffer, cdj: Buffer, alg: 'ec' | 'rsa') {
  const signed = Buffer.concat([data, createHash('sha256').update(cdj).digest()]);
  return alg === 'ec'
    ? cryptoSign('sha256', signed, { key: privateKey, dsaEncoding: 'der' })
    : cryptoSign('sha256', signed, privateKey);
}

test('verifyRegistration: ES256 attestation-none vector registers', () => {
  const v = es256Vector();
  const attestationObject = cborEncode(new Map<string, unknown>([
    ['fmt', 'none'],
    ['attStmt', new Map()],
    ['authData', authData({ credentialId: v.credentialId, coseKey: v.cose, signCount: 3 })]
  ]));
  const result = verifyRegistration({
    attestationObject, clientDataJSON: clientData('webauthn.create'),
    expectedChallenge: CHALLENGE, config: CONFIG
  });
  assert.equal(result.ok, true);
  if (result.ok) {
    assert.equal(result.credentialId, b64urlEncode(v.credentialId));
    assert.equal(result.publicKey, b64urlEncode(v.cose));
    assert.equal(result.signCount, 3);
    assert.equal(result.alg, -7);
  }
});

test('verifyRegistration: rejects wrong challenge, origin, rp, fmt, type', () => {
  const v = es256Vector();
  const mk = (fmt: string, data: Buffer) => cborEncode(new Map<string, unknown>([
    ['fmt', fmt], ['attStmt', new Map()], ['authData', data]
  ]));
  const good = authData({ credentialId: v.credentialId, coseKey: v.cose });
  const base = { expectedChallenge: CHALLENGE, config: CONFIG };
  assert.equal(verifyRegistration({
    ...base, attestationObject: mk('none', good),
    clientDataJSON: clientData('webauthn.create', b64urlEncode(Buffer.alloc(32, 9)))
  }).ok, false);
  assert.equal(verifyRegistration({
    ...base, attestationObject: mk('none', good),
    clientDataJSON: clientData('webauthn.create', CHALLENGE, 'https://evil.example.com')
  }).ok, false);
  assert.equal(verifyRegistration({
    ...base, attestationObject: mk('none', authData({
      rpId: 'evil.example.com', credentialId: v.credentialId, coseKey: v.cose
    })),
    clientDataJSON: clientData('webauthn.create')
  }).ok, false);
  assert.equal(verifyRegistration({
    ...base, attestationObject: mk('packed', good),
    clientDataJSON: clientData('webauthn.create')
  }).ok, false);
  assert.equal(verifyRegistration({
    ...base, attestationObject: mk('none', good),
    clientDataJSON: clientData('webauthn.get')
  }).ok, false);
});

test('verifyAssertion: ES256 vector verifies and advances sign count', () => {
  const v = es256Vector();
  const data = authData({ flags: 0x05, signCount: 4 }); // UP | UV, no AT
  const cdj = clientData('webauthn.get');
  const result = verifyAssertion({
    storedPublicKey: b64urlEncode(v.cose), storedSignCount: 3,
    authenticatorData: data, clientDataJSON: cdj,
    signature: signAssertion(v.privateKey, data, cdj, 'ec'),
    expectedChallenge: CHALLENGE, config: CONFIG
  });
  assert.deepEqual(result, { ok: true, newSignCount: 4, userVerified: true });
});

test('verifyAssertion: tampered signature / wrong key / wrong origin fail', () => {
  const v = es256Vector();
  const other = es256Vector();
  const data = authData({ flags: 0x05, signCount: 4 });
  const cdj = clientData('webauthn.get');
  const base = {
    storedPublicKey: b64urlEncode(v.cose), storedSignCount: 3,
    authenticatorData: data, clientDataJSON: cdj,
    expectedChallenge: CHALLENGE, config: CONFIG
  };
  const goodSig = signAssertion(v.privateKey, data, cdj, 'ec');
  const tampered = Buffer.from(goodSig);
  tampered[tampered.length - 1] ^= 0xff;
  assert.equal(verifyAssertion({ ...base, signature: tampered }).ok, false);
  assert.equal(verifyAssertion({
    ...base, signature: signAssertion(other.privateKey, data, cdj, 'ec')
  }).ok, false);
  const evilCdj = clientData('webauthn.get', CHALLENGE, 'https://evil.example.com');
  assert.equal(verifyAssertion({
    ...base, clientDataJSON: evilCdj,
    signature: signAssertion(v.privateKey, data, evilCdj, 'ec')
  }).ok, false);
  // User-presence flag missing.
  const noUp = authData({ flags: 0x04, signCount: 4 });
  assert.equal(verifyAssertion({
    ...base, authenticatorData: noUp,
    signature: signAssertion(v.privateKey, noUp, cdj, 'ec')
  }).ok, false);
});

test('verifyAssertion: RS256 vector verifies', () => {
  const { publicKey, privateKey } = generateKeyPairSync('rsa', { modulusLength: 2048 });
  const jwk = publicKey.export({ format: 'jwk' }) as { n: string; e: string };
  const cose = cborEncode(new Map<number, unknown>([
    [1, 3], [3, -257],
    [-1, Buffer.from(jwk.n, 'base64url')],
    [-2, Buffer.from(jwk.e, 'base64url')]
  ]));
  const data = authData({ flags: 0x01, signCount: 1 });
  const cdj = clientData('webauthn.get');
  const result = verifyAssertion({
    storedPublicKey: b64urlEncode(cose), storedSignCount: 0,
    authenticatorData: data, clientDataJSON: cdj,
    signature: signAssertion(privateKey, data, cdj, 'rsa'),
    expectedChallenge: CHALLENGE, config: CONFIG
  });
  assert.equal(result.ok, true);
});

test('sign count: zero-zero ok, increase ok, regression/equal rejected', () => {
  assert.deepEqual(checkSignCount(0, 0), { ok: true, newSignCount: 0 });
  assert.deepEqual(checkSignCount(0, 5), { ok: true, newSignCount: 5 });
  assert.deepEqual(checkSignCount(5, 6), { ok: true, newSignCount: 6 });
  assert.equal(checkSignCount(5, 5).ok, false);
  assert.equal(checkSignCount(5, 4).ok, false);
  assert.equal(checkSignCount(5, 0).ok, false);
  // And through verifyAssertion, flagged as regression.
  const v = es256Vector();
  const data = authData({ flags: 0x05, signCount: 3 });
  const cdj = clientData('webauthn.get');
  const result = verifyAssertion({
    storedPublicKey: b64urlEncode(v.cose), storedSignCount: 3,
    authenticatorData: data, clientDataJSON: cdj,
    signature: signAssertion(v.privateKey, data, cdj, 'ec'),
    expectedChallenge: CHALLENGE, config: CONFIG
  });
  assert.equal(result.ok, false);
  if (!result.ok) assert.equal(result.signCountRegression, true);
});

test('CBOR decoder rejects indefinite lengths and truncation', () => {
  assert.throws(() => decodeCbor(Buffer.from([0x5f, 0xff])));
  assert.throws(() => decodeCbor(Buffer.from([0x42, 0x01])));
  assert.throws(() => decodeCbor(Buffer.from([0xf6, 0x00]).subarray(0, 0)));
});

test('user handle round-trips the account UUID', () => {
  const id = '3f8a2c1e-7b4d-4e6f-9c1a-2b3d4e5f6a7b';
  assert.equal(userIdFromHandle(userHandleFor(id)), id);
  assert.equal(userIdFromHandle('not-a-handle'), null);
});

// --- contract fixtures --------------------------------------------------------------

test('contracts/idempotency-dose.json matches dose schemas', () => {
  const f = fixture('idempotency-dose.json');
  assert.equal(doseCreateSchema.safeParse(f.request).success, true);
  assert.equal(doseCreateResponseSchema.safeParse(f.created).success, true);
  assert.equal(doseCreateResponseSchema.safeParse(f.duplicate).success, true);
  assert.equal(f.created.dose.id, f.duplicate.dose.id);
  assert.equal(f.created.deduped, false);
  assert.equal(f.duplicate.deduped, true);
});

test('contracts/passkey-options.json matches passkey schemas', () => {
  const f = fixture('passkey-options.json');
  assert.equal(passkeyRegisterOptionsSchema.safeParse(f.registerOptions).success, true);
  assert.equal(passkeyAuthOptionsSchema.safeParse(f.authOptions).success, true);
  assert.equal(passkeysUnavailableSchema.safeParse(f.unavailable).success, true);
  assert.equal(
    userIdFromHandle(f.registerOptions.publicKey.user.id),
    '3f8a2c1e-7b4d-4e6f-9c1a-2b3d4e5f6a7b');
});

test('contracts/session-list.json matches session/passkey list schemas', () => {
  const f = fixture('session-list.json');
  assert.equal(sessionListSchema.safeParse(f).success, true);
  assert.equal(passkeyListSchema.safeParse(f.passkeyList).success, true);
  assert.equal(revokeOthersResponseSchema.safeParse(f.revokeOthers).success, true);
  assert.equal(f.sessions[0].kind, 'token-generation');
});
