// RFC 4180 CSV encoder with spreadsheet formula-injection neutralization.
// Any string cell starting (after optional whitespace) with =, +, -, or @
// is prefixed with a
// leading apostrophe so spreadsheet apps never evaluate user text as a formula.
// Raw numeric values (such as -3.5) remain unprefixed numbers.

const FORMULA_PREFIX = /^\s*[=+\-@]|^[\t\r]/;  // incl. leading-whitespace smuggling
const NEEDS_QUOTES = /[",\r\n]/;

export function csvCell(value: unknown): string {
  if (value === null || value === undefined) return '';
  let text: string;
  if (value instanceof Date) {
    text = Number.isNaN(value.getTime()) ? '' : value.toISOString();
  } else if (typeof value === 'number' || typeof value === 'boolean') {
    text = Number.isNaN(value) ? '' : String(value);
  } else if (Array.isArray(value)) {
    text = value.map(item => String(item ?? '')).filter(Boolean).join('; ');
    if (FORMULA_PREFIX.test(text)) text = `'${text}`;
  } else {
    text = String(value);
    if (FORMULA_PREFIX.test(text)) text = `'${text}`;
  }
  if (NEEDS_QUOTES.test(text)) {
    return `"${text.replace(/"/g, '""')}"`;
  }
  return text;
}

export function toCsv(headers: string[], rows: unknown[][]): string {
  const lines = [headers.map(csvCell).join(',')];
  for (const row of rows) {
    lines.push(row.map(csvCell).join(','));
  }
  return `${lines.join('\r\n')}\r\n`;
}
