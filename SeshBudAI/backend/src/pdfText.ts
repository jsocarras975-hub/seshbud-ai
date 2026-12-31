// SeshBudAI 2.9.0 Stage C: dependency-free PDF text extraction for
// COA PDFs (unit-tested in test/stagec.test.ts with generated fixture
// PDFs). Deliberately minimal — no new dependency for one feature:
//
//   - finds stream…endstream objects, inflates FlateDecode streams
//     with Node zlib (uncompressed streams are read as-is; image and
//     other-filter streams are skipped, never guessed at)
//   - tokenizes content streams and collects text-showing operators
//     (Tj, TJ with spacing adjustments, ', "), literal strings with
//     escapes/octal, hex strings, UTF-16BE/LE BOM strings, WinAnsi
//     bytes, and line breaks from Td/TD/T*/Tm/ET
//
// Honest limits (callers surface these, never fake a parse): scanned
// or image-only PDFs have no text operators and yield hasText:false;
// subset fonts without a ToUnicode map can yield glyph codes instead
// of letters; object streams (/ObjStm) and encrypted PDFs are not
// decoded. coa.ts turns "no text" into manual-entry guidance.
import { inflateRawSync, inflateSync } from 'node:zlib';

/** Per-stream inflated ceiling; a zip-bomb stream is skipped, not read. */
export const PDF_MAX_STREAM_BYTES = 4 * 1024 * 1024;
/** Extracted-text ceiling across all streams of one document. */
export const PDF_MAX_TEXT_CHARS = 200_000;
const MAX_STREAMS = 200;

/** True when the bytes carry a %PDF- header near the start. */
export function isPdfBytes(bytes: Uint8Array): boolean {
  const head = Buffer.from(bytes.subarray(0, 1024)).toString('latin1');
  return head.includes('%PDF-');
}

export interface PdfTextResult {
  /** Cleaned extracted text ('' when the PDF carries no text layer). */
  text: string;
  /** True when extracted text contains at least one letter/digit. */
  hasText: boolean;
  /** Content streams successfully decoded (flate or uncompressed). */
  streamsDecoded: number;
  /** Streams skipped: image/other filter, object/xref stream, corrupt. */
  streamsSkipped: number;
}

// WinAnsi (CP1252) printable mappings for 0x80-0x9F; unmapped slots
// become '' in decodePdfBytes so control bytes never reach the text.
const WINANSI_HIGH: Record<number, string> = {
  0x80: '€', 0x82: '‚', 0x83: 'ƒ', 0x84: '„', 0x85: '…',
  0x86: '†', 0x87: '‡', 0x88: 'ˆ', 0x89: '‰', 0x8a: 'Š',
  0x8b: '‹', 0x8c: 'Œ', 0x8e: 'Ž', 0x91: '‘', 0x92: '’',
  0x93: '“', 0x94: '”', 0x95: '•', 0x96: '–', 0x97: '—',
  0x98: '˜', 0x99: '™', 0x9a: 'š', 0x9b: '›', 0x9c: 'œ',
  0x9e: 'ž', 0x9f: 'Ÿ'
};

/** Decode PDF string bytes: UTF-16 with BOM, else WinAnsi/latin1. */
export function decodePdfBytes(bytes: number[]): string {
  if (bytes.length >= 2 && bytes[0] === 0xfe && bytes[1] === 0xff) {
    let out = '';
    for (let i = 2; i + 1 < bytes.length; i += 2) {
      out += String.fromCharCode((bytes[i] << 8) | bytes[i + 1]);
    }
    return out;
  }
  if (bytes.length >= 2 && bytes[0] === 0xff && bytes[1] === 0xfe) {
    let out = '';
    for (let i = 2; i + 1 < bytes.length; i += 2) {
      out += String.fromCharCode((bytes[i + 1] << 8) | bytes[i]);
    }
    return out;
  }
  let out = '';
  for (const b of bytes) {
    if (b === 0x09 || b === 0x0a || b === 0x0d) out += ' ';
    else if (b < 0x20 || b === 0x7f) continue; // glyph-code noise
    else if (b >= 0x80 && b <= 0x9f) out += WINANSI_HIGH[b] ?? '';
    else out += String.fromCharCode(b);
  }
  return out;
}

type Operand =
  | { kind: 'string'; bytes: number[] }
  | { kind: 'array'; items: Array<number[] | number> }
  | { kind: 'number'; value: number }
  | { kind: 'other' };

/** Parse a literal string starting at '('; returns bytes + next index. */
function parseLiteralString(s: string, start: number): { bytes: number[]; next: number } {
  const bytes: number[] = [];
  let depth = 1;
  let i = start + 1;
  while (i < s.length && depth > 0) {
    const ch = s[i];
    if (ch === '\\') {
      const esc = s[i + 1];
      if (esc === undefined) { i += 1; break; }
      if (esc === 'n') { bytes.push(0x0a); i += 2; }
      else if (esc === 'r') { bytes.push(0x0d); i += 2; }
      else if (esc === 't') { bytes.push(0x09); i += 2; }
      else if (esc === 'b') { bytes.push(0x08); i += 2; }
      else if (esc === 'f') { bytes.push(0x0c); i += 2; }
      else if (esc === '(' || esc === ')' || esc === '\\') {
        bytes.push(esc.charCodeAt(0)); i += 2;
      } else if (esc >= '0' && esc <= '7') {
        let octal = esc;
        let j = i + 2;
        while (octal.length < 3 && j < s.length && s[j] >= '0' && s[j] <= '7') {
          octal += s[j]; j += 1;
        }
        bytes.push(parseInt(octal, 8) & 0xff);
        i = j;
      } else if (esc === '\r' || esc === '\n') {
        // Line continuation: backslash-EOL contributes nothing.
        i += esc === '\r' && s[i + 2] === '\n' ? 3 : 2;
      } else {
        bytes.push(esc.charCodeAt(0) & 0xff);
        i += 2;
      }
    } else if (ch === '(') {
      depth += 1; bytes.push(0x28); i += 1;
    } else if (ch === ')') {
      depth -= 1;
      if (depth > 0) bytes.push(0x29);
      i += 1;
    } else {
      bytes.push(ch.charCodeAt(0) & 0xff);
      i += 1;
    }
  }
  return { bytes, next: i };
}

/** Parse a hex string starting at '<' (not '<<'). */
function parseHexString(s: string, start: number): { bytes: number[]; next: number } {
  const end = s.indexOf('>', start + 1);
  const hex = (end === -1 ? s.slice(start + 1) : s.slice(start + 1, end))
    .replace(/[^0-9a-fA-F]/g, '');
  const padded = hex.length % 2 ? hex + '0' : hex;
  const bytes: number[] = [];
  for (let i = 0; i + 1 < padded.length; i += 2) {
    bytes.push(parseInt(padded.slice(i, i + 2), 16));
  }
  return { bytes, next: end === -1 ? s.length : end + 1 };
}

/**
 * Extract shown text from one decoded content stream. Operand-stack
 * tokenizer: strings/arrays/numbers accumulate until an operator
 * consumes them. Unknown operators just clear the stack.
 */
export function extractContentStreamText(content: Buffer): string {
  const s = content.toString('latin1');
  let out = '';
  let operands: Operand[] = [];
  // Stack of arrays being built (TJ arrays do not nest in practice,
  // but the stack keeps a stray '[' from corrupting operands).
  const arrayStack: Array<Array<number[] | number>> = [];
  const pushOperand = (op: Operand) => {
    if (arrayStack.length) {
      if (op.kind === 'string') arrayStack[arrayStack.length - 1].push(op.bytes);
      else if (op.kind === 'number') arrayStack[arrayStack.length - 1].push(op.value);
    } else {
      operands.push(op);
    }
  };
  const lastString = (): number[] | null => {
    for (let i = operands.length - 1; i >= 0; i--) {
      const op = operands[i];
      if (op.kind === 'string') return op.bytes;
    }
    return null;
  };

  let i = 0;
  while (i < s.length) {
    const ch = s[i];
    if (ch === '%') { // comment to end of line
      const eol = s.indexOf('\n', i);
      i = eol === -1 ? s.length : eol + 1;
      continue;
    }
    if (ch === '(') {
      const parsed = parseLiteralString(s, i);
      pushOperand({ kind: 'string', bytes: parsed.bytes });
      i = parsed.next;
      continue;
    }
    if (ch === '<') {
      if (s[i + 1] === '<') { pushOperand({ kind: 'other' }); i += 2; continue; }
      const parsed = parseHexString(s, i);
      pushOperand({ kind: 'string', bytes: parsed.bytes });
      i = parsed.next;
      continue;
    }
    if (ch === '>') { i += s[i + 1] === '>' ? 2 : 1; continue; }
    if (ch === '[') { arrayStack.push([]); i += 1; continue; }
    if (ch === ']') {
      const items = arrayStack.pop() ?? [];
      pushOperand({ kind: 'array', items });
      i += 1;
      continue;
    }
    if (/\s/.test(ch)) { i += 1; continue; }
    // Bare word: number, /name, or operator.
    let j = i;
    while (j < s.length && !/[\s\[\]<>()/%]/.test(s[j])) j += 1;
    if (j === i) { // lone delimiter such as '/'
      if (ch === '/') {
        let k = i + 1;
        while (k < s.length && !/[\s\[\]<>()/%]/.test(s[k])) k += 1;
        pushOperand({ kind: 'other' }); // name operand
        i = k;
      } else {
        i += 1;
      }
      continue;
    }
    const word = s.slice(i, j);
    i = j;
    if (/^[+-]?(\d+\.?\d*|\.\d+)$/.test(word)) {
      pushOperand({ kind: 'number', value: Number(word) });
      continue;
    }
    // Operator: act on operands, then clear them.
    switch (word) {
      case 'Tj': {
        const bytes = lastString();
        if (bytes) out += decodePdfBytes(bytes);
        break;
      }
      case "'":
      case '"': {
        const bytes = lastString();
        out += '\n';
        if (bytes) out += decodePdfBytes(bytes);
        break;
      }
      case 'TJ': {
        const array = [...operands].reverse()
          .find((op): op is Extract<Operand, { kind: 'array' }> => op.kind === 'array');
        if (array) {
          for (const item of array.items) {
            if (typeof item === 'number') {
              // TJ adjustments are thousandths of an em subtracted
              // from the advance: a large negative value is a word gap.
              if (item < -200 && out && !/[\s]$/.test(out)) out += ' ';
            } else {
              out += decodePdfBytes(item);
            }
          }
        }
        break;
      }
      case 'Td':
      case 'TD':
      case 'T*':
      case 'Tm':
      case 'ET':
        out += '\n';
        break;
      default:
        break;
    }
    operands = [];
    if (out.length > PDF_MAX_TEXT_CHARS) break;
  }
  return out;
}

interface StreamSpan { dict: string; data: Buffer; next: number }

/** Locate stream…endstream spans with their preceding dictionary. */
function findStreams(buf: Buffer): StreamSpan[] {
  const spans: StreamSpan[] = [];
  const keyword = Buffer.from('stream', 'latin1');
  let from = 0;
  while (spans.length < MAX_STREAMS) {
    const at = buf.indexOf(keyword, from);
    if (at === -1) break;
    // 'endstream' contains 'stream' — only a standalone keyword with
    // an EOL right after it opens stream data.
    const before = buf.subarray(Math.max(0, at - 3), at).toString('latin1');
    let dataStart = at + keyword.length;
    if (buf[dataStart] === 0x0d && buf[dataStart + 1] === 0x0a) dataStart += 2;
    else if (buf[dataStart] === 0x0a || buf[dataStart] === 0x0d) dataStart += 1;
    else { from = at + keyword.length; continue; }
    if (before.endsWith('end')) { from = dataStart; continue; }
    // Dictionary lookback stays inside this object: never let a
    // previous object's /Length or /Type leak into this stream.
    const prevEnd = Math.max(
      buf.lastIndexOf('endobj', at), buf.lastIndexOf('endstream', at));
    const dictStart = Math.max(0, at - 4096, prevEnd);
    const dict = buf.subarray(dictStart, at).toString('latin1');
    // Prefer an explicit direct /Length so binary data containing the
    // bytes 'endstream' cannot truncate the span early.
    const lengthMatches = [...dict.matchAll(/\/Length\s+(\d+)(?!\s+\d+\s+R)/g)];
    const lengthMatch = lengthMatches[lengthMatches.length - 1];
    let dataEnd = -1;
    let next = -1;
    if (lengthMatch) {
      const length = Number(lengthMatch[1]);
      if (length >= 0 && dataStart + length <= buf.length) {
        dataEnd = dataStart + length;
        const endAt = buf.indexOf('endstream', dataEnd);
        next = endAt === -1 ? buf.length : endAt + 'endstream'.length;
      }
    }
    if (dataEnd === -1) {
      const endAt = buf.indexOf('endstream', dataStart);
      if (endAt === -1) break;
      dataEnd = endAt;
      // One EOL before endstream belongs to the framing, not the data.
      if (dataEnd > dataStart && buf[dataEnd - 1] === 0x0a) dataEnd -= 1;
      if (dataEnd > dataStart && buf[dataEnd - 1] === 0x0d) dataEnd -= 1;
      next = endAt + 'endstream'.length;
    }
    spans.push({ dict, data: buf.subarray(dataStart, dataEnd), next });
    from = next;
  }
  return spans;
}

function inflateCapped(data: Buffer): Buffer | null {
  try {
    return inflateSync(data, { maxOutputLength: PDF_MAX_STREAM_BYTES });
  } catch {
    try {
      // A few producers emit raw DEFLATE despite the spec saying zlib.
      return inflateRawSync(data, { maxOutputLength: PDF_MAX_STREAM_BYTES });
    } catch {
      return null;
    }
  }
}

/**
 * Extract text from a whole PDF. Never throws: undecodable streams
 * are counted in streamsSkipped and the rest still reads.
 */
export function extractPdfText(bytes: Uint8Array): PdfTextResult {
  const buf = Buffer.from(bytes);
  let streamsDecoded = 0;
  let streamsSkipped = 0;
  const parts: string[] = [];
  if (!isPdfBytes(buf)) {
    return { text: '', hasText: false, streamsDecoded, streamsSkipped };
  }
  for (const span of findStreams(buf)) {
    const dict = span.dict;
    // Object/xref streams hold structure, image XObjects hold pixels:
    // neither is page text, and tokenizing them could invent words.
    if (/\/Type\s*\/(ObjStm|XRef)\b/.test(dict) || /\/Subtype\s*\/Image\b/.test(dict)) {
      streamsSkipped += 1;
      continue;
    }
    const filterMatch = dict.match(/\/Filter\s*(\[[^\]]*\]|\/[A-Za-z0-9]+)/);
    const filters = filterMatch
      ? [...filterMatch[1].matchAll(/\/([A-Za-z0-9]+)/g)].map(m => m[1])
      : [];
    let content: Buffer | null;
    if (filters.length === 0) {
      content = span.data.length <= PDF_MAX_STREAM_BYTES ? span.data : null;
    } else if (filters.length === 1 && (filters[0] === 'FlateDecode' || filters[0] === 'Fl')) {
      content = inflateCapped(span.data);
    } else {
      content = null; // DCTDecode/JBIG2/etc. — not text we can read
    }
    if (!content) {
      streamsSkipped += 1;
      continue;
    }
    streamsDecoded += 1;
    const text = extractContentStreamText(content);
    if (text.trim()) parts.push(text);
    if (parts.join('\n').length > PDF_MAX_TEXT_CHARS) break;
  }
  const cleaned = parts.join('\n')
    .split('\n')
    .map(line => line.replace(/[ \t]+/g, ' ').trim())
    .filter(Boolean)
    .join('\n')
    .slice(0, PDF_MAX_TEXT_CHARS);
  return {
    text: cleaned,
    hasText: /[A-Za-z0-9]/.test(cleaned),
    streamsDecoded,
    streamsSkipped
  };
}
