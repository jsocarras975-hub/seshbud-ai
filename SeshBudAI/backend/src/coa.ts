// COA (certificate of analysis) fetch + parse (2.6.0 Wave 3).
//
// The user pastes a lab COA URL (often from a QR code on the package);
// the server fetches the page and extracts potency fields so the client
// can prefill the stash/journal form. Anything unreadable degrades to
// manualEntry:true with a plain message — this module never throws a
// provider error up to the route and never guesses a value: fields that
// are not plainly present in the page text come back null.
//
// SSRF posture (the URL is user-supplied, so it is hostile input):
//   - https only, no credentials in the URL, port 443 only
//   - hostname must not be localhost / *.local / *.localhost
//   - DNS: every A/AAAA answer is checked; any private, loopback,
//     link-local or reserved address rejects the whole fetch
//   - redirects are followed manually (max 3) and every hop is
//     revalidated + re-resolved the same way
//   - 5s total deadline across all hops, 512 KB response cap,
//     HTML/text/JSON content types, plus PDFs (2.9.0: by
//     application/pdf content type or %PDF magic bytes; text is
//     extracted server-side by pdfText.ts, scanned/image-only PDFs
//     degrade to code 'coa_pdf_no_text' + manual entry)
// Residual risk (accepted, documented): DNS is resolved for the check
// and again by fetch() for the connection, so a TTL-0 rebinding record
// could theoretically answer public-then-private (TOCTOU). Pinning the
// connection to the checked address would need a custom dispatcher;
// the checks above still block the straightforward internal targets.
import { lookup } from 'node:dns/promises';
import { isIP } from 'node:net';
import type { CoaExtraction } from './contracts.js';
import { extractPdfText, isPdfBytes } from './pdfText.js';

export const EMPTY_COA: CoaExtraction = {
  strain: null, thcPercent: null, cbdPercent: null, terpenes: [],
  batch: null, labName: null, testDate: null, confidence: null
};

const MAX_REDIRECTS = 3;
const TOTAL_TIMEOUT_MS = 5_000;
const MAX_BYTES = 512 * 1024;
const ALLOWED_CONTENT_TYPES = new Set([
  'text/html', 'application/xhtml+xml', 'text/plain',
  'application/json', 'text/json', 'application/pdf',
  // Some lab servers hand PDFs out as octet-stream; the %PDF magic
  // check below decides, and non-PDF octet-stream still degrades.
  'application/octet-stream'
]);
/** Cap on extractedText echoed in the response (parse uses full text). */
export const COA_EXTRACTED_TEXT_MAX = 20_000;

// --- IP classification -------------------------------------------------------

function ipv4ToInt(ip: string): number | null {
  const parts = ip.split('.');
  if (parts.length !== 4) return null;
  let n = 0;
  for (const p of parts) {
    if (!/^\d{1,3}$/.test(p)) return null;
    const v = Number(p);
    if (v > 255) return null;
    n = n * 256 + v;
  }
  return n >>> 0;
}

function ipv4In(ip: number, base: string, prefix: number): boolean {
  const b = ipv4ToInt(base);
  if (b === null) return false;
  const mask = prefix === 0 ? 0 : (0xffffffff << (32 - prefix)) >>> 0;
  return (ip & mask) === (b & mask);
}

const PRIVATE_IPV4: Array<[string, number]> = [
  ['0.0.0.0', 8],        // "this network" / unspecified
  ['10.0.0.0', 8],       // RFC1918
  ['100.64.0.0', 10],    // CGNAT shared address space
  ['127.0.0.0', 8],      // loopback
  ['169.254.0.0', 16],   // link-local (cloud metadata lives here)
  ['172.16.0.0', 12],    // RFC1918
  ['192.0.0.0', 24],     // IETF special registry
  ['192.0.2.0', 24],     // TEST-NET-1 (documentation)
  ['192.88.99.0', 24],   // 6to4 relay anycast (deprecated)
  ['192.168.0.0', 16],   // RFC1918
  ['198.18.0.0', 15],    // benchmarking
  ['198.51.100.0', 24],  // TEST-NET-2
  ['203.0.113.0', 24],   // TEST-NET-3
  ['224.0.0.0', 4],      // multicast
  ['240.0.0.0', 4]       // reserved (includes 255.255.255.255)
];

/** Expand an IPv6 literal to eight 16-bit groups, or null if invalid. */
function ipv6Groups(ip: string): number[] | null {
  let s = ip.toLowerCase();
  // Embedded IPv4 tail (::ffff:1.2.3.4) becomes two groups.
  const v4Tail = s.match(/(\d{1,3}(?:\.\d{1,3}){3})$/);
  if (v4Tail) {
    const n = ipv4ToInt(v4Tail[1]);
    if (n === null) return null;
    s = s.slice(0, s.length - v4Tail[1].length) +
      ((n >>> 16) & 0xffff).toString(16) + ':' + (n & 0xffff).toString(16);
  }
  const halves = s.split('::');
  if (halves.length > 2) return null;
  const parse = (part: string): number[] | null => {
    if (part === '') return [];
    const groups: number[] = [];
    for (const g of part.split(':')) {
      if (!/^[0-9a-f]{1,4}$/.test(g)) return null;
      groups.push(parseInt(g, 16));
    }
    return groups;
  };
  const left = parse(halves[0]);
  if (left === null) return null;
  if (halves.length === 1) return left.length === 8 ? left : null;
  const right = parse(halves[1]);
  if (right === null) return null;
  const missing = 8 - left.length - right.length;
  if (missing < 1) return null;
  return [...left, ...Array(missing).fill(0), ...right];
}

/**
 * True when the address must never be fetched server-side: private,
 * loopback, link-local, multicast, reserved, documentation, or not a
 * parseable IP at all (fail closed).
 */
export function isPrivateIp(ip: string): boolean {
  const kind = isIP(ip);
  if (kind === 4) {
    const n = ipv4ToInt(ip);
    if (n === null) return true;
    return PRIVATE_IPV4.some(([base, prefix]) => ipv4In(n, base, prefix));
  }
  if (kind !== 6) return true;
  const g = ipv6Groups(ip);
  if (!g) return true;
  const [a, b] = g;
  if (g.every(v => v === 0)) return true;                    // :: unspecified
  if (g.slice(0, 7).every(v => v === 0) && g[7] === 1) return true; // ::1
  // IPv4-mapped ::ffff:a.b.c.d — judge by the embedded IPv4.
  if (g.slice(0, 5).every(v => v === 0) && g[5] === 0xffff) {
    const embedded = ((g[6] << 16) | g[7]) >>> 0;
    return PRIVATE_IPV4.some(([base, prefix]) => ipv4In(embedded, base, prefix));
  }
  if ((a & 0xfe00) === 0xfc00) return true;                  // fc00::/7 unique-local
  if ((a & 0xffc0) === 0xfe80) return true;                  // fe80::/10 link-local
  if ((a & 0xff00) === 0xff00) return true;                  // ff00::/8 multicast
  if (a === 0x2001 && b === 0x0db8) return true;             // documentation
  if (a === 0x0100 && b === 0x0000) return true;             // 100::/64 discard-only range (checked broadly, fail closed)
  if (a === 0x0064 && b === 0xff9b) return true;             // 64:ff9b::/96 NAT64 embeds IPv4
  if (a === 0x2001 && (b & 0xfe00) === 0x0000) return true;  // 2001::/23 special registry (Teredo etc.)
  return false;
}

// --- URL validation ------------------------------------------------------------

export type CoaUrlResult =
  | { ok: true; url: URL }
  | { ok: false; error: string };

/**
 * Synchronous shape checks for a user-supplied COA URL. DNS answers are
 * checked separately in fetchCoa (async) via isPrivateIp.
 */
export function validateCoaUrl(raw: unknown): CoaUrlResult {
  if (typeof raw !== 'string' || !raw.trim()) {
    return { ok: false, error: 'Paste the COA link from the package QR code.' };
  }
  if (raw.length > 2048) return { ok: false, error: 'That link is too long to be a COA page.' };
  let url: URL;
  try {
    url = new URL(raw.trim());
  } catch {
    return { ok: false, error: 'That does not look like a valid link.' };
  }
  if (url.protocol !== 'https:') {
    return { ok: false, error: 'COA links must start with https://.' };
  }
  if (url.username || url.password) {
    return { ok: false, error: 'COA links with a username or password are not accepted.' };
  }
  if (url.port && url.port !== '443') {
    return { ok: false, error: 'COA links on non-standard ports are not accepted.' };
  }
  const host = url.hostname.toLowerCase().replace(/\.$/, '');
  if (!host) return { ok: false, error: 'That link has no host name.' };
  if (host === 'localhost' || host.endsWith('.localhost') || host.endsWith('.local')) {
    return { ok: false, error: 'That link points at a local address, not a public COA page.' };
  }
  // IP-literal hosts get the same private/reserved check as DNS answers.
  // (The URL parser already normalizes hex/octal IPv4 spellings.)
  const bareHost = host.startsWith('[') && host.endsWith(']') ? host.slice(1, -1) : host;
  if (isIP(bareHost) && isPrivateIp(bareHost)) {
    return { ok: false, error: 'That link points at a private address, not a public COA page.' };
  }
  return { ok: true, url };
}

// --- Text parsing --------------------------------------------------------------

const KNOWN_TERPENES = [
  'myrcene', 'limonene', 'caryophyllene', 'beta-caryophyllene', 'pinene',
  'alpha-pinene', 'beta-pinene', 'linalool', 'humulene', 'terpinolene',
  'ocimene', 'bisabolol', 'eucalyptol', 'camphene', 'carene', 'geraniol',
  'nerolidol', 'phytol', 'guaiol', 'isopulegol', 'valencene', 'fenchol',
  'borneol', 'camphor', 'menthol', 'terpineol', 'alpha-terpineol',
  'cedrol', 'farnesene', 'sabinene', 'phellandrene', 'cymene'
];

const NUM = '(\\d+(?:\\.\\d+)?)';

function percentNear(text: string, label: string): number | null {
  // Prefer an explicit "Total THC" style label, then the bare label.
  // THCa/CBDa are different analytes and never read as THC/CBD.
  const patterns = [
    new RegExp(`total\\s+${label}(?![a-z])[^0-9%]{0,40}?${NUM}\\s*%`, 'i'),
    new RegExp(`\\b${label}(?![a-z])[^0-9%]{0,40}?${NUM}\\s*%`, 'i'),
    new RegExp(`${NUM}\\s*%\\s*(?:total\\s+)?${label}(?![a-z])`, 'i'),
    // mg/g converts exactly (10 mg/g = 1%); plain mg (per serving etc.)
    // does not, so it is deliberately not converted — never guess.
    new RegExp(`\\b${label}(?![a-z])[^0-9]{0,40}?${NUM}\\s*mg\\s*/\\s*g\\b`, 'i')
  ];
  for (let i = 0; i < patterns.length; i++) {
    const m = text.match(patterns[i]);
    if (!m) continue;
    const value = i === patterns.length - 1 ? Number(m[1]) / 10 : Number(m[1]);
    if (Number.isFinite(value) && value >= 0 && value <= 100) {
      return Math.round(value * 100) / 100;
    }
  }
  return null;
}

function cleanField(value: string | undefined, max: number): string | null {
  if (!value) return null;
  const v = value.replace(/\s+/g, ' ').trim().replace(/[.]+$/, '');
  return v.length >= 2 && v.length <= max ? v : null;
}

function parseDate(text: string): string | null {
  const m = text.match(
    /(?:test(?:ed|ing)?\s*date|date\s*tested|analysis\s*date|report(?:ed)?\s*date|date\s*of\s*analysis)\s*[:\-]?\s*(\d{4}-\d{2}-\d{2}|\d{1,2}\/\d{1,2}\/\d{2,4})/i);
  if (!m) return null;
  let iso: string;
  if (m[1].includes('-')) {
    iso = m[1];
  } else {
    const [mm, dd, yyRaw] = m[1].split('/').map(Number);
    const yy = yyRaw < 100 ? 2000 + yyRaw : yyRaw;
    iso = `${yy}-${String(mm).padStart(2, '0')}-${String(dd).padStart(2, '0')}`;
  }
  const parsed = new Date(iso + 'T00:00:00Z');
  if (Number.isNaN(parsed.getTime()) ||
      parsed.toISOString().slice(0, 10) !== iso) return null;
  return iso;
}

/**
 * Extract COA fields from plain page text. Pure and conservative: a
 * field is only filled when the text states it plainly.
 */
export function parseCoaText(text: string): CoaExtraction {
  const t = String(text ?? '').replace(/\r\n?/g, '\n');
  const thcPercent = percentNear(t, 'thc');
  const cbdPercent = percentNear(t, 'cbd');

  const strain = cleanField(
    t.match(/(?:strain|cultivar|product|sample)(?:\s*name)?\s*[:\-]\s*([^\n,;|]{2,80})/i)?.[1], 80);
  const batchRaw = t.match(
    /(?:batch|lot)(?:\s*(?:id|no\.?|number|#))?\s*[:#]\s*([A-Za-z0-9][A-Za-z0-9._-]{2,40})/i)?.[1];
  const batch = batchRaw && !/^(date|id|number|name)$/i.test(batchRaw) ? batchRaw : null;
  const labName = cleanField(
    t.match(/(?:[Tt]ested\s+by|[Aa]naly[sz]ed\s+by|[Ll]aboratory(?:\s*[Nn]ame)?|[Ll]ab\s*[Nn]ame)\s*[:\-]?\s*([A-Z][^\n,;|]{2,60})/)?.[1], 60);
  const testDate = parseDate(t);

  // Terpenes: only collected when the page actually talks about
  // terpenes, or a name sits next to its own % value — a strain name
  // that happens to contain a terpene word is not evidence.
  const mentionsTerpenes = /terpene/i.test(t);
  const terpenes: string[] = [];
  for (const name of KNOWN_TERPENES) {
    const escaped = name.replace(/-/g, '[- ]');
    const present = mentionsTerpenes
      ? new RegExp(`\\b${escaped}\\b`, 'i').test(t)
      : new RegExp(`\\b${escaped}\\b[^0-9%\\n]{0,20}?\\d+(?:\\.\\d+)?\\s*%`, 'i').test(t);
    if (!present) continue;
    const canonical = name.replace(/^(alpha|beta)-/, '');
    if (!terpenes.includes(canonical)) terpenes.push(canonical);
    if (terpenes.length >= 20) break;
  }

  const found = [strain, thcPercent, cbdPercent, batch, labName, testDate]
    .filter(v => v !== null).length + (terpenes.length ? 1 : 0);
  return {
    strain, thcPercent, cbdPercent, terpenes, batch, labName, testDate,
    confidence: found === 0 ? 0 : Math.round((found / 7) * 100) / 100
  };
}

/** Strip markup to readable text (script/style dropped entirely). */
export function htmlToText(html: string): string {
  return html
    .replace(/<script[\s\S]*?<\/script>/gi, ' ')
    .replace(/<style[\s\S]*?<\/style>/gi, ' ')
    .replace(/<!--[\s\S]*?-->/g, ' ')
    .replace(/<\/(p|div|tr|li|h[1-6]|td|th)>/gi, '\n')
    .replace(/<br\s*\/?>/gi, '\n')
    .replace(/<[^>]+>/g, ' ')
    .replace(/&nbsp;/gi, ' ')
    .replace(/&amp;/gi, '&')
    .replace(/&lt;/gi, '<')
    .replace(/&gt;/gi, '>')
    .replace(/&quot;/gi, '"')
    .replace(/&#39;|&apos;/gi, "'")
    .replace(/[ \t]+/g, ' ');
}

/** Flatten a JSON COA payload to "key: value" lines for parseCoaText. */
export function jsonToText(value: unknown, depth = 0): string {
  if (depth > 6 || value === null || value === undefined) return '';
  if (Array.isArray(value)) return value.map(v => jsonToText(v, depth + 1)).join('\n');
  if (typeof value === 'object') {
    return Object.entries(value as Record<string, unknown>)
      .map(([k, v]) => (v !== null && typeof v === 'object')
        ? `${k}:\n${jsonToText(v, depth + 1)}`
        : `${k}: ${String(v)}`)
      .join('\n');
  }
  return String(value);
}

// --- Fetch ---------------------------------------------------------------------

export type CoaSourceKind = 'pdf' | 'html' | 'text';

export interface CoaFetchOutcome {
  extraction: CoaExtraction;
  sourceUrl: string;
  manualEntry: boolean;
  message?: string;
  /** Text actually read (capped); present once a body was read. */
  extractedText?: string;
  sourceKind?: CoaSourceKind;
  /** Machine-readable failure code, e.g. 'coa_pdf_no_text'. */
  code?: string;
}

const manual = (
  sourceUrl: string,
  message: string,
  extra: Partial<CoaFetchOutcome> = {}
): CoaFetchOutcome => ({
  extraction: { ...EMPTY_COA, terpenes: [] },
  sourceUrl, manualEntry: true, message, ...extra
});

async function assertPublicHost(url: URL): Promise<boolean> {
  const host = url.hostname.toLowerCase().replace(/\.$/, '');
  const bare = host.startsWith('[') && host.endsWith(']') ? host.slice(1, -1) : host;
  if (isIP(bare)) return !isPrivateIp(bare);
  let answers: Array<{ address: string }>;
  try {
    answers = await lookup(host, { all: true, verbatim: true });
  } catch {
    return false;
  }
  // Every answer must be public; one private answer poisons the name.
  return answers.length > 0 && answers.every(a => !isPrivateIp(a.address));
}

async function readCapped(response: Response): Promise<Buffer | null> {
  if (!response.body) return null;
  const reader = response.body.getReader();
  const chunks: Uint8Array[] = [];
  let total = 0;
  for (;;) {
    const { done, value } = await reader.read();
    if (done) break;
    total += value.byteLength;
    if (total > MAX_BYTES) {
      await reader.cancel().catch(() => {});
      return null;
    }
    chunks.push(value);
  }
  return Buffer.concat(chunks);
}

/**
 * Fetch + parse a COA page. Always resolves to an outcome object;
 * failures are manualEntry:true with a plain message, never a throw.
 */
export async function fetchCoa(rawUrl: unknown): Promise<CoaFetchOutcome> {
  const validated = validateCoaUrl(rawUrl);
  if (!validated.ok) {
    return manual(typeof rawUrl === 'string' ? rawUrl.slice(0, 2048) : '', validated.error);
  }
  const deadline = Date.now() + TOTAL_TIMEOUT_MS;
  let current = validated.url;
  try {
    for (let hop = 0; hop <= MAX_REDIRECTS; hop++) {
      if (!(await assertPublicHost(current))) {
        return manual(validated.url.toString(),
          'That link resolves to a private or unreachable address — enter the COA details manually.');
      }
      const remaining = deadline - Date.now();
      if (remaining <= 0) break;
      const response = await fetch(current, {
        redirect: 'manual',
        signal: AbortSignal.timeout(remaining),
        headers: {
          'User-Agent': 'SeshBudAI-COA/3.0.1',
          Accept: 'text/html, text/plain, application/json, application/pdf'
        }
      });
      if (response.status >= 300 && response.status < 400) {
        const location = response.headers.get('location');
        await response.body?.cancel().catch(() => {});
        if (!location || hop === MAX_REDIRECTS) {
          return manual(validated.url.toString(),
            'That COA link redirected too many times — enter the details manually.');
        }
        const next = validateCoaUrl(new URL(location, current).toString());
        if (!next.ok) {
          return manual(validated.url.toString(),
            'That COA link redirected somewhere we cannot follow — enter the details manually.');
        }
        current = next.url;
        continue;
      }
      if (!response.ok) {
        await response.body?.cancel().catch(() => {});
        return manual(validated.url.toString(),
          `The COA page answered ${response.status} — enter the details manually.`);
      }
      const contentType = (response.headers.get('content-type') ?? '')
        .split(';')[0].trim().toLowerCase();
      if (!ALLOWED_CONTENT_TYPES.has(contentType)) {
        await response.body?.cancel().catch(() => {});
        return manual(validated.url.toString(),
          'That link is not a readable COA page or PDF — enter the details manually.');
      }
      const bodyBytes = await readCapped(response);
      if (bodyBytes === null) {
        return manual(validated.url.toString(),
          'That COA page is too large to read — enter the details manually.');
      }
      // PDF by magic bytes wins over a lying content type; a PDF
      // content type without the magic is not a PDF we can read.
      const looksPdf = isPdfBytes(bodyBytes);
      if (contentType === 'application/pdf' && !looksPdf) {
        return manual(current.toString(),
          'That link claimed to be a PDF but is not readable as one — enter the details manually.',
          { sourceKind: 'pdf', extractedText: '', code: 'coa_pdf_no_text' });
      }
      if (!looksPdf && contentType === 'application/octet-stream') {
        return manual(current.toString(),
          'That link is a download we cannot read — enter the details manually.');
      }
      let text: string;
      let sourceKind: CoaSourceKind;
      if (looksPdf) {
        sourceKind = 'pdf';
        const pdf = extractPdfText(bodyBytes);
        if (!pdf.hasText) {
          // Scanned/image-only (or subset-font) PDF: say so plainly,
          // never invent fields. Manual entry is the path.
          return manual(current.toString(),
            'That PDF has no readable text layer (it may be a scanned image) — enter the COA details manually from the document.',
            { sourceKind, extractedText: '', code: 'coa_pdf_no_text' });
        }
        text = pdf.text;
      } else if (contentType.includes('json')) {
        sourceKind = 'text';
        const body = bodyBytes.toString('utf8');
        try { text = jsonToText(JSON.parse(body)); }
        catch { text = body; }
      } else if (contentType === 'text/plain') {
        sourceKind = 'text';
        text = bodyBytes.toString('utf8');
      } else {
        sourceKind = 'html';
        text = htmlToText(bodyBytes.toString('utf8'));
      }
      const extraction = parseCoaText(text);
      const extractedText = text.slice(0, COA_EXTRACTED_TEXT_MAX);
      const foundAny = extraction.strain !== null || extraction.thcPercent !== null ||
        extraction.cbdPercent !== null || extraction.batch !== null ||
        extraction.labName !== null || extraction.testDate !== null ||
        extraction.terpenes.length > 0;
      if (!foundAny) {
        return manual(current.toString(),
          sourceKind === 'pdf'
            ? 'Read that PDF but could not find potency details in it — enter them manually.'
            : 'Could not read potency details from that page — enter them manually.',
          { sourceKind, extractedText });
      }
      return {
        extraction, sourceUrl: current.toString(), manualEntry: false,
        sourceKind, extractedText
      };
    }
    return manual(validated.url.toString(),
      'That COA page took too long to load — enter the details manually.');
  } catch {
    // Network/TLS/timeout errors: plain fallback, no internals leaked.
    return manual(validated.url.toString(),
      'Could not load that COA page — check the link or enter the details manually.');
  }
}
