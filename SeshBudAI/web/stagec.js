/* SeshBud Web 3.0.0 — Stage C parity slice.
   Vibe Dial, lounge, vape/dab, cure, COA, terpene fingerprint + menu
   ranking, procedural soundscapes, email verification UI, theme
   swatches. Loaded after app.js; uses its globals ($, api, store,
   VIBES, setVibe, openDrawer, syncSettingsPatch, ...).
   Lounge honesty: this is a 2.5D projected canvas room (perspective
   projection of labeled objects, drag-orbit yaw/pitch), not full
   WebGL 3D. It routes to the real sections and has a button list
   fallback, respects reduced-motion, and has an intensity Off option.
   Health copy rule: terpene/temp/humidity claims are typical,
   anecdotal and uncertain — never promised effects.
   No purple/blue anywhere. Nothing fails silently. */
(function () {
  "use strict";

  /* ================= pure logic (Node-testable, no DOM) ================= */
  var KNOWN_TERPENES = ["myrcene", "limonene", "caryophyllene", "pinene",
    "linalool", "humulene", "terpinolene", "ocimene", "bisabolol",
    "eucalyptol", "geraniol", "valencene", "nerolidol", "guaiol",
    "camphene", "borneol", "terpineol", "fenchol", "isopulegol",
    "sabinene", "phellandrene", "carene", "terpinene", "cymene"];

  function normalizeTerpene(raw) {
    var t = String(raw == null ? "" : raw).trim().toLowerCase()
      .replace(/^(alpha|beta|α|β)[-\s]?/, "")
      .replace(/[^a-z-]/g, "");
    if (t === "caryophyllene" || t === "b-caryophyllene") return "caryophyllene";
    return t;
  }
  function terpeneListOf(entry) {
    var raw = entry && (entry.terpenes || entry.terpeneTags);
    var list = Array.isArray(raw) ? raw
      : String(raw || "").split(/[,;]/);
    var out = [];
    list.forEach(function (x) {
      var t = normalizeTerpene(x);
      if (t && out.indexOf(t) < 0) out.push(t);
    });
    return out;
  }

  /* Fingerprint from journal ratings (signed: 5★ pulls toward its
     terpenes, 1★ pushes away) plus a small unrated nudge from stash
     tags. Returns a unit vector for cosine similarity plus the raw
     evidence so the UI can show sample size honestly. */
  function terpeneFingerprint(journal, stash) {
    var stats = {}; // name -> {weight,count,ratingSum,rated}
    var ratedWithTerps = 0, journalEntries = 0, stashTagged = 0;
    function add(name, weight, rating) {
      var s = stats[name] || (stats[name] =
        { name: name, weight: 0, count: 0, ratingSum: 0, rated: 0 });
      s.weight += weight; s.count += 1;
      if (rating != null) { s.ratingSum += rating; s.rated += 1; }
    }
    (journal || []).forEach(function (e) {
      if (!e) return;
      journalEntries += 1;
      var terps = terpeneListOf(e);
      var rating = Number(e.rating);
      if (!terps.length || !isFinite(rating)) return;
      ratedWithTerps += 1;
      var w = (Math.min(5, Math.max(1, rating)) - 3) / 2; // -1..+1
      terps.forEach(function (t) { add(t, w, rating); });
    });
    (stash || []).forEach(function (e) {
      if (!e) return;
      var terps = terpeneListOf(e);
      if (!terps.length) return;
      stashTagged += 1;
      terps.forEach(function (t) { add(t, 0.15, null); });
    });
    var names = Object.keys(stats);
    var norm = Math.sqrt(names.reduce(function (a, n) {
      return a + stats[n].weight * stats[n].weight;
    }, 0));
    var vector = {};
    names.forEach(function (n) {
      vector[n] = norm > 0 ? stats[n].weight / norm : 0;
    });
    var terpenes = names.map(function (n) {
      var s = stats[n];
      return {
        name: n, score: Math.round(vector[n] * 1000) / 1000,
        weight: Math.round(s.weight * 100) / 100, count: s.count,
        avgRating: s.rated ? Math.round(s.ratingSum / s.rated * 10) / 10 : null
      };
    }).sort(function (a, b) { return b.score - a.score; });
    var confidence = ratedWithTerps === 0 ? "none"
      : ratedWithTerps < 3 ? "low"
      : ratedWithTerps < 8 ? "medium" : "higher";
    return {
      vector: vector, terpenes: terpenes, confidence: confidence,
      sample: {
        journalEntries: journalEntries, ratedWithTerps: ratedWithTerps,
        stashTagged: stashTagged, terpeneKinds: names.length
      },
      note: confidence === "none"
        ? "No rated journal entries with terpene tags yet — rate a few strains and tag their terpenes to build a fingerprint."
        : "Based on " + ratedWithTerps + " rated journal entr" +
          (ratedWithTerps === 1 ? "y" : "ies") + " with terpene tags" +
          (stashTagged ? " plus " + stashTagged + " tagged stash item(s)" : "") +
          ". Small samples swing a lot; treat this as a hint, not a rule."
    };
  }

  function fingerprintSimilarity(fingerprint, terpenes) {
    var list = (terpenes || []).map(normalizeTerpene).filter(Boolean);
    if (!fingerprint || !list.length) return { score: 0, matched: [], caution: [] };
    var dot = 0, matched = [], caution = [];
    list.forEach(function (t) {
      var v = fingerprint.vector[t] || 0;
      dot += v;
      if (v > 0.02) matched.push(t);
      else if (v < -0.02) caution.push(t);
    });
    // Item vector is binary; normalize by sqrt(len) for cosine.
    var score = dot / Math.sqrt(list.length);
    return {
      score: Math.round(Math.max(-1, Math.min(1, score)) * 1000) / 1000,
      matched: matched, caution: caution
    };
  }

  /* Menu paste parse: one item per line. Extracts name, known
     terpenes, THC/CBD %, and price when present. Never invents
     fields a line does not state. */
  function parseMenu(text) {
    var items = [];
    String(text || "").split(/\n+/).forEach(function (rawLine) {
      var line = rawLine.trim().replace(/^[-•*\d.)\s]+/, "");
      if (line.length < 2) return;
      if (/^(menu|flower|edibles?|concentrates?|pre-?rolls?|vapes?|strains?)\s*:?$/i.test(line)) return;
      var lower = line.toLowerCase();
      var terpenes = KNOWN_TERPENES.filter(function (t) {
        return new RegExp("\\b" + t + "\\b").test(lower);
      });
      var thcM = line.match(/thc[^0-9]{0,12}(\d+(?:\.\d+)?)\s*%/i) ||
        line.match(/(\d+(?:\.\d+)?)\s*%\s*thc/i);
      var cbdM = line.match(/cbd[^0-9]{0,12}(\d+(?:\.\d+)?)\s*%/i) ||
        line.match(/(\d+(?:\.\d+)?)\s*%\s*cbd/i);
      var priceM = line.match(/\$\s*(\d+(?:\.\d{1,2})?)/);
      var name = line.split(/\s+(?:[-–—|•·]|\bthc\b|\bcbd\b|\$)/i)[0]
        .replace(/\((?:indica|sativa|hybrid)[^)]*\)/i, "")
        .replace(/[,;:]+$/, "").trim();
      if (!name || name.length < 2) return;
      // A line that is only chemistry/price is not a menu item.
      if (/^(thc|cbd|terpenes?)\b/i.test(name)) return;
      items.push({
        name: name.slice(0, 80), terpenes: terpenes,
        thcPercent: thcM ? Number(thcM[1]) : null,
        cbdPercent: cbdM ? Number(cbdM[1]) : null,
        price: priceM ? Number(priceM[1]) : null,
        raw: line.slice(0, 200)
      });
    });
    return items;
  }

  function rankMenu(items, fingerprint) {
    var ranked = (items || []).map(function (item, i) {
      var sim = fingerprintSimilarity(fingerprint, item.terpenes);
      var why;
      if (!item.terpenes.length)
        why = "No terpene info on the menu line — can't rank it against your fingerprint.";
      else if (!fingerprint || fingerprint.confidence === "none")
        why = "No fingerprint yet — build one from rated journal entries first.";
      else if (sim.matched.length)
        why = "Shares " + sim.matched.join(", ") +
          " with strains you rated well (anecdotal pattern, not a promised effect).";
      else if (sim.caution.length)
        why = "Leans on " + sim.caution.join(", ") +
          ", which shows up in strains you rated lower.";
      else
        why = "Its terpenes don't overlap your rated history yet — an unknown, not a bad pick.";
      if (sim.caution.length && sim.matched.length)
        why += " Also has " + sim.caution.join(", ") + " from lower-rated strains.";
      return {
        name: item.name, terpenes: item.terpenes,
        thcPercent: item.thcPercent, cbdPercent: item.cbdPercent,
        price: item.price, score: sim.score,
        matched: sim.matched, caution: sim.caution, why: why, _i: i
      };
    });
    ranked.sort(function (a, b) {
      if (b.score !== a.score) return b.score - a.score;
      var pa = a.price == null ? Infinity : a.price;
      var pb = b.price == null ? Infinity : b.price;
      if (pa !== pb) return pa - pb;
      return a._i - b._i;
    });
    ranked.forEach(function (r) { delete r._i; });
    return ranked;
  }

  /* COA text parse (client mirror of the backend's conservative
     rules): terpenes only count when the text talks about terpenes
     or a name sits next to its own % value. */
  function parseCoaText(text) {
    var t = String(text || "");
    function pct(label) {
      var m = t.match(new RegExp("(?:total\\s+)?" + label +
        "(?!a)\\b[^0-9%]{0,16}(\\d+(?:\\.\\d+)?)\\s*%", "i")) ||
        t.match(new RegExp("(\\d+(?:\\.\\d+)?)\\s*%\\s*(?:total\\s+)?" +
          label + "(?!a)\\b", "i"));
      if (!m) return null;
      var v = Number(m[1]);
      return isFinite(v) && v >= 0 && v <= 100 ? v : null;
    }
    var mentions = /terpene/i.test(t);
    var terpenes = [];
    KNOWN_TERPENES.forEach(function (name) {
      var near = new RegExp("\\b" + name + "\\b[^0-9]{0,12}\\d+(?:\\.\\d+)?\\s*%", "i").test(t);
      var present = mentions
        ? new RegExp("\\b" + name + "\\b", "i").test(t) : near;
      if (present && terpenes.indexOf(name) < 0) terpenes.push(name);
    });
    function field(re) {
      var m = t.match(re);
      return m ? m[1].trim().replace(/\s+/g, " ").slice(0, 80) : null;
    }
    return {
      strain: field(/(?:strain|product|sample(?:\s+name)?)\s*[:\-]\s*([^\n,;]{2,80})/i),
      thcPercent: pct("thc"), cbdPercent: pct("cbd"),
      terpenes: terpenes.slice(0, 20),
      batch: field(/(?:batch|lot)(?:\s*(?:id|no\.?|number))?\s*[:#\-]\s*([A-Za-z0-9][A-Za-z0-9\-]{2,40})/i),
      labName: field(/(?:lab(?:oratory)?|tested by)\s*[:\-]\s*([^\n,;]{2,80})/i),
      testDate: field(/(?:test|analysis|report)\s*date\s*[:\-]\s*(\d{4}-\d{2}-\d{2})/i)
    };
  }

  function validateCoaUrlClient(raw) {
    var s = String(raw || "").trim();
    if (!s) return { ok: false, error: "Paste the COA link from the package QR code first." };
    if (s.length > 2048) return { ok: false, error: "That link is too long to be a COA page." };
    var u;
    try { u = new URL(s); } catch (e) {
      return { ok: false, error: "That doesn't look like a link — check it and try again." };
    }
    if (u.protocol !== "https:")
      return { ok: false, error: "COA links must start with https:// so the lab page is fetched securely." };
    if (u.username || u.password)
      return { ok: false, error: "COA links with a username or password are not accepted." };
    if (u.port && u.port !== "443")
      return { ok: false, error: "COA links on non-standard ports are not accepted." };
    var host = u.hostname.toLowerCase();
    if (host === "localhost" || host.endsWith(".local") ||
        /^(127\.|10\.|192\.168\.|169\.254\.|0\.)/.test(host) ||
        /^172\.(1[6-9]|2\d|3[01])\./.test(host) || host.indexOf(":") >= 0)
      return { ok: false, error: "That link points at a local/private address, not a public COA page." };
    return { ok: true, url: u.toString(), host: host };
  }

  /* Vibe Dial math (mirrors Android ShowcaseLogic). */
  function normalizeDeg(deg) {
    var d = Number(deg) % 360;
    return d < 0 ? d + 360 : d;
  }
  function detentRotationDeg(index, count) {
    return normalizeDeg(index * 360 / Math.max(1, count));
  }
  function nearestDetent(rotationDeg, count) {
    var n = Math.max(1, count), step = 360 / n;
    var idx = Math.round(normalizeDeg(rotationDeg) / step);
    return ((idx % n) + n) % n;
  }
  function steppedDetent(index, step, count) {
    var n = Math.max(1, count);
    return (((index + step) % n) + n) % n;
  }
  function rotationForSelection(currentDeg, index, count) {
    var delta = normalizeDeg(detentRotationDeg(index, count) - currentDeg);
    if (delta > 180) delta -= 360;
    return currentDeg + delta;
  }

  function normalizeVapeSteps(steps) {
    var out = [];
    (steps || []).forEach(function (s) {
      var v = Math.round(Number(s));
      if (!isFinite(v)) return;
      v = Math.min(230, Math.max(120, v));
      if (out.indexOf(v) < 0) out.push(v);
    });
    return out.sort(function (a, b) { return a - b; }).slice(0, 12);
  }
  function tempLabel(celsius) {
    return celsius + "°C / " + Math.round(celsius * 9 / 5 + 32) + "°F";
  }
  function humidityStatus(percent) {
    var v = Number(percent);
    if (percent == null || percent === "" || !isFinite(v))
      return "No humidity logged yet. Typical curing target is about 58–62% RH.";
    if (v < 55) return v + "% RH — on the dry side of the typical 58–62% curing range; many growers check the seal and burp less often.";
    if (v <= 62) return v + "% RH — inside the typical 58–62% curing range many growers aim for.";
    if (v <= 65) return v + "% RH — a touch above the typical 58–62% range; many growers burp and re-check soon.";
    return v + "% RH — well above the typical 58–62% range; many growers burp and check for excess moisture or mold. When in doubt, throw it out.";
  }

  var SOUNDSCAPES = [
    { id: "rain", label: "🌧️ Rain" }, { id: "forest", label: "🌲 Forest" },
    { id: "fire", label: "🔥 Fire" }, { id: "night", label: "🌙 Night" },
    { id: "lofi", label: "🎧 Lofi pad" }
  ];

  var logic = {
    KNOWN_TERPENES: KNOWN_TERPENES, normalizeTerpene: normalizeTerpene,
    terpeneFingerprint: terpeneFingerprint,
    fingerprintSimilarity: fingerprintSimilarity,
    parseMenu: parseMenu, rankMenu: rankMenu,
    parseCoaText: parseCoaText, validateCoaUrlClient: validateCoaUrlClient,
    normalizeDeg: normalizeDeg, detentRotationDeg: detentRotationDeg,
    nearestDetent: nearestDetent, steppedDetent: steppedDetent,
    rotationForSelection: rotationForSelection,
    normalizeVapeSteps: normalizeVapeSteps, tempLabel: tempLabel,
    humidityStatus: humidityStatus, SOUNDSCAPES: SOUNDSCAPES
  };
  if (typeof module !== "undefined" && module.exports) module.exports = logic;
  if (typeof document === "undefined") return; // Node tests stop here.

  /* ================= DOM wiring (browser only) ================= */
  var reducedMotion = false;
  try {
    reducedMotion = matchMedia("(prefers-reduced-motion: reduce)").matches;
  } catch (e) { /* plain default: motion allowed */ }

  function scrollToTool(el) {
    if (!el) return;
    var card = el.closest ? (el.closest(".tool") || el) : el;
    setTimeout(function () {
      card.scrollIntoView({
        behavior: reducedMotion ? "auto" : "smooth", block: "start"
      });
    }, 60);
  }
  function goPane(tab, elId) {
    if (typeof token !== "undefined" && !token) { showAuth(); return; }
    openDrawer(tab);
    if (elId) scrollToTool($(elId));
  }

  /* ---------- all-15 tool index (3.0.0: + terpene/menu, COA, soundscapes) ---------- */
  var TOOLS15 = [
    ["🍬 Edible timer", "toolkit", "edibleClock"],
    ["🫁 Box breathing", "toolkit", "breathBall"],
    ["🌙 Wind-down", "session", "wdStart"],
    ["🎧 Playlists", "toolkit", "playlistList"],
    ["🎰 Roulette", "toolkit", "rouletteSpin"],
    ["🌿 Sesh card", "social", "cardMake"],
    ["✨ Daily art", "create", "dailyArt"],
    ["⚔️ Strain battle", "social", "battleGo"],
    ["🫂 Ground Me", "toolkit", "groundMeTool"],
    ["📈 Onset sim", "toolkit", "simTool"],
    ["🫙 Cure", "toolkit", "cureTool"],
    ["♨️ Vape & dab", "toolkit", "vapeTool"],
    ["🧬 Terpene & menu", "toolkit", "terpTool"],
    ["🔬 COA scanner", "toolkit", "coaTool"],
    ["🎵 Soundscapes", "toolkit", "soundTool"]
  ];
  function buildToolIndex() {
    var wrap = $("toolIndexBtns");
    if (!wrap || wrap.childNodes.length) return;
    TOOLS15.forEach(function (t) {
      var b = document.createElement("button");
      b.className = "btn small ghost"; b.textContent = t[0];
      b.onclick = function () {
        $("toolIndexState").textContent = "Opening " + t[0] + "…";
        goPane(t[1], t[2]);
      };
      wrap.appendChild(b);
    });
  }

  /* ---------- Vibe Dial ---------- */
  var dialRotation = 0, dialDrag = null;
  function paintDial(i) {
    var dial = $("vibeDial");
    if (!dial || !VIBES[i]) return;
    dialRotation = rotationForSelection(dialRotation, i, VIBES.length);
    $("dialNeedle").style.transform =
      "rotate(" + (dialRotation + 180) + "deg)";
    $("dialLabel").textContent = VIBES[i].e + " " + VIBES[i].n;
    dial.setAttribute("aria-valuenow", String(i));
    dial.setAttribute("aria-valuetext", VIBES[i].n);
  }
  function dialPick(i) {
    i = steppedDetent(i, 0, VIBES.length);
    if (i === vibeIdx) { paintDial(i); return; }
    setVibe(i); // real vibe setting: persona, hue, status, sync
    paintDial(i);
  }
  function wireDial() {
    var dial = $("vibeDial");
    if (!dial) return;
    paintDial(vibeIdx);
    $("dialPrev").onclick = function () {
      dialPick(steppedDetent(vibeIdx, -1, VIBES.length));
    };
    $("dialNext").onclick = function () {
      dialPick(steppedDetent(vibeIdx, 1, VIBES.length));
    };
    dial.addEventListener("keydown", function (e) {
      var i = null;
      if (e.key === "ArrowRight" || e.key === "ArrowUp")
        i = steppedDetent(vibeIdx, 1, VIBES.length);
      else if (e.key === "ArrowLeft" || e.key === "ArrowDown")
        i = steppedDetent(vibeIdx, -1, VIBES.length);
      else if (e.key === "Home") i = 0;
      else if (e.key === "End") i = VIBES.length - 1;
      if (i !== null) { e.preventDefault(); dialPick(i); }
    });
    function angleOf(e) {
      var r = dial.getBoundingClientRect();
      return Math.atan2(e.clientY - (r.top + r.height / 2),
        e.clientX - (r.left + r.width / 2)) * 180 / Math.PI;
    }
    dial.addEventListener("pointerdown", function (e) {
      dialDrag = { angle: angleOf(e), moved: 0, at: Date.now() };
      try { dial.setPointerCapture(e.pointerId); } catch (err) { /* tap still works */ }
    });
    dial.addEventListener("pointermove", function (e) {
      if (!dialDrag) return;
      var a = angleOf(e);
      var delta = normalizeDeg(a - dialDrag.angle);
      if (delta > 180) delta -= 360;
      dialDrag.angle = a;
      dialDrag.moved += Math.abs(delta);
      dialRotation += delta;
      $("dialNeedle").style.transform =
        "rotate(" + (dialRotation + 180) + "deg)";
      var near = nearestDetent(dialRotation, VIBES.length);
      $("dialLabel").textContent = VIBES[near].e + " " + VIBES[near].n;
    });
    function endDrag() {
      if (!dialDrag) return;
      var wasTap = dialDrag.moved < 8 && Date.now() - dialDrag.at < 400;
      dialDrag = null;
      if (wasTap) dialPick(steppedDetent(vibeIdx, 1, VIBES.length));
      else dialPick(nearestDetent(dialRotation, VIBES.length));
    }
    dial.addEventListener("pointerup", endDrag);
    dial.addEventListener("pointercancel", function () {
      dialDrag = null; paintDial(vibeIdx);
    });
  }

  /* ---------- showcase theme swatches ---------- */
  var THEMES = [
    ["midnight", "Midnight"], ["daylight", "Daylight"],
    ["lounge", "Lounge"], ["study", "Study"],
    ["dark", "Dark classic"], ["oled", "OLED"],
    ["light", "Light classic"], ["system", "System"]
  ];
  function paintThemeSwatches() {
    var wrap = $("themeSwatches");
    if (!wrap) return;
    var cur = normalizeColorMode(
      (settings && settings.colorMode) || store.get("theme", "midnight"));
    wrap.querySelectorAll(".swatch").forEach(function (b) {
      b.setAttribute("aria-pressed",
        String(b.getAttribute("data-theme-pick") === cur));
    });
  }
  function buildThemeSwatches() {
    var wrap = $("themeSwatches");
    if (!wrap || wrap.childNodes.length) return;
    THEMES.forEach(function (t) {
      var b = document.createElement("button");
      b.className = "swatch";
      b.setAttribute("data-theme-pick", t[0]);
      b.setAttribute("aria-pressed", "false");
      var dot = document.createElement("span");
      dot.className = "dot dot-" + t[0];
      b.appendChild(dot);
      b.appendChild(document.createTextNode(t[1]));
      b.onclick = async function () {
        store.set("theme", t[0]);
        paintTheme();
        var sel = $("setColor");
        if (sel) sel.value = t[0];
        paintThemeSwatches();
        $("themeState").textContent = t[1] + " theme on — saving…";
        var tz = deviceTimeZone();
        var res = await syncSettingsPatch(
          { settings: Object.assign({ colorMode: t[0] },
            tz ? { timezone: tz } : {}) }, { toast: false });
        $("themeState").textContent = res.ok
          ? t[1] + " theme saved and synced with the app. 🌿"
          : res.legacy
            ? t[1] + " theme is on here; the showcase name will sync when the server updates."
            : t[1] + " theme is on here; sync failed and will retry.";
      };
      wrap.appendChild(b);
    });
    paintThemeSwatches();
  }

  /* ---------- lounge (2.5D projected room) ---------- */
  var lounge = {
    open: false, yaw: 0, pitch: 0, drag: null, hits: [],
    intensity: store.get("loungeIntensity", null) ||
      (reducedMotion ? "lite" : "full"),
    raf: null, swayT: 0
  };
  var LOUNGE_OBJECTS = [
    { id: "stash", label: "🫙 Stash jar", x: -2.2, y: 0.4, z: 4.2, kind: "jar" },
    { id: "toolkit", label: "🧰 Toolkit box", x: 2.2, y: 0.7, z: 4.4, kind: "box" },
    { id: "vinyl", label: "🎧 Vinyl", x: -1.1, y: -0.9, z: 5.2, kind: "disc" },
    { id: "easel", label: "🎨 Easel", x: 1.2, y: -0.5, z: 5.4, kind: "easel" },
    { id: "clock", label: "🕘 Sesh clock", x: 0, y: -1.5, z: 6.0, kind: "clock" }
  ];
  function loungeGo(id) {
    var routes = {
      stash: ["session", "stashList"], toolkit: ["toolkit", "toolIndex"],
      vinyl: ["toolkit", "playlistList"], easel: ["create", "dailyArt"],
      clock: ["session", "seshState"]
    };
    var r = routes[id];
    if (!r) return;
    $("loungeState").textContent = "Opening " + id + "…";
    goPane(r[0], r[1]);
  }
  function cssVar(name, fallback) {
    try {
      var v = getComputedStyle(document.documentElement)
        .getPropertyValue(name).trim();
      return v || fallback;
    } catch (e) { return fallback; }
  }
  function drawLounge() {
    var cv = $("loungeCanvas");
    if (!cv) return;
    var cx = cv.getContext("2d");
    var W = cv.width, H = cv.height;
    var accent = cssVar("--a", "#16c768"), gold = cssVar("--gold", "#f5c542");
    var text = cssVar("--text", "#eef5ef"), mute = cssVar("--mute", "#9fb0a3");
    var sway = lounge.intensity === "full" && !reducedMotion
      ? Math.sin(lounge.swayT / 2400) * 0.05 : 0;
    var yaw = lounge.intensity === "off" ? 0 : lounge.yaw + sway;
    var pitch = lounge.intensity === "off" ? 0 : lounge.pitch;
    function project(x, y, z) {
      var cy = Math.cos(yaw), sy = Math.sin(yaw);
      var rx = x * cy - (z - 5) * sy, rz = x * sy + (z - 5) * cy + 5;
      var s = 300 / Math.max(1.2, rz);
      return {
        x: W / 2 + rx * s, y: H / 2 + (y + pitch * 2) * s,
        s: s, z: rz
      };
    }
    // Room: back wall + floor in forest/cream/brown (no blue/purple).
    var grad = cx.createLinearGradient(0, 0, 0, H);
    grad.addColorStop(0, "#1e3527"); grad.addColorStop(0.62, "#14261c");
    grad.addColorStop(0.63, "#3a2a16"); grad.addColorStop(1, "#241a0d");
    cx.fillStyle = grad; cx.fillRect(0, 0, W, H);
    cx.strokeStyle = "rgba(245,197,66,.35)"; cx.lineWidth = 2;
    var corners = [[-3.4, -2.2, 6.4], [3.4, -2.2, 6.4],
      [3.4, 1.8, 6.4], [-3.4, 1.8, 6.4]];
    cx.beginPath();
    corners.forEach(function (c, i) {
      var p = project(c[0], c[1], c[2]);
      if (i === 0) cx.moveTo(p.x, p.y); else cx.lineTo(p.x, p.y);
    });
    cx.closePath(); cx.stroke();
    // Rug
    var rug = [[-2, 1.7, 3.2], [2, 1.7, 3.2], [2.6, 1.7, 6.2], [-2.6, 1.7, 6.2]];
    cx.fillStyle = "rgba(232,176,74,.18)";
    cx.beginPath();
    rug.forEach(function (c, i) {
      var p = project(c[0], c[1], c[2]);
      if (i === 0) cx.moveTo(p.x, p.y); else cx.lineTo(p.x, p.y);
    });
    cx.closePath(); cx.fill();
    // Objects, far to near.
    lounge.hits = [];
    var objs = LOUNGE_OBJECTS.map(function (o) {
      return { o: o, p: project(o.x, o.y, o.z) };
    }).sort(function (a, b) { return b.p.z - a.p.z; });
    objs.forEach(function (entry) {
      var o = entry.o, p = entry.p, s = p.s;
      var w = 0.95 * s, h = 1.15 * s;
      cx.save();
      cx.translate(p.x, p.y);
      if (o.kind === "jar") {
        cx.fillStyle = "rgba(22,199,104,.28)";
        cx.strokeStyle = accent; cx.lineWidth = 3;
        cx.beginPath(); cx.roundRect(-w / 2, -h / 2, w, h, 14);
        cx.fill(); cx.stroke();
        cx.fillStyle = gold; cx.fillRect(-w / 2, -h / 2 - 10, w, 12);
        cx.fillStyle = accent;
        cx.beginPath(); cx.ellipse(0, h / 6, w / 3, h / 3.4, 0, 0, 6.29);
        cx.fill();
      } else if (o.kind === "box") {
        cx.fillStyle = "#5a3d1c"; cx.strokeStyle = gold; cx.lineWidth = 3;
        cx.beginPath(); cx.roundRect(-w / 2, -h / 3, w, h * 0.72, 10);
        cx.fill(); cx.stroke();
        cx.strokeStyle = accent;
        cx.beginPath(); cx.moveTo(-w / 4, -h / 3);
        cx.quadraticCurveTo(0, -h * 0.85, w / 4, -h / 3); cx.stroke();
        cx.fillStyle = gold; cx.fillRect(-9, -4, 18, 16);
      } else if (o.kind === "disc") {
        cx.fillStyle = "#17130d"; cx.strokeStyle = gold; cx.lineWidth = 3;
        cx.beginPath(); cx.arc(0, 0, w / 1.7, 0, 6.29); cx.fill(); cx.stroke();
        cx.fillStyle = accent;
        cx.beginPath(); cx.arc(0, 0, w / 5, 0, 6.29); cx.fill();
      } else if (o.kind === "easel") {
        cx.strokeStyle = "#8a5a2b"; cx.lineWidth = 5;
        cx.beginPath();
        cx.moveTo(0, -h / 1.6); cx.lineTo(-w / 2, h / 2);
        cx.moveTo(0, -h / 1.6); cx.lineTo(w / 2, h / 2); cx.stroke();
        cx.fillStyle = "#f7f4ec"; cx.strokeStyle = gold; cx.lineWidth = 3;
        cx.fillRect(-w / 2.4, -h / 2.2, w / 1.2, h / 1.5);
        cx.strokeRect(-w / 2.4, -h / 2.2, w / 1.2, h / 1.5);
        cx.fillStyle = accent;
        cx.beginPath(); cx.ellipse(0, -h / 12, w / 6, h / 5, 0, 0, 6.29);
        cx.fill();
      } else { // clock
        cx.fillStyle = "#f7f4ec"; cx.strokeStyle = gold; cx.lineWidth = 4;
        cx.beginPath(); cx.arc(0, 0, w / 1.8, 0, 6.29); cx.fill(); cx.stroke();
        cx.strokeStyle = "#14261c"; cx.lineWidth = 4; cx.lineCap = "round";
        cx.beginPath(); cx.moveTo(0, 0); cx.lineTo(0, -w / 3);
        cx.moveTo(0, 0); cx.lineTo(w / 4.4, w / 7); cx.stroke();
      }
      cx.restore();
      // Label chip (kept readable on small phones).
      cx.font = "600 21px system-ui, sans-serif";
      var tw = cx.measureText(o.label).width + 22;
      var lx = Math.max(4, Math.min(W - tw - 4, p.x - tw / 2));
      var ly = Math.min(H - 34, p.y + h / 2 + 8);
      cx.fillStyle = "rgba(10,20,12,.82)";
      cx.beginPath(); cx.roundRect(lx, ly, tw, 30, 15); cx.fill();
      cx.strokeStyle = accent; cx.lineWidth = 1.5; cx.stroke();
      cx.fillStyle = text; cx.textAlign = "center";
      cx.fillText(o.label, lx + tw / 2, ly + 21);
      lounge.hits.push({
        id: o.id, x: Math.min(p.x - w / 2, lx), y: p.y - h / 2 - 14,
        w: Math.max(w, tw), h: h + 52
      });
    });
    cx.fillStyle = mute; cx.font = "15px system-ui, sans-serif";
    cx.textAlign = "left";
    cx.fillText(lounge.intensity === "off"
      ? "Motion off — tap an object or use the buttons."
      : "Drag to look around · tap an object", 12, 24);
  }
  function loungeLoop(t) {
    if (!lounge.open) { lounge.raf = null; return; }
    lounge.swayT = t || 0;
    drawLounge();
    if (lounge.intensity === "full" && !reducedMotion)
      lounge.raf = requestAnimationFrame(loungeLoop);
    else lounge.raf = null;
  }
  if (typeof CanvasRenderingContext2D !== "undefined" &&
      !CanvasRenderingContext2D.prototype.roundRect) {
    CanvasRenderingContext2D.prototype.roundRect = function (x, y, w, h) {
      this.rect(x, y, w, h); return this;
    };
  }
  function wireLounge() {
    var panel = $("loungePanel"), cv = $("loungeCanvas");
    if (!panel || !cv) return;
    var sel = $("loungeIntensity");
    sel.value = lounge.intensity;
    sel.onchange = function () {
      lounge.intensity = sel.value;
      store.set("loungeIntensity", sel.value);
      $("loungeState").textContent = sel.value === "off"
        ? "Lounge motion off — objects and buttons still work."
        : "Lounge motion: " + sel.value + ".";
      drawLounge();
      if (lounge.open && sel.value === "full" && !lounge.raf)
        lounge.raf = requestAnimationFrame(loungeLoop);
    };
    $("loungeToggle").onclick = function () {
      lounge.open = !lounge.open;
      panel.hidden = !lounge.open;
      $("loungeToggle").setAttribute("aria-expanded", String(lounge.open));
      if (lounge.open) {
        drawLounge();
        if (lounge.intensity === "full" && !reducedMotion && !lounge.raf)
          lounge.raf = requestAnimationFrame(loungeLoop);
        $("loungeState").textContent =
          "Drag to look around — tap a labeled object, or use the buttons below.";
      } else if (lounge.raf) {
        cancelAnimationFrame(lounge.raf); lounge.raf = null;
      }
    };
    document.querySelectorAll("[data-lounge-go]").forEach(function (b) {
      b.onclick = function () { loungeGo(b.getAttribute("data-lounge-go")); };
    });
    function pos(e) {
      var r = cv.getBoundingClientRect();
      return {
        x: (e.clientX - r.left) * cv.width / r.width,
        y: (e.clientY - r.top) * cv.height / r.height
      };
    }
    cv.addEventListener("pointerdown", function (e) {
      lounge.drag = { x: e.clientX, y: e.clientY, moved: 0, p: pos(e) };
      try { cv.setPointerCapture(e.pointerId); } catch (err) { /* tap still works */ }
    });
    cv.addEventListener("pointermove", function (e) {
      if (!lounge.drag || lounge.intensity === "off") return;
      var dx = e.clientX - lounge.drag.x, dy = e.clientY - lounge.drag.y;
      lounge.drag.moved += Math.abs(dx) + Math.abs(dy);
      lounge.drag.x = e.clientX; lounge.drag.y = e.clientY;
      lounge.yaw = Math.max(-0.65, Math.min(0.65, lounge.yaw + dx * 0.004));
      lounge.pitch = Math.max(-0.35, Math.min(0.35, lounge.pitch + dy * 0.002));
      if (!lounge.raf) drawLounge();
    });
    cv.addEventListener("pointerup", function (e) {
      if (!lounge.drag) return;
      var wasTap = lounge.drag.moved < 8;
      var p = pos(e);
      lounge.drag = null;
      if (!wasTap) return;
      var hit = lounge.hits.slice().reverse().find(function (h) {
        return p.x >= h.x && p.x <= h.x + h.w &&
          p.y >= h.y && p.y <= h.y + h.h;
      });
      if (hit) loungeGo(hit.id);
      else $("loungeState").textContent =
        "Nothing there — tap a labeled object, or use the buttons below.";
    });
    cv.addEventListener("pointercancel", function () { lounge.drag = null; });
  }

  /* ---------- vape & dab timer ---------- */
  var vape = {
    steps: normalizeVapeSteps(store.get("vapeSteps", [160, 180, 200])),
    idx: 0, timer: null, endsAt: 0, running: false,
    dabTimer: null, dabPhase: "idle", dabEndsAt: 0
  };
  if (!vape.steps.length) vape.steps = [160, 180, 200];
  function beep(freq) {
    try {
      var AC = window.AudioContext || window.webkitAudioContext;
      if (!AC) return;
      var ctx = beep._ctx || (beep._ctx = new AC());
      var o = ctx.createOscillator(), g = ctx.createGain();
      o.type = "sine"; o.frequency.value = freq || 880;
      g.gain.setValueAtTime(0.12, ctx.currentTime);
      g.gain.exponentialRampToValueAtTime(0.001, ctx.currentTime + 0.5);
      o.connect(g); g.connect(ctx.destination);
      o.start(); o.stop(ctx.currentTime + 0.55);
    } catch (e) { /* status text still announces the step */ }
  }
  function paintVapeSteps() {
    var wrap = $("vapeSteps");
    if (!wrap) return;
    wrap.innerHTML = "";
    vape.steps.forEach(function (c, i) {
      var b = document.createElement("button");
      b.className = "btn small " + (i === vape.idx ? "" : "ghost");
      b.textContent = tempLabel(c);
      b.setAttribute("aria-pressed", String(i === vape.idx));
      b.onclick = function () {
        stopVapeTimer();
        vape.idx = i;
        paintVapeSteps();
        $("vapeClock").textContent = "Step " + (i + 1) + " of " +
          vape.steps.length + " · " + tempLabel(c);
        $("vapeState").textContent = "Step selected. Start the timer when your vape is at temp.";
      };
      wrap.appendChild(b);
    });
  }
  function stopVapeTimer() {
    if (vape.timer) clearInterval(vape.timer);
    vape.timer = null; vape.running = false;
    var btn = $("vapeStepToggle");
    if (btn) btn.textContent = "Start step timer";
  }
  function vapeTick() {
    var left = Math.max(0, Math.ceil((vape.endsAt - Date.now()) / 1000));
    $("vapeClock").textContent = "Step " + (vape.idx + 1) + " of " +
      vape.steps.length + " · " + tempLabel(vape.steps[vape.idx]) +
      " · " + left + "s";
    if (left > 0) return;
    if ($("vapeSound").checked) beep(880);
    if (vape.idx < vape.steps.length - 1) {
      vape.idx += 1;
      paintVapeSteps();
      vape.endsAt = Date.now() +
        Math.max(10, Number($("vapeStepSecs").value) || 60) * 1000;
      $("vapeState").textContent = "Next step: " +
        tempLabel(vape.steps[vape.idx]) + ". Nice and slow wins.";
      vapeTick();
    } else {
      stopVapeTimer();
      $("vapeClock").textContent = "Temp steps complete 🌿";
      $("vapeState").textContent = "Temp steps complete. Nice and slow wins.";
    }
  }
  function dabTick() {
    var left = Math.max(0, Math.ceil((vape.dabEndsAt - Date.now()) / 1000));
    if (vape.dabPhase === "heat")
      $("vapeClock").textContent = "🔥 Heating… " + left + "s";
    else if (vape.dabPhase === "cool")
      $("vapeClock").textContent = "🌡️ Cooling… " + left + "s";
    if (left > 0) return;
    if ($("vapeSound").checked) beep(660);
    if (vape.dabPhase === "heat") {
      vape.dabPhase = "cool";
      vape.dabEndsAt = Date.now() +
        Math.max(5, Number($("dabCoolSecs").value) || 60) * 1000;
      $("vapeState").textContent = "Heat done — cooling. Lower temps are typically described as more flavour-forward; anecdotal, your call.";
      dabTick();
    } else {
      vape.dabPhase = "ready";
      clearInterval(vape.dabTimer); vape.dabTimer = null;
      $("vapeClock").textContent = "Dab ready — go easy, start low 🌿";
      $("vapeState").textContent = "Dab ready. Start low; you can always take more later, not less.";
      $("dabToggle").textContent = "Start heat";
    }
  }
  function wireVape() {
    if (!$("vapeTool")) return;
    paintVapeSteps();
    $("vapeClock").textContent = "Step 1 of " + vape.steps.length +
      " · " + tempLabel(vape.steps[0]);
    $("vapeAddTemp").onclick = function () {
      var v = Math.round(Number($("vapeNewTemp").value));
      if (!isFinite(v) || v < 120 || v > 230) {
        $("vapeState").textContent = "Temp steps run 120–230°C — enter a step in that range.";
        return;
      }
      vape.steps = normalizeVapeSteps(vape.steps.concat([v]));
      store.set("vapeSteps", vape.steps);
      vape.idx = vape.steps.indexOf(v);
      $("vapeNewTemp").value = "";
      paintVapeSteps();
      $("vapeState").textContent = tempLabel(v) + " added and saved on this device.";
    };
    $("vapeStepToggle").onclick = function () {
      if (vape.running) {
        stopVapeTimer();
        $("vapeState").textContent = "Step timer stopped.";
        return;
      }
      vape.running = true;
      vape.endsAt = Date.now() +
        Math.max(10, Number($("vapeStepSecs").value) || 60) * 1000;
      $("vapeStepToggle").textContent = "Stop step timer";
      $("vapeState").textContent = "Step timer running at " +
        tempLabel(vape.steps[vape.idx]) + ".";
      vapeTick();
      vape.timer = setInterval(vapeTick, 250);
    };
    $("dabToggle").onclick = function () {
      if (vape.dabPhase === "heat" || vape.dabPhase === "cool") {
        clearInterval(vape.dabTimer); vape.dabTimer = null;
        vape.dabPhase = "idle";
        $("dabToggle").textContent = "Start heat";
        $("vapeClock").textContent = "Dab timer stopped";
        $("vapeState").textContent = "Dab timer stopped — nothing is heating on a timer now.";
        return;
      }
      vape.dabPhase = "heat";
      vape.dabEndsAt = Date.now() +
        Math.max(5, Number($("dabHeatSecs").value) || 45) * 1000;
      $("dabToggle").textContent = "Stop dab timer";
      $("vapeState").textContent = "Heating — stay with it, hot surfaces burn.";
      dabTick();
      vape.dabTimer = setInterval(dabTick, 250);
    };
  }

  /* ---------- cure tracker ---------- */
  function cureLocal() { return store.get("cureLocal", {}) || {}; }
  function paintCureStash() {
    var sel = $("cureStash");
    if (!sel) return;
    var cur = sel.value;
    sel.innerHTML = "";
    if (!stashItems.length) {
      var o = document.createElement("option");
      o.value = ""; o.textContent = "No stash items yet — add one in Session";
      sel.appendChild(o);
      return;
    }
    stashItems.forEach(function (item) {
      var o = document.createElement("option");
      o.value = item.id;
      o.textContent = item.strain_name + " (" + item.grams + "g)";
      sel.appendChild(o);
    });
    if (cur && stashItems.some(function (i) { return String(i.id) === cur; }))
      sel.value = cur;
  }
  function cureEntryRow(entry, local) {
    var row = document.createElement("div");
    row.className = "item";
    var main = document.createElement("div");
    main.className = "grow";
    var when = entry.createdAt || entry.created_at || "";
    var date = when ? new Date(when).toLocaleString() : "";
    main.innerHTML = "<div class='t'>" +
      esc(entry.humidityPercent != null
        ? entry.humidityPercent + "% RH" : "Humidity not logged") +
      (entry.burped ? " · burped" : "") + (local ? " · on this device" : "") +
      "</div><div class='s'>" + esc(date) +
      (entry.note ? " — " + esc(entry.note) : "") + "</div>";
    var del = document.createElement("button");
    del.className = "ib"; del.textContent = "✕";
    del.setAttribute("aria-label", "Delete cure entry");
    del.onclick = async function () {
      if (!confirm("Delete this cure check-in?")) return;
      try {
        if (local) {
          var all = cureLocal();
          var key = String($("cureStash").value);
          all[key] = (all[key] || []).filter(function (e) {
            return e.id !== entry.id;
          });
          store.set("cureLocal", all);
        } else {
          await api("/v1/cure/" + encodeURIComponent(entry.id),
            { method: "DELETE" });
        }
        $("cureState").textContent = "Cure check-in deleted.";
        loadCure();
      } catch (err) {
        $("cureState").textContent = "Couldn't delete: " + err.message;
      }
    };
    row.append(main, del);
    return row;
  }
  async function loadCure() {
    var sel = $("cureStash");
    if (!sel) return;
    paintCureStash();
    var id = sel.value;
    var list = $("cureList");
    list.innerHTML = "";
    if (!id) {
      $("cureState").textContent =
        "Add a stash item in Session first, then log burps here.";
      return;
    }
    var localEntries = (cureLocal()[String(id)] || []).slice();
    var serverEntries = [], serverNote = "";
    if (token) {
      try {
        var data = await api("/v1/cure?stashItemId=" + encodeURIComponent(id));
        serverEntries = data.entries || [];
      } catch (err) {
        serverNote = err.status === 404
          ? "Cure sync needs the updated server — showing check-ins saved on this device."
          : "Couldn't load synced cure log: " + err.message +
            " Showing this device's check-ins.";
      }
    }
    var all = serverEntries.map(function (e) { return [e, false]; })
      .concat(localEntries.map(function (e) { return [e, true]; }))
      .sort(function (a, b) {
        return String(b[0].createdAt || "").localeCompare(
          String(a[0].createdAt || ""));
      });
    if (!all.length) {
      list.innerHTML = "<div class='sub'>No cure check-ins yet for this jar.</div>";
    } else {
      all.forEach(function (pair) {
        list.appendChild(cureEntryRow(pair[0], pair[1]));
      });
    }
    var latest = all.length ? all[0][0] : null;
    $("cureState").textContent =
      (serverNote ? serverNote + " " : "") +
      humidityStatus(latest ? latest.humidityPercent : null);
  }
  function wireCure() {
    if (!$("cureTool")) return;
    $("cureRefresh").onclick = async function () {
      $("cureState").textContent = "Refreshing stash + cure log…";
      if (token) await refreshStash();
      loadCure();
    };
    $("cureStash").onchange = loadCure;
    $("cureAdd").onclick = async function () {
      var id = $("cureStash").value;
      if (!id) {
        $("cureState").textContent = "Pick a stash item first — add one in Session if the list is empty.";
        return;
      }
      var humRaw = $("cureHumidity").value;
      var hum = humRaw === "" ? null : Number(humRaw);
      if (hum !== null && (!isFinite(hum) || hum < 0 || hum > 100)) {
        $("cureState").textContent = "Humidity runs 0–100% RH — check that number.";
        return;
      }
      var entry = {
        stashItemId: id, humidityPercent: hum,
        note: $("cureNote").value.trim().slice(0, 200),
        burped: $("cureBurped").checked
      };
      $("cureAdd").disabled = true;
      $("cureState").textContent = "Saving cure check-in…";
      try {
        if (!token) throw Object.assign(
          new Error("Sign in to sync cure check-ins."), { status: 401 });
        await api("/v1/cure", { body: entry });
        $("cureState").textContent = "Cure check-in saved and synced. 🫙 " +
          humidityStatus(hum);
      } catch (err) {
        // Never lose the check-in: keep it on this device, say so.
        var all = cureLocal();
        var key = String(id);
        all[key] = all[key] || [];
        all[key].push(Object.assign({}, entry, {
          id: "local-" + Date.now(),
          createdAt: new Date().toISOString()
        }));
        store.set("cureLocal", all);
        $("cureState").textContent = (err.status === 404
          ? "Cure sync needs the updated server, so this check-in is saved on this device only. "
          : "Couldn't sync (" + err.message + ") — saved on this device only. ") +
          humidityStatus(hum);
      }
      $("cureNote").value = "";
      $("cureAdd").disabled = false;
      loadCure();
    };
  }

  /* ---------- COA lookup ---------- */
  var coaSource = "";
  function fillCoaForm(x, sourceLabel) {
    $("coaForm").hidden = false;
    $("coaStrain").value = x.strain || "";
    $("coaThc").value = x.thcPercent != null ? x.thcPercent : "";
    $("coaCbd").value = x.cbdPercent != null ? x.cbdPercent : "";
    $("coaTerpenes").value = (x.terpenes || []).join(", ");
    var meta = [];
    if (x.batch) meta.push("Batch " + x.batch);
    if (x.labName) meta.push(x.labName);
    if (x.testDate) meta.push("Tested " + x.testDate);
    $("coaMeta").textContent = (meta.length ? meta.join(" · ") + ". " : "") +
      "Check every field against the package — nothing is saved until you confirm below.";
    coaSource = sourceLabel;
  }
  function coaFields() {
    return {
      strain: $("coaStrain").value.trim(),
      thc: numOrNull($("coaThc").value),
      cbd: numOrNull($("coaCbd").value),
      terpenes: terpList($("coaTerpenes").value)
    };
  }
  function wireCoa() {
    if (!$("coaTool")) return;
    $("coaFetch").onclick = async function () {
      var v = validateCoaUrlClient($("coaUrl").value);
      if (!v.ok) { $("coaState").textContent = v.error; return; }
      if (!token) { showAuth(); return; }
      // Destination confirm before any fetch (hard rule).
      if (!confirm("Fetch this COA page?\n\nDestination: " + v.host +
          "\n" + v.url + "\n\nSeshBud's server (seshbud-api.vercel.app) will read that page and send back the extracted fields. Nothing is saved until you confirm them."))
        { $("coaState").textContent = "Fetch cancelled — nothing was sent."; return; }
      $("coaFetch").disabled = true;
      $("coaState").textContent = "Fetching COA from " + v.host + "…";
      try {
        var data = await api("/v1/coa/fetch", { body: { url: v.url } });
        var x = data.extraction || {};
        var kind = data.sourceKind
          ? " (" + String(data.sourceKind).toUpperCase() + ")" : "";
        if (data.extractedText)
          $("coaText").value = String(data.extractedText).slice(0, 20000);
        if (data.manualEntry) {
          $("coaState").textContent = (data.code === "coa_pdf_no_text"
            ? "That COA is a scanned PDF with no readable text, so nothing could be extracted automatically."
            : data.message ||
              "That COA page couldn't be read automatically.") +
            (data.extractedText
              ? " The extracted text is in the box below — parse it or fill the fields in by hand."
              : " Paste the COA text below instead, or fill the fields in by hand.");
          fillCoaForm(x, "manual");
        } else {
          fillCoaForm(x, data.sourceUrl || v.url);
          $("coaState").textContent =
            "COA read from " + v.host + kind +
            " — check the fields, then confirm where to save.";
        }
      } catch (err) {
        $("coaState").textContent = err.status === 404
          ? "COA fetch needs the updated server — this server doesn't support it yet. Paste the COA text below instead; that works right here."
          : "COA fetch failed: " + err.message +
            " Paste the COA text below instead.";
      }
      $("coaFetch").disabled = false;
    };
    $("coaParseText").onclick = function () {
      var text = $("coaText").value.trim();
      if (!text) {
        $("coaState").textContent = "Paste COA text first — it's parsed on this device, nothing is fetched.";
        return;
      }
      var x = parseCoaText(text);
      fillCoaForm(x, "pasted text");
      var found = [x.strain, x.thcPercent, x.cbdPercent]
        .filter(function (v) { return v != null && v !== ""; }).length +
        (x.terpenes.length ? 1 : 0);
      $("coaState").textContent = found
        ? "Parsed on this device — check the fields, then confirm where to save."
        : "Couldn't find strain/THC/CBD/terpenes in that text — fill the fields in by hand below.";
    };
    $("coaToStash").onclick = async function () {
      var f = coaFields();
      if (!f.strain) { $("coaState").textContent = "Strain name is empty — check the COA fields first."; return; }
      if (!confirm("Save " + f.strain + " to your stash with these COA fields?")) return;
      try {
        await api("/v1/stash", { body: {
          strainName: f.strain, grams: 0, type: "flower",
          thcPercent: f.thc, cbdPercent: f.cbd, pricePerGram: null,
          terpenes: f.terpenes
        } });
        $("coaState").textContent = "Saved to stash 🌿 — set its grams in Session when you weigh it.";
        refreshStash();
      } catch (err) {
        $("coaState").textContent = "Couldn't save to stash: " + err.message;
      }
    };
    $("coaToJournal").onclick = async function () {
      var f = coaFields();
      if (!f.strain) { $("coaState").textContent = "Strain name is empty — check the COA fields first."; return; }
      if (!confirm("Save " + f.strain + " to your journal with these COA fields?")) return;
      try {
        await api("/v1/strains", { body: {
          strain: f.strain, effects: "", rating: 3,
          notes: "From COA lookup (" + (coaSource || "confirmed in web") +
            ") — update rating after trying.",
          thcPercent: f.thc, cbdPercent: f.cbd, pricePerGram: null,
          terpenes: f.terpenes
        } });
        $("coaState").textContent = "Saved to journal 📓 (3★ placeholder — rate it after your sesh).";
        refreshJournal();
      } catch (err) {
        $("coaState").textContent = "Couldn't save to journal: " + err.message;
      }
    };
  }

  /* ---------- terpene fingerprint + menu ranking UI ---------- */
  var lastFingerprint = null;
  async function buildFingerprint() {
    if (token && (!journal.length || !stashItems.length)) {
      await Promise.allSettled([refreshJournal(), refreshStash()]);
    }
    lastFingerprint = terpeneFingerprint(journal, stashItems);
    return lastFingerprint;
  }
  function renderFingerprint(fp) {
    var list = $("terpList");
    list.innerHTML = "";
    if (!fp.terpenes.length) {
      list.innerHTML = "<div class='sub'>No terpene tags yet. Add terpenes to journal entries or stash items, then rebuild.</div>";
      return;
    }
    fp.terpenes.slice(0, 10).forEach(function (t) {
      var row = document.createElement("div");
      row.className = "item";
      var pct = Math.min(100, Math.abs(t.score) * 100);
      row.innerHTML = "<div class='grow'><div class='t'>" + esc(t.name) +
        "</div><div class='s'>" +
        (t.avgRating != null
          ? "avg " + t.avgRating + "★ across " + t.count + " tag(s)"
          : t.count + " stash tag(s), unrated") +
        (t.score < -0.02 ? " · leans away (lower-rated strains)" : "") +
        "</div><div class='gauge'><i></i></div></div>";
      var bar = row.querySelector(".gauge i");
      bar.style.width = pct + "%"; // CSSOM set, CSP-safe
      list.appendChild(row);
    });
  }
  function wireTerp() {
    if (!$("terpTool")) return;
    $("terpBuild").onclick = async function () {
      $("terpState").textContent = "Building fingerprint from your journal + stash…";
      try {
        var fp = await buildFingerprint();
        renderFingerprint(fp);
        $("terpState").textContent = fp.note +
          " Confidence: " + fp.confidence + ".";
      } catch (err) {
        $("terpState").textContent = "Couldn't build fingerprint: " + err.message;
      }
    };
    $("menuRank").onclick = async function () {
      var items = parseMenu($("menuText").value);
      var list = $("menuList");
      list.innerHTML = "";
      if (!items.length) {
        $("menuState").textContent =
          "No menu items found — paste one item per line, like: Gelato — myrcene, caryophyllene — THC 24% — $45";
        return;
      }
      $("menuState").textContent = "Ranking " + items.length +
        " menu item(s) on this device…";
      try {
        var fp = lastFingerprint || await buildFingerprint();
        var ranked = rankMenu(items, fp);
        ranked.forEach(function (r, i) {
          var row = document.createElement("div");
          row.className = "item";
          var bits = [];
          if (r.thcPercent != null) bits.push("THC " + r.thcPercent + "%");
          if (r.cbdPercent != null) bits.push("CBD " + r.cbdPercent + "%");
          if (r.price != null) bits.push("$" + r.price);
          if (r.terpenes.length) bits.push(r.terpenes.join(", "));
          row.innerHTML = "<div class='grow'><div class='t'>" +
            (i + 1) + ". " + esc(r.name) +
            " <span class='badge'>match " +
            Math.round(r.score * 100) + "</span></div>" +
            "<div class='s'>" + esc(bits.join(" · ")) + "</div>" +
            "<div class='s'>" + esc(r.why) + "</div></div>";
          list.appendChild(row);
        });
        $("menuState").textContent = fp.note +
          " Ranking is similarity to your rated history — typical/anecdotal terpene talk, lots of uncertainty, no promised effects. THC % alone doesn't predict how it'll feel.";
      } catch (err) {
        $("menuState").textContent = "Couldn't rank that menu: " + err.message;
      }
    };
  }

  /* ---------- procedural soundscapes (WebAudio) ---------- */
  var sound = {
    ctx: null, master: null, nodes: [], timers: [],
    current: store.get("soundscape", "rain"), playing: false,
    sleepTimer: null
  };
  function noiseBuffer(ctx) {
    if (sound._noise) return sound._noise;
    var len = ctx.sampleRate * 2;
    var buf = ctx.createBuffer(1, len, ctx.sampleRate);
    var data = buf.getChannelData(0);
    var last = 0;
    for (var i = 0; i < len; i++) {
      var white = Math.random() * 2 - 1;
      last = (last + 0.02 * white) / 1.02; // pinkish
      data[i] = last * 3.2;
    }
    sound._noise = buf;
    return buf;
  }
  function soundNode(node) { sound.nodes.push(node); return node; }
  function noiseSource(ctx, type, freq, gainValue, lfoRate, lfoDepth) {
    var src = soundNode(ctx.createBufferSource());
    src.buffer = noiseBuffer(ctx); src.loop = true;
    var filter = soundNode(ctx.createBiquadFilter());
    filter.type = type; filter.frequency.value = freq;
    var g = soundNode(ctx.createGain());
    g.gain.value = gainValue;
    src.connect(filter); filter.connect(g); g.connect(sound.master);
    if (lfoRate) {
      var lfo = soundNode(ctx.createOscillator());
      var lg = soundNode(ctx.createGain());
      lfo.frequency.value = lfoRate; lg.gain.value = lfoDepth;
      lfo.connect(lg); lg.connect(g.gain); lfo.start();
    }
    src.start();
    return g;
  }
  function chirp(ctx, freq, dur, gainValue, type) {
    if (!sound.playing) return;
    var o = ctx.createOscillator(), g = ctx.createGain();
    o.type = type || "sine";
    o.frequency.setValueAtTime(freq, ctx.currentTime);
    o.frequency.exponentialRampToValueAtTime(
      freq * 1.4, ctx.currentTime + dur);
    g.gain.setValueAtTime(0, ctx.currentTime);
    g.gain.linearRampToValueAtTime(gainValue, ctx.currentTime + 0.03);
    g.gain.exponentialRampToValueAtTime(0.001, ctx.currentTime + dur);
    o.connect(g); g.connect(sound.master);
    o.start(); o.stop(ctx.currentTime + dur + 0.05);
  }
  function startSoundscape(id) {
    var AC = window.AudioContext || window.webkitAudioContext;
    if (!AC) {
      $("soundState").textContent =
        "This browser has no WebAudio, so soundscapes can't play here.";
      return false;
    }
    stopSoundscape(true);
    var ctx = sound.ctx || (sound.ctx = new AC());
    if (ctx.state === "suspended") ctx.resume();
    sound.master = ctx.createGain();
    var vol = Math.min(1, Math.max(0,
      Number($("soundVol").value) / 100 || 0.6));
    sound.master.gain.setValueAtTime(0, ctx.currentTime);
    sound.master.gain.linearRampToValueAtTime(
      vol * 0.9, ctx.currentTime + 1.6); // fade in
    sound.master.connect(ctx.destination);
    sound.playing = true;
    sound.current = id;
    store.set("soundscape", id);
    if (id === "rain") {
      noiseSource(ctx, "lowpass", 900, 0.5, 0.07, 0.08);
      noiseSource(ctx, "bandpass", 2600, 0.06, 0.13, 0.02);
    } else if (id === "forest") {
      noiseSource(ctx, "bandpass", 600, 0.22, 0.05, 0.09);
      noiseSource(ctx, "lowpass", 400, 0.18, 0.03, 0.05);
      sound.timers.push(setInterval(function () {
        if (Math.random() < 0.75)
          chirp(ctx, 2400 + Math.random() * 1600, 0.22, 0.035);
      }, 3400));
    } else if (id === "fire") {
      noiseSource(ctx, "lowpass", 420, 0.55, 0.11, 0.12);
      sound.timers.push(setInterval(function () {
        if (Math.random() < 0.8)
          chirp(ctx, 90 + Math.random() * 220, 0.07, 0.16, "triangle");
      }, 420));
    } else if (id === "night") {
      noiseSource(ctx, "lowpass", 500, 0.12, 0.04, 0.04);
      sound.timers.push(setInterval(function () {
        for (var i = 0; i < 3; i++)
          setTimeout(function () { chirp(ctx, 4200, 0.09, 0.012); }, i * 160);
      }, 2600));
    } else { // lofi pad: Am7-ish chord, slow breathing gain
      var filter = soundNode(ctx.createBiquadFilter());
      filter.type = "lowpass"; filter.frequency.value = 900;
      var g = soundNode(ctx.createGain());
      g.gain.value = 0.16;
      filter.connect(g); g.connect(sound.master);
      [220, 261.63, 329.63, 392].forEach(function (f, i) {
        var o = soundNode(ctx.createOscillator());
        o.type = i % 2 ? "sine" : "triangle";
        o.frequency.value = f;
        o.detune.value = (i - 1.5) * 4;
        o.connect(filter); o.start();
      });
      var lfo = soundNode(ctx.createOscillator());
      var lg = soundNode(ctx.createGain());
      lfo.frequency.value = 0.08; lg.gain.value = 0.05;
      lfo.connect(lg); lg.connect(g.gain); lfo.start();
      noiseSource(ctx, "highpass", 5000, 0.012, 0, 0); // vinyl air
    }
    var mins = Number($("soundTimer").value) || 0;
    if (mins > 0) {
      sound.sleepTimer = setTimeout(function () {
        stopSoundscape();
        $("soundState").textContent =
          "Soundscape timer done — faded out. Sleep well 🌙";
      }, mins * 60000);
    }
    paintSoundButtons();
    $("soundToggle").textContent = "Pause";
    var label = (SOUNDSCAPES.find(function (s) {
      return s.id === id;
    }) || {}).label || id;
    $("soundState").textContent = "Playing " + label +
      " — generated on this device" +
      (mins ? ", stops in " + mins + " min." : ".");
    return true;
  }
  function stopSoundscape(immediate) {
    sound.timers.forEach(clearInterval);
    sound.timers = [];
    if (sound.sleepTimer) { clearTimeout(sound.sleepTimer); sound.sleepTimer = null; }
    var nodes = sound.nodes, master = sound.master, ctx = sound.ctx;
    sound.nodes = []; sound.master = null;
    var wasPlaying = sound.playing;
    sound.playing = false;
    function teardown() {
      nodes.forEach(function (n) {
        try { if (n.stop) n.stop(); } catch (e) { /* already stopped */ }
        try { n.disconnect(); } catch (e) { /* already gone */ }
      });
      if (master) { try { master.disconnect(); } catch (e) { /* gone */ } }
    }
    if (master && ctx && wasPlaying && !immediate) {
      master.gain.cancelScheduledValues(ctx.currentTime);
      master.gain.setValueAtTime(master.gain.value, ctx.currentTime);
      master.gain.linearRampToValueAtTime(0, ctx.currentTime + 1.2);
      setTimeout(teardown, 1300); // fade out, then stop cleanly
    } else teardown();
    var btn = $("soundToggle");
    if (btn) btn.textContent = "Play";
    paintSoundButtons();
  }
  function paintSoundButtons() {
    var wrap = $("soundBtns");
    if (!wrap) return;
    wrap.querySelectorAll("[data-sound]").forEach(function (b) {
      var on = b.getAttribute("data-sound") === sound.current;
      b.className = "btn small " + (on ? "" : "ghost");
      b.setAttribute("aria-pressed", String(on));
    });
  }
  function wireSound() {
    var wrap = $("soundBtns");
    if (!wrap || wrap.childNodes.length) return;
    SOUNDSCAPES.forEach(function (s) {
      var b = document.createElement("button");
      b.textContent = s.label;
      b.setAttribute("data-sound", s.id);
      b.onclick = function () {
        sound.current = s.id;
        store.set("soundscape", s.id);
        paintSoundButtons();
        if (sound.playing) startSoundscape(s.id);
        else $("soundState").textContent = s.label + " picked — tap Play.";
      };
      wrap.appendChild(b);
    });
    paintSoundButtons();
    $("soundToggle").onclick = function () {
      if (sound.playing) {
        stopSoundscape();
        $("soundState").textContent = "Soundscape paused.";
      } else startSoundscape(sound.current);
    };
    $("soundVol").oninput = function () {
      if (sound.master && sound.ctx) {
        var vol = Math.min(1, Math.max(0,
          Number($("soundVol").value) / 100 || 0));
        sound.master.gain.setTargetAtTime(
          vol * 0.9, sound.ctx.currentTime, 0.1);
      }
    };
    $("soundTimer").onchange = function () {
      if (sound.playing) startSoundscape(sound.current);
      else $("soundState").textContent = Number($("soundTimer").value)
        ? "Timer set for " + $("soundTimer").value + " min once playing."
        : "Soundscape timer off.";
    };
  }

  /* ---------- email verification ---------- */
  function emailVerifiedOf(user) {
    if (!user) return undefined;
    if (typeof user.emailVerified === "boolean") return user.emailVerified;
    if (typeof user.email_verified === "boolean") return user.email_verified;
    return undefined;
  }
  function paintEmail() {
    var state = $("emailVerifyState"), btn = $("emailVerifyResend");
    if (!state || !btn) return;
    if (!token || !me) {
      state.textContent = "Email verification: sign in to see your status.";
      btn.hidden = true;
      return;
    }
    var v = emailVerifiedOf(me);
    if (v === true) {
      state.textContent = "Email verified ✓ (" + (me.email || "") + ")";
      btn.hidden = true;
    } else if (v === false) {
      state.textContent = "Email not verified yet (" + (me.email || "") +
        "). Optional — no lockout, everything keeps working.";
      btn.hidden = false;
    } else {
      state.textContent =
        "Email verification: checking status… (older servers don't report it; no lockout either way).";
      btn.hidden = false;
      refreshEmailStatus();
    }
  }
  var emailStatusChecked = false;
  async function refreshEmailStatus() {
    if (!token || emailStatusChecked) return;
    if (emailVerifiedOf(me) !== undefined) return;
    emailStatusChecked = true;
    try {
      var data = await api("/v1/auth/email-verification/status");
      var v = emailVerifiedOf(data);
      if (v === undefined && data && typeof data.verified === "boolean")
        v = data.verified;
      if (v === undefined && data && data.user) v = emailVerifiedOf(data.user);
      if (v !== undefined && me) {
        me.emailVerified = v; me.email_verified = v;
        paintEmail();
      }
    } catch (err) {
      // 404 on the old server: paintEmail already says so plainly.
      if (err.status !== 404) {
        var state = $("emailVerifyState");
        if (state) state.textContent =
          "Email verification: couldn't check status (" + err.message +
          "). No lockout either way.";
      }
    }
  }
  function verifyBanner(msg) {
    var b = $("verifyBanner");
    if (!b) { toast(msg); return; }
    b.textContent = msg;
    b.hidden = false;
    clearTimeout(b._h);
    b._h = setTimeout(function () { b.hidden = true; }, 12000);
    b.onclick = function () { b.hidden = true; };
  }
  async function captureVerifyToken() {
    var params;
    try { params = new URLSearchParams(location.search); }
    catch (e) { return; }
    var t = params.get("verify") || params.get("verify_token");
    if (!t) return;
    params.delete("verify");
    params.delete("verify_token");
    var qs = params.toString();
    try {
      history.replaceState(null, "",
        location.pathname + (qs ? "?" + qs : "") + location.hash);
    } catch (e) { /* token still handled below */ }
    verifyBanner("Verifying your email with seshbud-api.vercel.app…");
    try {
      var data = await api("/v1/auth/email-verification/confirm",
        { body: { token: t }, noAuth: true });
      if (me) { me.emailVerified = true; me.email_verified = true; }
      paintEmail();
      verifyBanner(data.message ||
        "Email verified ✓ — thanks! Everything keeps working as before.");
      toast("Email verified ✓");
    } catch (err) {
      verifyBanner(err.status === 404
        ? "Email verification needs the updated server — this server can't confirm the link yet. You're not locked out; request a fresh link after the update."
        : "Couldn't verify that link: " + err.message +
          " It may have expired — resend a fresh one from Settings. You're not locked out.");
    }
  }
  function wireEmail() {
    var btn = $("emailVerifyResend");
    if (!btn) return;
    btn.onclick = async function () {
      if (!token) { showAuth(); return; }
      btn.disabled = true;
      $("emailVerifyState").textContent =
        "Asking seshbud-api.vercel.app to email you a verification link…";
      try {
        var data = await api("/v1/auth/email-verification/request",
          { body: {} });
        $("emailVerifyState").textContent = data.message ||
          "Verification email sent — check your inbox (and spam folder). The link opens this page and confirms automatically.";
      } catch (err) {
        $("emailVerifyState").textContent = err.status === 404
          ? "Email verification needs the updated server — no email was sent, and you're not locked out."
          : err.status === 503
            ? "Verification email isn't set up on this server yet, so nothing was sent. You're not locked out."
            : "Couldn't resend: " + err.message + " You're not locked out.";
      }
      btn.disabled = false;
    };
  }

  /* ---------- hooks + init ---------- */
  window.__stagec = {
    onVibe: function (i) { paintDial(i); },
    onTab: function (name) {
      if (name === "toolkit") { buildToolIndex(); paintCureStash(); }
      if (name === "settings") { paintEmail(); paintThemeSwatches(); }
    },
    onSettings: function () { paintEmail(); paintThemeSwatches(); },
    onBoot: function () {
      paintDial(vibeIdx); paintEmail(); paintThemeSwatches();
      paintCureStash();
    },
    onSignOut: function () {
      stopSoundscape(true);
      stopVapeTimer();
      if (vape.dabTimer) { clearInterval(vape.dabTimer); vape.dabTimer = null; }
      vape.dabPhase = "idle";
      lastFingerprint = null;
      emailStatusChecked = false;
      paintEmail();
    }
  };
  buildToolIndex();
  wireDial();
  buildThemeSwatches();
  wireLounge();
  wireVape();
  wireCure();
  wireCoa();
  wireTerp();
  wireSound();
  wireEmail();
  paintEmail();
  captureVerifyToken();
})();
