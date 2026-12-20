import assert from 'node:assert/strict';
import test from 'node:test';
import { csvCell, toCsv } from '../src/csv.js';

test('csvCell handles null, booleans, numbers, dates, and arrays', () => {
  assert.equal(csvCell(null), '');
  assert.equal(csvCell(undefined), '');
  assert.equal(csvCell(true), 'true');
  assert.equal(csvCell(42.5), '42.5');
  assert.equal(csvCell(-3.5), '-3.5');
  assert.equal(csvCell(new Date('2026-12-20T18:00:00.000Z')), '2026-12-20T18:00:00.000Z');
  assert.equal(csvCell(['Myrcene', 'Limonene']), 'Myrcene; Limonene');
});

test('csvCell quotes commas, double quotes, and newlines per RFC 4180', () => {
  assert.equal(csvCell('a,b'), '"a,b"');
  assert.equal(csvCell('say "hi"'), '"say ""hi"""');
  assert.equal(csvCell('line1\nline2'), '"line1\nline2"');
});

test('csvCell neutralizes spreadsheet formula-injection prefixes on strings', () => {
  assert.equal(csvCell('=CMD()'), "'=CMD()");
  assert.equal(csvCell('+1+1'), "'+1+1");
  assert.equal(csvCell('-danger'), "'-danger");
  assert.equal(csvCell('@SUM(A1)'), "'@SUM(A1)");
  assert.equal(csvCell('\tlead'), "'\tlead");
  assert.equal(csvCell('\rlead'), '"\'\rlead"');
  assert.equal(csvCell(['=bad', 'ok']), "'=bad; ok");
  assert.equal(csvCell('  =CMD()'), "'  =CMD()");
});

test('toCsv joins rows with CRLF and trailing newline', () => {
  const out = toCsv(['Name', 'Note'], [
    ['Blue Dream', 'chill, citrus'],
    ['=EVIL()', 10]
  ]);
  assert.equal(out, 'Name,Note\r\nBlue Dream,"chill, citrus"\r\n\'=EVIL(),10\r\n');
});
