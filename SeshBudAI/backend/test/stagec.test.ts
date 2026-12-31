// SeshBudAI 2.9.0 Stage C backend tests: email-verification token /
// throttle logic, dependency-free PDF text extraction (generated
// fixture PDFs, FlateDecode + uncompressed + image-only), COA parse
// over extracted PDF text, terpene fingerprint + menu ranking, and
// the contracts/email-verification.json, coa-pdf.json, and
// menu-ranking.json golden fixtures parsed by the exact zod schemas.
import assert from 'node:assert/strict';
import test from 'node:test';
import { readFileSync } from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { deflateSync } from 'node:zlib';
import {
  coaPdfNoTextSchema, coaPdfOkSchema, coaResponseSchema,
  emailVerificationConfirmInvalidSchema, emailVerificationConfirmOkSchema,
  emailVerificationConfirmSchema, emailVerificationRequestOkSchema,
  emailVerificationStatusSchema, emailVerificationThrottledSchema,
  emailVerificationUnavailableSchema, menuRankingSchema, sessionUserSchema
} from '../src/contracts.js';
import {
  decideVerificationResend, decideVerificationToken, emailVerificationLink,
  generateVerificationToken, hashVerificationToken, isEmailVerified,
  isVerificationTokenUsable, verificationMailerConfigured,
  verificationTokenMatches, EMAIL_VERIFICATION_COOLDOWN_MS,
  EMAIL_VERIFICATION_DAILY_CAP, EMAIL_VERIFICATION_TTL_MS
} from '../src/emailVerification.js';
import {
  decodePdfBytes, extractContentStreamText, extractPdfText, isPdfBytes
} from '../src/pdfText.js';
import { parseCoaText } from '../src/coa.js';
import {
  buildFingerprint, fingerprintLabel, normalizeTerpene, rankMenu,
  terpeneSimilarity
} from '../src/fingerprint.js';

const contractsDir = path.join(
  path.dirname(fileURLToPath(import.meta.url)), '..', '..', 'contracts');
const fixture = (name: string) =>
  JSON.parse(readFileSync(path.join(contractsDir, name), 'utf8'));

const NOW = Date.parse('2026-12-31T15:00:00.000Z');

// --- email verification tokens --------------------------------------------------

test('generateVerificationToken: 32-byte token, hash-only storage, 24h expiry', () => {
  const { token, tokenHash, expiresAt } = generateVerificationToken(NOW);
  assert.equal(Buffer.from(token, 'base64url').length, 32);
  assert.equal(tokenHash, hashVerificationToken(token));
  assert.match(tokenHash, /^[0-9a-f]{64}$/);
  assert.notEqual(tokenHash, token);
  assert.equal(expiresAt.getTime() - NOW, EMAIL_VERIFICATION_TTL_MS);
  assert.equal(EMAIL_VERIFICATION_TTL_MS, 24 * 60 * 60_000);
  assert.notEqual(generateVerificationToken(NOW).token, token);
});

test('verificationTokenMatches: exact token only, junk never matches', () => {
  const { token, tokenHash } = generateVerificationToken(NOW);
  assert.equal(verificationTokenMatches(token, tokenHash), true);
  assert.equal(verificationTokenMatches(token + 'x', tokenHash), false);
  assert.equal(verificationTokenMatches('', tokenHash), false);
  assert.equal(verificationTokenMatches(null, tokenHash), false);
  assert.equal(verificationTokenMatches(token, 'not-a-hash'), false);
  assert.equal(verificationTokenMatches(token, null), false);
});

test('decideVerificationToken: ok / used / expired / invalid are distinct', () => {
  const { token, tokenHash, expiresAt } = generateVerificationToken(NOW);
  const row = { token_hash: tokenHash, expires_at: expiresAt, used_at: null };
  assert.deepEqual(decideVerificationToken(row, token, NOW), { ok: true });
  assert.deepEqual(
    decideVerificationToken({ ...row, used_at: new Date(NOW) }, token, NOW),
    { ok: false, reason: 'used' }); // single-use
  assert.deepEqual(
    decideVerificationToken(row, token, expiresAt.getTime()),
    { ok: false, reason: 'expired' }); // expiry is a hard wall
  assert.deepEqual(
    decideVerificationToken(row, 'wrong-token-wrong-token-wrong', NOW),
    { ok: false, reason: 'invalid' });
  assert.deepEqual(decideVerificationToken(null, token, NOW),
    { ok: false, reason: 'invalid' });
  assert.equal(isVerificationTokenUsable(row, NOW), true);
  assert.equal(isVerificationTokenUsable(
    { expires_at: 'not-a-date', used_at: null }, NOW), false);
});

test('decideVerificationResend: send, cooldown, daily cap, already, unavailable', () => {
  const base = { alreadyVerified: false, mailerAvailable: true, nowMs: NOW };
  assert.deepEqual(
    decideVerificationResend({ ...base, recentIssueTimesMs: [] }),
    { action: 'send' });
  // Cooldown: last send 10s ago -> wait out the rest of 60s.
  const cooldown = decideVerificationResend({
    ...base, recentIssueTimesMs: [NOW - 10_000]
  });
  assert.equal(cooldown.action, 'cooldown');
  assert.equal(cooldown.action === 'cooldown' && cooldown.retryAfterSeconds,
    (EMAIL_VERIFICATION_COOLDOWN_MS - 10_000) / 1000);
  // Exactly at the cooldown boundary sends again.
  assert.deepEqual(decideVerificationResend({
    ...base, recentIssueTimesMs: [NOW - EMAIL_VERIFICATION_COOLDOWN_MS]
  }), { action: 'send' });
  // Daily cap: cap-many sends inside 24h, even with cooldown satisfied.
  const capTimes = Array.from(
    { length: EMAIL_VERIFICATION_DAILY_CAP },
    (_, i) => NOW - (i + 1) * 60 * 60_000);
  const cap = decideVerificationResend({ ...base, recentIssueTimesMs: capTimes });
  assert.equal(cap.action, 'cap');
  assert.ok(cap.action === 'cap' && cap.retryAfterSeconds > 0);
  // Sends older than the window do not count toward the cap.
  assert.deepEqual(decideVerificationResend({
    ...base,
    recentIssueTimesMs: capTimes.map(t => t - 24 * 60 * 60_000)
  }), { action: 'send' });
  // Already verified is reported even with no mailer; a missing
  // mailer is reported before throttle state (real blocker first).
  assert.deepEqual(decideVerificationResend({
    alreadyVerified: true, mailerAvailable: false,
    recentIssueTimesMs: [NOW], nowMs: NOW
  }), { action: 'already_verified' });
  assert.deepEqual(decideVerificationResend({
    alreadyVerified: false, mailerAvailable: false,
    recentIssueTimesMs: [NOW], nowMs: NOW
  }), { action: 'unavailable' });
});

test('verification mailer/link/status helpers mirror the reset pattern', () => {
  assert.equal(verificationMailerConfigured({}), false);
  assert.equal(verificationMailerConfigured({ RESEND_API_KEY: 'k' }), false);
  assert.equal(verificationMailerConfigured(
    { RESEND_API_KEY: 'k', MAIL_FROM: 'bud@example.com' }), true);
  assert.equal(
    emailVerificationLink({}, 'tok en'),
    'https://seshbud-web.vercel.app/?verify=tok%20en');
  assert.equal(
    emailVerificationLink(
      { PASSWORD_RESET_URL_BASE: 'https://example.test/' }, 'abc'),
    'https://example.test/?verify=abc');
  assert.equal(
    emailVerificationLink({
      EMAIL_VERIFICATION_URL_BASE: 'https://verify.example.test',
      PASSWORD_RESET_URL_BASE: 'https://example.test'
    }, 'abc'),
    'https://verify.example.test/?verify=abc');
  assert.equal(isEmailVerified(null), false);
  assert.equal(isEmailVerified(undefined), false);
  assert.equal(isEmailVerified('2026-12-31T00:00:00.000Z'), true);
  assert.equal(isEmailVerified(new Date(NOW)), true);
  assert.equal(isEmailVerified('junk'), false);
});

// --- PDF text extraction --------------------------------------------------------

/** Assemble a minimal PDF around raw stream objects (no xref needed). */
function buildPdf(streams: Array<{ dict: string; data: Buffer }>): Buffer {
  const parts: Buffer[] = [Buffer.from('%PDF-1.4\n', 'latin1')];
  streams.forEach((stream, i) => {
    parts.push(Buffer.from(
      `${i + 1} 0 obj\n<< ${stream.dict} /Length ${stream.data.length} >>\nstream\n`,
      'latin1'));
    parts.push(stream.data);
    parts.push(Buffer.from('\nendstream\nendobj\n', 'latin1'));
  });
  parts.push(Buffer.from('%%EOF\n', 'latin1'));
  return Buffer.concat(parts);
}

const COA_LINES = [
  'Certificate of Analysis',
  'Strain: Gelato',
  'Total THC: 24.5%',
  'Total CBD: 0.1%',
  'Terpenes: myrcene, limonene',
  'Batch: GLT-2026-0114',
  'Tested by: Example Analytical Labs',
  'Test Date: 2026-12-20'
];
const coaContentStream = 'BT /F1 12 Tf 72 720 Td\n'
  + COA_LINES.map(line => `(${line}) Tj 0 -14 Td`).join('\n')
  + '\nET';

test('isPdfBytes: magic header near the start, nothing else', () => {
  assert.equal(isPdfBytes(Buffer.from('%PDF-1.7\n...')), true);
  assert.equal(isPdfBytes(Buffer.from('junk\n%PDF-1.4\n')), true);
  assert.equal(isPdfBytes(Buffer.from('<html>not a pdf</html>')), false);
  assert.equal(isPdfBytes(Buffer.alloc(0)), false);
});

test('extractPdfText: FlateDecode COA stream reads every line', () => {
  const pdf = buildPdf([{
    dict: '/Filter /FlateDecode',
    data: deflateSync(Buffer.from(coaContentStream, 'latin1'))
  }]);
  const out = extractPdfText(pdf);
  assert.equal(out.hasText, true);
  assert.equal(out.streamsDecoded, 1);
  assert.equal(out.streamsSkipped, 0);
  for (const line of COA_LINES) assert.ok(out.text.includes(line), line);
  // The extracted text feeds the existing conservative COA parser.
  const extraction = parseCoaText(out.text);
  assert.equal(extraction.strain, 'Gelato');
  assert.equal(extraction.thcPercent, 24.5);
  assert.equal(extraction.cbdPercent, 0.1);
  assert.deepEqual(extraction.terpenes, ['myrcene', 'limonene']);
  assert.equal(extraction.batch, 'GLT-2026-0114');
  assert.equal(extraction.testDate, '2026-12-20');
});

test('extractPdfText: uncompressed stream, TJ spacing, hex + escaped strings', () => {
  const content = [
    'BT /F1 12 Tf',
    '[(Total) -300 (THC:) -300 (24.5%)] TJ', // TJ gaps become spaces
    '0 -14 Td',
    '<53747261696E3A2047656C61746F> Tj',     // hex: "Strain: Gelato"
    '0 -14 Td',
    '(Batch \\(lot\\) GLT-2026) Tj',          // escaped parens survive
    'ET'
  ].join('\n');
  const pdf = buildPdf([{ dict: '', data: Buffer.from(content, 'latin1') }]);
  const out = extractPdfText(pdf);
  assert.equal(out.hasText, true);
  assert.ok(out.text.includes('Total THC: 24.5%'), out.text);
  assert.ok(out.text.includes('Strain: Gelato'), out.text);
  assert.ok(out.text.includes('Batch (lot) GLT-2026'), out.text);
});

test('extractPdfText: image-only / scanned PDF yields no text, never a guess', () => {
  const pdf = buildPdf([
    { dict: '/Type /XObject /Subtype /Image /Filter /DCTDecode /Width 800 /Height 1000',
      data: Buffer.from([0xff, 0xd8, 0xff, 0xe0, 1, 2, 3, 4]) },
    { dict: '/Filter /FlateDecode',
      data: deflateSync(Buffer.from('q 612 0 0 792 0 0 cm /Im1 Do Q', 'latin1')) }
  ]);
  const out = extractPdfText(pdf);
  assert.equal(out.hasText, false);
  assert.equal(out.text, '');
  assert.equal(out.streamsSkipped, 1); // the image stream
  assert.equal(out.streamsDecoded, 1); // the drawing stream (no text ops)
});

test('extractPdfText: corrupt flate + object streams are skipped, not fatal', () => {
  const pdf = buildPdf([
    { dict: '/Type /ObjStm /Filter /FlateDecode /N 3 /First 20',
      data: deflateSync(Buffer.from('4 0 5 10 (Hidden) Tj', 'latin1')) },
    { dict: '/Filter /FlateDecode', data: Buffer.from('not zlib at all') },
    { dict: '/Filter /FlateDecode',
      data: deflateSync(Buffer.from('BT (Visible) Tj ET', 'latin1')) }
  ]);
  const out = extractPdfText(pdf);
  assert.equal(out.text, 'Visible');
  assert.equal(out.streamsSkipped, 2);
  assert.equal(extractPdfText(Buffer.from('not a pdf')).hasText, false);
});

test('decodePdfBytes / content tokenizer: UTF-16BE, octal escapes, WinAnsi', () => {
  assert.equal(decodePdfBytes([0xfe, 0xff, 0x00, 0x47, 0x00, 0x65]), 'Ge');
  const out = extractContentStreamText(Buffer.from(
    'BT (A\\050B\\051 \\227 dash) Tj ET', 'latin1'));
  assert.equal(out.trim(), 'A(B) — dash'); // ET adds a trailing break
});

// --- terpene fingerprint + menu ranking ------------------------------------------

const RATED = [
  { strain: 'Gelato', rating: 5, terpenes: ['caryophyllene', 'limonene'] },
  { strain: 'Blue Dream', rating: 4, terpenes: ['myrcene', 'limonene'] },
  { strain: 'Wedding Cake', rating: 5, terpenes: ['caryophyllene', 'myrcene'] },
  { strain: 'Sour Diesel', rating: 2, terpenes: ['terpinolene', 'pinene'] },
  { strain: 'House Blend', rating: 4, terpenes: [] }
];

test('buildFingerprint: rating-weighted signs, sample honesty, normalization', () => {
  const fp = buildFingerprint(RATED);
  assert.equal(fp.sampleSize, 4);   // only strains with terpene data
  assert.equal(fp.totalRated, 5);
  assert.equal(fp.confidence, 'moderate');
  assert.match(fp.label, /Anecdotal — based on 4 rated strains/);
  assert.ok(fp.weights.caryophyllene > fp.weights.limonene);
  assert.ok(fp.weights.pinene < 0); // tied to a 2-star rating
  const norm = Math.sqrt(
    Object.values(fp.weights).reduce((sum, w) => sum + w * w, 0));
  assert.ok(Math.abs(norm - 1) < 0.01, `norm ${norm}`);
  assert.equal(fp.topTerpenes[0].name, 'caryophyllene');
  assert.ok(fp.avoidTerpenes.some(t => t.name === 'pinene'));
  // 3-star is neutral; junk ratings are ignored, not counted.
  const neutral = buildFingerprint([
    { rating: 3, terpenes: ['myrcene'] },
    { rating: 9, terpenes: ['limonene'] }
  ]);
  assert.deepEqual(neutral.weights, {});
  assert.equal(neutral.sampleSize, 1);
  assert.equal(neutral.totalRated, 1);
  assert.match(fingerprintLabel(0), /No rated strains/);
  assert.match(fingerprintLabel(1), /based on 1 rated strain /);
});

test('normalizeTerpene folds alpha/beta and Greek prefixes', () => {
  assert.equal(normalizeTerpene('Alpha-Pinene'), 'pinene');
  assert.equal(normalizeTerpene('β-caryophyllene'), 'caryophyllene');
  assert.equal(normalizeTerpene('  Myrcene '), 'myrcene');
  assert.equal(normalizeTerpene(''), null);
  assert.equal(normalizeTerpene(42), null);
});

test('terpeneSimilarity: cosine, and null (not zero) when unknown', () => {
  const fp = buildFingerprint(RATED);
  const good = terpeneSimilarity(fp, ['caryophyllene', 'limonene']);
  assert.ok(good.similarity !== null && good.similarity > 0.8);
  assert.deepEqual(good.matchedTerpenes, ['caryophyllene', 'limonene']);
  const bad = terpeneSimilarity(fp, ['terpinolene', 'pinene']);
  assert.ok(bad.similarity !== null && bad.similarity < 0);
  assert.deepEqual(bad.cautionTerpenes, ['terpinolene', 'pinene']);
  assert.equal(terpeneSimilarity(fp, []).similarity, null);
  assert.equal(terpeneSimilarity(fp, null).similarity, null);
  assert.equal(terpeneSimilarity(buildFingerprint([]), ['myrcene']).similarity, null);
});

test('rankMenu: match dominates, price nudges, unknown match never wins', () => {
  const fp = buildFingerprint(RATED);
  const { items } = rankMenu([
    { id: 'gelato', name: 'Gelato', terpenes: ['caryophyllene', 'limonene'], pricePerGram: 12 },
    { id: 'sherbet', name: 'Sunset Sherbet', terpenes: ['limonene', 'myrcene'], pricePerGram: 9 },
    { id: 'pineapple', name: 'Pineapple Express', terpenes: ['terpinolene', 'pinene'], pricePerGram: 7 },
    { id: 'mystery', name: 'Mystery Mix', terpenes: [], pricePerGram: 6 }
  ], fp);
  assert.deepEqual(items.map(i => i.id),
    ['sherbet', 'gelato', 'pineapple', 'mystery']);
  const mystery = items[items.length - 1];
  assert.equal(mystery.score, null);       // cheapest, still last
  assert.equal(mystery.matchScore, null);  // unknown, not zero
  assert.equal(mystery.valueScore, 100);
  assert.match(mystery.explain.join(' '), /match is unknown/);
  const gelato = items.find(i => i.id === 'gelato')!;
  assert.match(gelato.explain.join(' '), /Shares caryophyllene and limonene/);
  assert.match(gelato.explain.join(' '), /above this menu's median/);
  const pineapple = items.find(i => i.id === 'pineapple')!;
  assert.match(pineapple.explain.join(' '), /rated lower/);
  for (const item of items) {
    assert.equal(item.label, fp.label);
    // No medical/effect claims in explain copy, ever.
    assert.doesNotMatch(item.explain.join(' '),
      /\b(pain|anxiety|insomnia|sleep|treat|heal|relief|medical|relaxing|sedating|energizing)\b/i);
  }
  // Price can also arrive as price + grams; no price = no value score.
  const derived = rankMenu([
    { name: 'Derived', terpenes: ['myrcene'], price: 35, grams: 3.5 },
    { name: 'Priceless', terpenes: ['myrcene'] }
  ], fp).items;
  assert.equal(derived.find(i => i.name === 'Derived')?.pricePerGram, 10);
  const priceless = derived.find(i => i.name === 'Priceless')!;
  assert.equal(priceless.valueScore, null);
  assert.equal(priceless.score, priceless.matchScore);
});

// --- contracts fixtures ------------------------------------------------------------

test('contracts: email-verification fixture parses every shape', () => {
  const f = fixture('email-verification.json');
  emailVerificationRequestOkSchema.parse(f.requestOk);
  emailVerificationRequestOkSchema.parse(f.alreadyVerified);
  emailVerificationUnavailableSchema.parse(f.unavailable);
  emailVerificationThrottledSchema.parse(f.throttled);
  emailVerificationConfirmOkSchema.parse(f.confirmOk);
  emailVerificationConfirmInvalidSchema.parse(f.confirmInvalid);
  emailVerificationStatusSchema.parse(f.status);
  sessionUserSchema.parse(f.sessionUser);
  assert.equal(emailVerificationConfirmSchema.safeParse(
    { token: 'x'.repeat(43) }).success, true);
  assert.equal(emailVerificationConfirmSchema.safeParse(
    { token: 'short' }).success, false);
});

test('contracts: coa-pdf fixture parses pdf-ok and pdf-no-text shapes', () => {
  const f = fixture('coa-pdf.json');
  coaPdfOkSchema.parse(f.pdfOk);
  coaPdfNoTextSchema.parse(f.pdfNoText);
  // Both also parse as the general COA envelope old clients read.
  coaResponseSchema.parse(f.pdfOk);
  coaResponseSchema.parse(f.pdfNoText);
  assert.equal(f.pdfNoText.code, 'coa_pdf_no_text');
  assert.equal(f.pdfNoText.manualEntry, true);
  assert.equal(f.pdfNoText.extractedText, '');
});

test('contracts: menu-ranking fixture parses and matches module semantics', () => {
  const f = fixture('menu-ranking.json');
  menuRankingSchema.parse(f);
  assert.match(f.fingerprint.label, /Anecdotal/);
  const scores = f.items.map((i: any) => i.score);
  const scored = scores.filter((s: number | null) => s !== null);
  assert.deepEqual(scored, [...scored].sort((a, b) => b - a)); // ranked
  assert.equal(scores[scores.length - 1], null); // unknown match last
  for (const item of f.items) {
    assert.ok(item.explain.length >= 1);
    assert.equal(item.label, f.fingerprint.label);
  }
  // The fixture is exactly what the module produces for its inputs,
  // so Android/web mirrors can diff against it.
  const reproduced = rankMenu([
    { id: 'menu-gelato', name: 'Gelato', terpenes: ['caryophyllene', 'limonene'], pricePerGram: 12 },
    { id: 'menu-sherbet', name: 'Sunset Sherbet', terpenes: ['limonene', 'myrcene'], pricePerGram: 9 },
    { id: 'menu-wedding', name: 'Wedding Cake', terpenes: ['caryophyllene', 'myrcene'], pricePerGram: 15 },
    { id: 'menu-pineapple', name: 'Pineapple Express', terpenes: ['terpinolene', 'pinene'], pricePerGram: 7 },
    { id: 'menu-mystery', name: 'Mystery Mix', terpenes: [], pricePerGram: 6 }
  ], buildFingerprint(RATED));
  assert.deepEqual(JSON.parse(JSON.stringify(reproduced)), f);
});
