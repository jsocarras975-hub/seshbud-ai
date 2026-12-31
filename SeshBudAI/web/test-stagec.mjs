// SeshBud Web 3.0.0 (Stage C parity slice) pure-logic tests.
// Run: node --test web/test-stagec.mjs   (or plain: node web/test-stagec.mjs)
import { createRequire } from "node:module";
import assert from "node:assert/strict";
import test from "node:test";
import { readFileSync, readdirSync } from "node:fs";
import { fileURLToPath } from "node:url";
import path from "node:path";

const require = createRequire(import.meta.url);
const L = require("./stagec.js");

const journal = [
  { strain: "Gelato", rating: 5, terpenes: ["myrcene", "caryophyllene"] },
  { strain: "Wedding Cake", rating: 5, terpenes: ["caryophyllene", "limonene"] },
  { strain: "Haze", rating: 2, terpenes: ["terpinolene", "pinene"] },
  { strain: "Untagged", rating: 4, terpenes: [] }
];
const stash = [{ strain_name: "Gelato", terpenes: ["myrcene"] }];

test("fingerprint weights well-rated terpenes up, low-rated down", () => {
  const fp = L.terpeneFingerprint(journal, stash);
  assert.equal(fp.sample.ratedWithTerps, 3);
  assert.equal(fp.confidence, "medium");
  assert.ok(fp.vector.caryophyllene > 0);
  assert.ok(fp.vector.terpinolene < 0);
  assert.match(fp.note, /3 rated journal entries/);
});

test("fingerprint with no data is honest, not invented", () => {
  const fp = L.terpeneFingerprint([], []);
  assert.equal(fp.confidence, "none");
  assert.deepEqual(fp.terpenes, []);
  assert.match(fp.note, /No rated journal entries/);
});

test("similarity matches and cautions", () => {
  const fp = L.terpeneFingerprint(journal, stash);
  const good = L.fingerprintSimilarity(fp, ["caryophyllene", "myrcene"]);
  const bad = L.fingerprintSimilarity(fp, ["terpinolene"]);
  assert.ok(good.score > 0.5);
  assert.deepEqual(good.matched.sort(), ["caryophyllene", "myrcene"]);
  assert.ok(bad.score < 0);
  assert.deepEqual(bad.caution, ["terpinolene"]);
  assert.equal(L.fingerprintSimilarity(fp, []).score, 0);
});

test("menu parse extracts name/terpenes/thc/price, invents nothing", () => {
  const items = L.parseMenu([
    "Flower:",
    "Gelato — myrcene, caryophyllene — THC 24% — $45",
    "Blue Dream | pinene, myrcene | 21% THC | $38",
    "Mystery Kush — THC 19%",
    "THC 22%"
  ].join("\n"));
  assert.equal(items.length, 3);
  assert.equal(items[0].name, "Gelato");
  assert.deepEqual(items[0].terpenes, ["myrcene", "caryophyllene"]);
  assert.equal(items[0].thcPercent, 24);
  assert.equal(items[0].price, 45);
  assert.equal(items[1].thcPercent, 21);
  assert.deepEqual(items[2].terpenes, []);
  assert.equal(items[2].price, null);
});

test("menu ranking orders by fingerprint match with explanations", () => {
  const fp = L.terpeneFingerprint(journal, stash);
  const ranked = L.rankMenu(L.parseMenu([
    "Hazy — terpinolene, pinene — THC 22% — $30",
    "Gelato — myrcene, caryophyllene — THC 24% — $45",
    "Mystery — THC 19% — $25"
  ].join("\n")), fp);
  assert.equal(ranked[0].name, "Gelato");
  assert.match(ranked[0].why, /rated well/);
  const mystery = ranked.find(r => r.name === "Mystery");
  assert.match(mystery.why, /No terpene info/);
});

test("COA text parse is conservative", () => {
  const x = L.parseCoaText([
    "Strain: Gelato", "Total THC: 24.5%", "CBD: 0.1%",
    "Terpenes: Myrcene 0.8%, Limonene 0.4%",
    "Batch: GLT-2026-0114", "Lab: Example Analytical Labs",
    "Test Date: 2026-12-20"
  ].join("\n"));
  assert.equal(x.strain, "Gelato");
  assert.equal(x.thcPercent, 24.5);
  assert.deepEqual(x.terpenes, ["myrcene", "limonene"]);
  assert.equal(x.batch, "GLT-2026-0114");
  const empty = L.parseCoaText("Our Limonene Dream strain is back! Deals Friday.");
  assert.deepEqual(empty.terpenes, []);
  assert.equal(empty.thcPercent, null);
});

test("COA URL validation rejects unsafe destinations", () => {
  assert.equal(L.validateCoaUrlClient("https://lab.example/coa/1").ok, true);
  for (const bad of ["http://lab.example/coa", "https://127.0.0.1/coa",
    "https://user:pass@lab.example/coa", "https://lab.example:8443/coa",
    "junk", ""]) {
    assert.equal(L.validateCoaUrlClient(bad).ok, false, bad);
  }
});

test("vibe dial math wraps like Android", () => {
  assert.equal(L.nearestDetent(0, 5), 0);
  assert.equal(L.nearestDetent(72, 5), 1);
  assert.equal(L.nearestDetent(350, 5), 0);
  assert.equal(L.steppedDetent(4, 1, 5), 0);
  assert.equal(L.steppedDetent(0, -1, 5), 4);
  assert.equal(L.rotationForSelection(288, 0, 5), 360);
  assert.equal(L.detentRotationDeg(2, 5), 144);
});

test("vape steps clamp, dedupe, sort", () => {
  assert.deepEqual(L.normalizeVapeSteps([200, 160, 160, 999, 10, "x"]),
    [120, 160, 200, 230]);
  assert.match(L.tempLabel(180), /180°C \/ 356°F/);
});

test("humidity status uses typical-range copy", () => {
  assert.match(L.humidityStatus(null), /58–62%/);
  assert.match(L.humidityStatus(60), /inside the typical/);
  assert.match(L.humidityStatus(70), /well above/);
});

test("soundscapes catalog is the five generated scenes", () => {
  assert.deepEqual(L.SOUNDSCAPES.map(s => s.id),
    ["rain", "forest", "fire", "night", "lofi"]);
});

test("every contracts/ fixture parses on the web client (3.0.0)", () => {
  const dir = path.join(path.dirname(fileURLToPath(import.meta.url)),
    "..", "contracts");
  const expected = [
    "chat-action.json", "coa-extraction.json", "coa-pdf.json",
    "cure-entry.json", "email-verification.json", "gallery-list.json",
    "gallery-quota-error.json", "idempotency-dose.json",
    "menu-ranking.json", "passkey-options.json",
    "password-reset.json", "room-create.json", "room-join.json",
    "room-message.json", "scanner-envelope.json", "session-list.json",
    "settings-payload.json", "settings-safe-subset.json",
    "stash-terpene-payload.json"].sort();
  const onDisk = readdirSync(dir).filter(n => n.endsWith(".json")).sort();
  assert.deepEqual(onDisk, expected);
  for (const name of expected) {
    const parsed = JSON.parse(readFileSync(path.join(dir, name), "utf8"));
    assert.ok(parsed && typeof parsed === "object" &&
      Object.keys(parsed).length > 0, name);
  }
  const dose = JSON.parse(readFileSync(
    path.join(dir, "idempotency-dose.json"), "utf8"));
  assert.equal(dose.duplicate.deduped, true);
  const rooms = JSON.parse(readFileSync(
    path.join(dir, "room-message.json"), "utf8"));
  assert.ok("poll" in rooms);
});
