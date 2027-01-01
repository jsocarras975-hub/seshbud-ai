"use strict";
const API = "https://seshbud-api.vercel.app";
const $ = id => document.getElementById(id);
const root = document.documentElement;
const store = {
  get(k, d) { try { const v = localStorage.getItem("sbw_" + k); return v === null ? d : JSON.parse(v); } catch { return d; } },
  set(k, v) { try { localStorage.setItem("sbw_" + k, JSON.stringify(v)); } catch {} },
  del(k) { try { localStorage.removeItem("sbw_" + k); } catch {} }
};
let token = store.get("token", null);
let me = null, conversationId = store.get("conversationId", null);
let activeSesh = null, seshData = null, stashItems = [], journal = [], doses30 = [];
let sending = false;
let settings = store.get("settingsCache", {}) || {};

const VIBES = [
  { n: "Chill", e: "🌿", h: 140, persona: "chill", g: "Easy does it. We're keeping this one mellow. What's the plan, friend?" },
  { n: "Creative", e: "🎨", h: 45, persona: "classic", g: "Ooh, creative mode. Let's chase some ideas. Music, art, or a wild shower thought?" },
  { n: "Munchies", e: "🍕", h: 32, persona: "comedian", g: "The munchies have entered the chat. Sweet, salty, or both? Be honest." },
  { n: "Sleepy", e: "🌙", h: 18, persona: "chill", g: "Winding down. Lights low, pace slow. Want the wind-down mode from the Session panel?" },
  { n: "Social", e: "🫂", h: 8, persona: "comedian", g: "Party's on. Want game ideas, a vibe check for the group, or a host checklist?" }
];
let vibeIdx = Math.min(VIBES.length - 1, Math.max(0, store.get("vibe", 0)));
const vibe = () => VIBES[vibeIdx];

function toast(msg) {
  const t = $("toast"); t.textContent = msg; t.classList.add("show");
  clearTimeout(t._h); t._h = setTimeout(() => t.classList.remove("show"), 3400);
}
function esc(s) { return String(s ?? "").replace(/[&<>"']/g, c => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" }[c])); }
function mdLite(text) {
  const lines = esc(text).split("\n").map(line => {
    let l = line.replace(/\*\*([^*]+)\*\*/g, "<strong>$1</strong>");
    if (/^\s*[-•*]\s+/.test(l)) l = "• " + l.replace(/^\s*[-•*]\s+/, "");
    if (/^#{1,3}\s+/.test(l)) l = "<strong>" + l.replace(/^#{1,3}\s+/, "") + "</strong>";
    return l;
  });
  return lines.join("<br>");
}

async function api(path, opts = {}) {
  const headers = { ...(opts.body !== undefined ? { "Content-Type": "application/json" } : {}), ...(opts.headers || {}) };
  if (token && !opts.noAuth) headers.Authorization = "Bearer " + token;
  const res = await fetch(API + path, {
    method: opts.method || (opts.body !== undefined ? "POST" : "GET"),
    headers,
    body: opts.body !== undefined ? JSON.stringify(opts.body) : undefined
  });
  if (res.status === 401 && token && !opts.noAuth) { signOut(true); throw new Error("Session expired. Sign in again."); }
  if (res.status === 204) return null;
  const data = await res.json().catch(() => ({}));
  if (!res.ok) {
    const err = new Error(data.error || ("Request failed (" + res.status + ")"));
    err.status = res.status; err.code = data.code || null; err.data = data;
    throw err;
  }
  return data;
}


/* ---------- 2.0: offline cache, voice prefs, helpers ---------- */
const numOrNull = v => { const n = Number(v); return v === "" || v == null || !isFinite(n) ? null : n; };
const terpList = v => Array.isArray(v) ? v.map(String).filter(Boolean)
  : String(v || "").split(",").map(x => x.trim()).filter(Boolean);
/* 2.4.1 pure logic:start — no DOM refs; extracted by the logic test. */
const KNOWN_COLOR_MODES = ["midnight", "daylight", "lounge", "study", "dark", "oled", "light", "system"];
function normalizeColorMode(raw, fallback) {
  const v = String(raw ?? "").trim().toLowerCase();
  if (v) return v; // known or future value: preserve, never blank it out
  const f = String(fallback ?? "").trim().toLowerCase();
  return f || "midnight";
}
function legacyColorModeForSync(id) {
  // Older backends only accept dark|oled|light|system (mirrors Android).
  switch (String(id ?? "").trim().toLowerCase()) {
    case "daylight": case "light": return "light";
    case "oled": return "oled";
    case "system": return "system";
    default: return "dark"; // midnight, lounge, study, dark, unknown
  }
}
function themeDataValue(colorMode, systemLight) {
  const v = String(colorMode ?? "").trim().toLowerCase();
  if (v === "system") return systemLight ? "daylight" : "midnight";
  if (v === "dark") return "midnight";
  if (v === "light") return "daylight";
  return KNOWN_COLOR_MODES.includes(v) ? v : "midnight"; // paint fallback; stored value untouched
}
function localDayKey(d) {
  const dt = d instanceof Date ? d : new Date(d ?? Date.now());
  if (isNaN(dt.getTime())) return "";
  return dt.getFullYear() + "-" + String(dt.getMonth() + 1).padStart(2, "0") + "-" + String(dt.getDate()).padStart(2, "0");
}
function gramsFromLabel(label) {
  const m = String(label ?? "").match(/(\d+(?:\.\d+)?)\s*(?:g|grams?)\b/i);
  return m ? Number(m[1]) : null;
}
/* Weekly spend = estimated value consumed in the last 7 days, matching
   backend insights semantics: non-edible doses only (edibles excluded
   entirely, even gram-labeled), parsed grams or an assumed 0.5g, times
   the grams-weighted average stash price. Runway uses the same
   non-edible pace against non-edible stash grams, so numerator and
   denominator agree about edibles. */
function computeSpendRunway(doses, stash, nowMs) {
  const weekAgo = nowMs - 7 * 86400e3;
  let weeklyGrams = 0, assumedDoses = 0;
  for (const d of doses || []) {
    if (!d || d.method === "edible") continue;
    const ts = new Date(d.logged_at ?? d.loggedAt ?? "").getTime();
    if (!isFinite(ts) || ts < weekAgo) continue;
    const grams = gramsFromLabel(d.amount_label ?? d.amountLabel);
    if (grams) weeklyGrams += grams;
    else { weeklyGrams += 0.5; assumedDoses += 1; }
  }
  let pricedWeight = 0, pricedSum = 0, stashValue = 0, totalGrams = 0, runwayGrams = 0;
  for (const i of stash || []) {
    const grams = Math.max(0, Number(i.grams) || 0);
    const price = Number(i.price_per_gram ?? i.pricePerGram);
    totalGrams += grams;
    if (i.type !== "edible") runwayGrams += grams;
    if (isFinite(price) && price > 0) {
      const w = Math.max(grams, 0.01);
      pricedWeight += w; pricedSum += price * w; stashValue += price * grams;
    }
  }
  const avgPricePerGram = pricedWeight ? Math.round(pricedSum / pricedWeight * 100) / 100 : null;
  return {
    weeklyGrams: Math.round(weeklyGrams * 100) / 100,
    assumedDoses,
    avgPricePerGram,
    estimated: avgPricePerGram === null ? null : Math.round(weeklyGrams * avgPricePerGram * 100) / 100,
    stashValue: Math.round(stashValue * 100) / 100,
    totalGrams: Math.round(totalGrams * 100) / 100,
    runwayGrams: Math.round(runwayGrams * 100) / 100,
    dailyRateGrams: weeklyGrams > 0 ? Math.round(weeklyGrams / 7 * 100) / 100 : null,
    estimatedDaysLeft: weeklyGrams > 0 ? Math.round(runwayGrams / (weeklyGrams / 7)) : null
  };
}
function extractionIsEmpty(d) {
  if (!d || typeof d !== "object") return true;
  const has = v => v != null && String(v).trim() !== "";
  return !(has(d.strain) || has(d.strainName) || has(d.name) || has(d.productName) ||
    has(d.thcPercent ?? d.thc_percent ?? d.thc) || has(d.cbdPercent ?? d.cbd_percent ?? d.cbd) ||
    has(d.grams ?? d.weightGrams ?? d.weight) || has(d.pricePerGram ?? d.price_per_gram) ||
    (Array.isArray(d.terpenes) ? d.terpenes.length : has(d.terpenes)) ||
    (Array.isArray(d.effects) ? d.effects.length : has(d.effects)));
}
/* 2.5.0 pure helpers: gallery usage + auto-memory review window. */
function formatBytes(n) {
  const v = Number(n);
  if (!isFinite(v) || v < 0) return "";
  if (v < 1024) return v + " B";
  if (v < 1024 * 1024) return (v / 1024).toFixed(1) + " KB";
  if (v < 1024 * 1024 * 1024) return (v / 1048576).toFixed(1) + " MB";
  return (v / 1073741824).toFixed(2) + " GB";
}
function galleryUsageText(usage) {
  if (!usage || typeof usage !== "object") return "";
  const parts = [];
  if (usage.count != null)
    parts.push(usage.count + (usage.maxCount != null ? " of " + usage.maxCount : "") + " image(s)");
  if (usage.bytes != null)
    parts.push(formatBytes(usage.bytes) + (usage.maxBytes != null ? " of " + formatBytes(usage.maxBytes) : ""));
  return parts.length ? "Vault: " + parts.join(" · ") : "";
}
function recentAutoMemories(mems, nowMs, dismissedIds) {
  const dismissed = new Set((dismissedIds || []).map(String));
  return (mems || []).filter(m => {
    if (!m || m.source !== "auto" || dismissed.has(String(m.id))) return false;
    const ts = new Date(m.created_at ?? m.createdAt ?? "").getTime();
    return isFinite(ts) && ts >= nowMs - 7 * 86400e3 && ts <= nowMs + 86400e3;
  });
}
/* 2.6.0 pure helpers: Wave 3 settings keys + onset simulator ranges.
   Ranges are TYPICAL windows reported for each method, in minutes —
   estimates with wide uncertainty (food, tolerance, product and body
   all shift them). They never say where a specific person is in the
   window, and nothing here is a medical claim. */
const WAVE3_SETTING_KEYS = ["autoLockTimeoutMinutes", "pauseAutoMemory",
  "excludeJournalFromContext", "excludeStashFromContext", "unitsSystem",
  "currencyCode", "dailySoftCapMg", "redoseBufferMinutes", "shaderBudget",
  "groundMeContactName"];
const ONSET_SIM = {
  flower: { onset: [2, 15], peak: [15, 45], duration: [60, 180] },
  vape: { onset: [2, 15], peak: [15, 45], duration: [60, 180] },
  dab: { onset: [1, 10], peak: [10, 30], duration: [45, 150] },
  edible: { onset: [30, 120], peak: [120, 240], duration: [240, 480] },
  other: { onset: [5, 30], peak: [30, 90], duration: [90, 300] }
};
function onsetSimPlan(method, mg, redoseBufferMinutes, dailySoftCapMg) {
  const ranges = ONSET_SIM[method] || ONSET_SIM.other;
  const warnings = [];
  const dose = Number(mg);
  if (!isFinite(dose) || dose <= 0) warnings.push("Enter a planned dose in mg to sketch the range.");
  if (method === "edible") {
    const buffer = Math.min(720, Math.max(0, Math.round(Number(redoseBufferMinutes) || 90)));
    warnings.push("Edibles are slow and uneven: feeling nothing yet does not mean it is not coming. " +
      "Wait at least " + buffer + " minutes (your re-dose buffer) before even considering more — " +
      "stacking a second edible early is how a chill night turns into a rough one.");
  }
  const cap = Number(dailySoftCapMg);
  if (isFinite(dose) && dose > 0 && isFinite(cap) && cap > 0 && dose > cap)
    warnings.push("That single planned dose (" + dose + "mg) is over your daily soft cap of " + cap + "mg.");
  return { ranges, warnings };
}
function groundMeMessage(contactName) {
  const name = String(contactName || "").trim();
  return (name ? "Hey " + name + ", " : "Hey, ") +
    "I am feeling too high / anxious right now. Can you stay on the phone or check in on me for a bit?";
}
/* 2.4.1 pure logic:end */
function deviceTimeZone() {
  try { return Intl.DateTimeFormat().resolvedOptions().timeZone || ""; } catch { return ""; }
}
/* Voice is split across clients: web settings.voice{autoSend,silenceSec,
   autoListen}, Android handsFree/voiceSilenceSeconds/autoListenAfterTts.
   Read both (synced settings win over this device's cache), write both. */
const voicePrefs = () => {
  const s = settings || {};
  const fromAndroid = {};
  if (typeof s.handsFree === "boolean") fromAndroid.autoSend = s.handsFree;
  if (s.voiceSilenceSeconds != null) fromAndroid.silenceSec = s.voiceSilenceSeconds;
  if (typeof s.autoListenAfterTts === "boolean") fromAndroid.autoListen = s.autoListenAfterTts;
  return Object.assign(
    { autoSend: true, silenceSec: 2, autoListen: false },
    store.get("voicePrefs", {}) || {}, fromAndroid, s.voice || {});
};
const effectiveWeeklyBudget = () => {
  const local = store.get("weeklyBudget", null);
  if (local != null && isFinite(Number(local))) return Number(local) || 0;
  return Number(settings && settings.weeklyBudget) || 0;
};
/* Settings sync that never fails silently: apply locally first, queue
   anything the server did not accept, retry on next change/load/online.
   Against an older backend (strict schema, no timezone/showcase themes)
   retry once with a legacy-safe payload and keep only the remainder
   queued, so one new field never blocks the rest of the sync. */
let insightsSpend = null, insightsRunway = null;
function mergePatchBodies(a, b) {
  const out = { ...(a || {}), ...(b || {}) };
  const sa = (a && a.settings) || {}, sb = (b && b.settings) || {};
  if (Object.keys(sa).length || Object.keys(sb).length) {
    out.settings = { ...sa, ...sb };
    if (sa.contextSources || sb.contextSources)
      out.settings.contextSources = { ...(sa.contextSources || {}), ...(sb.contextSources || {}) };
    if (sa.voice || sb.voice)
      out.settings.voice = { ...(sa.voice || {}), ...(sb.voice || {}) };
  }
  return out;
}
/* Merge server settings over the local cache instead of replacing it,
   so keys this client doesn't know (Android depth/showcase fields an
   older server strips from its reply) survive locally. The PATCH
   itself only sends keys web edited; the server merges it into the
   stored settings, so unknown keys are never clobbered either way. */
function mergeServerSettings(serverSettings) {
  if (!serverSettings || typeof serverSettings !== "object") return settings;
  const merged = { ...(settings || {}), ...serverSettings };
  if (settings.contextSources || serverSettings.contextSources)
    merged.contextSources = { ...(settings.contextSources || {}), ...(serverSettings.contextSources || {}) };
  if (settings.voice || serverSettings.voice)
    merged.voice = { ...(settings.voice || {}), ...(serverSettings.voice || {}) };
  return merged;
}
function applySettingsPatchLocally(body) {
  if (body && body.settings) {
    settings = mergePatchBodies({ settings }, body).settings;
    store.set("settingsCache", settings);
    if (settings.colorMode) store.set("theme", settings.colorMode);
  }
  if (me && body) {
    if (body.displayName !== undefined) me.display_name = body.displayName;
    if (body.preferredPersona !== undefined) me.preferred_persona = body.preferredPersona;
    if (body.autoMemory !== undefined) me.auto_memory = body.autoMemory;
    if (body.deepAnswers !== undefined) me.deep_answers = body.deepAnswers;
  }
}
function showSettingsSyncFailure(alsoToast) {
  const msg = "Saved here, sync failed — will retry.";
  const el = $("setState"); if (el) el.textContent = msg;
  if (alsoToast) toast(msg);
}
function legacySafeBody(body) {
  const clone = JSON.parse(JSON.stringify(body || {}));
  let changed = false;
  if (clone.settings) {
    // Older backends (live 2.1.0) strict-reject keys they do not know;
    // strip timezone + Wave 3 keys here and queue them as the remainder
    // so the rest of the save still syncs today.
    for (const key of ["timezone", ...WAVE3_SETTING_KEYS]) {
      if (key in clone.settings) { delete clone.settings[key]; changed = true; }
    }
    if (clone.settings.colorMode) {
      const legacy = legacyColorModeForSync(clone.settings.colorMode);
      if (legacy !== clone.settings.colorMode) { clone.settings.colorMode = legacy; changed = true; }
    }
  }
  return changed ? clone : null;
}
async function syncSettingsPatch(body, opts = {}) {
  const merged = mergePatchBodies(store.get("pendingSettings", null), body);
  applySettingsPatchLocally(merged);
  if (typeof paintTheme === "function") paintTheme();
  if (!token) { store.set("pendingSettings", merged); showSettingsSyncFailure(false); return { ok: false, queued: true }; }
  try {
    const data = await api("/v1/me", { method: "PATCH", body: merged });
    store.del("pendingSettings");
    if (data && data.user) {
      me = data.user;
      settings = mergeServerSettings(me.settings);
      store.set("settingsCache", settings);
      if (settings.colorMode) store.set("theme", settings.colorMode);
    }
    if (typeof applySettings === "function") applySettings();
    return { ok: true };
  } catch (err) {
    if (err && /session expired/i.test(err.message || "")) {
      store.set("pendingSettings", merged); showSettingsSyncFailure(opts.toast);
      return { ok: false, queued: true };
    }
    const legacy = legacySafeBody(merged);
    if (legacy) {
      try {
        await api("/v1/me", { method: "PATCH", body: legacy });
        // Everything except timezone/showcase name synced; queue just
        // that remainder for the updated backend, and say so plainly.
        const remainder = { settings: {} };
        if (merged.settings) {
          for (const key of ["timezone", ...WAVE3_SETTING_KEYS]) {
            if (merged.settings[key] !== undefined) remainder.settings[key] = merged.settings[key];
          }
        }
        if (merged.settings && merged.settings.colorMode &&
            legacyColorModeForSync(merged.settings.colorMode) !== merged.settings.colorMode)
          remainder.settings.colorMode = merged.settings.colorMode;
        if (Object.keys(remainder.settings).length) store.set("pendingSettings", remainder);
        else store.del("pendingSettings");
        const el = $("setState");
        if (el) el.textContent = "Saved — a few newer settings will sync when the server updates.";
        if (opts.toast) toast("Saved — newer settings queue for the updated server.");
        return { ok: false, queued: true, legacy: true };
      } catch { /* fall through to full queue below */ }
    }
    store.set("pendingSettings", merged);
    showSettingsSyncFailure(opts.toast);
    return { ok: false, queued: true };
  }
}
async function retryPendingSettings() {
  const pending = store.get("pendingSettings", null);
  if (!pending || !token) return false;
  const res = await syncSettingsPatch({}, {});
  return res.ok;
}
function cacheChat() {
  try {
    const msgs = [...chatEl.querySelectorAll(".msg")].slice(-40).map(d => {
      const clone = d.cloneNode(true);
      clone.querySelectorAll(".actionbar,.meta,.typing,.msg-tools").forEach(n => n.remove());
      return { role: d.classList.contains("me") ? "user" : "assistant", content: clone.innerText.trim() };
    }).filter(m => m.content && !m.content.startsWith("📴 Offline"));
    if (msgs.length) store.set("cacheChat_" + (conversationId || "local"), msgs);
    store.set("cacheLastChat", msgs);
  } catch {}
}
function attachCopyBtn(bubble, rawText) {
  if (!bubble || !rawText) return;
  const old = bubble.querySelector(".msg-tools");
  if (old) old.remove();
  const tools = document.createElement("div");
  tools.className = "msg-tools";
  const btn = document.createElement("button");
  btn.type = "button";
  btn.className = "msg-copy";
  btn.textContent = "Copy";
  btn.setAttribute("aria-label", "Copy reply");
  btn.onclick = async () => {
    try {
      await navigator.clipboard.writeText(rawText);
      btn.textContent = "Copied";
      toast("Copied to clipboard");
      setTimeout(() => { btn.textContent = "Copy"; }, 1400);
    } catch { toast("Couldn't copy"); }
  };
  tools.appendChild(btn);
  bubble.appendChild(tools);
}
function paintNet() {
  const el = $("netState"); if (!el) return;
  const q = (store.get("doseQueue", []) || []).length;
  el.innerHTML = navigator.onLine
    ? (q ? '<span class="offline">' + q + " dose(s) queued — syncing…</span> · " : "")
    : '<span class="offline">📴 Offline — showing cached chats/stash/journal; doses will queue</span> · ';
}
addEventListener("offline", paintNet);
addEventListener("online", () => { paintNet(); toast("Back online 🌿"); if (typeof syncDoseQueue === "function") syncDoseQueue(); if (typeof retryPendingSettings === "function") retryPendingSettings(); });

/* ---------- chat rendering ---------- */
const chatEl = $("chat"), orb = $("orb"), statusEl = $("status");
let chatAbort = null;
function scrollChat() { chatEl.scrollTop = chatEl.scrollHeight; }
function syncQuickPrompts() {
  const qp = $("quickPrompts");
  if (!qp) return;
  qp.hidden = chatEl.querySelectorAll(".msg.me").length > 0;
}
function addMsg(text, who, meta) {
  const d = document.createElement("div");
  d.className = "msg " + who;
  d.innerHTML = mdLite(text) + (meta ? '<span class="meta">' + esc(meta) + "</span>" : "");
  if (who === "bot" && text) attachCopyBtn(d, text);
  chatEl.appendChild(d); scrollChat();
  if (text) cacheChat();
  syncQuickPrompts();
  return d;
}
function setStatus(s) { statusEl.textContent = s; }

async function ensureConversation() {
  if (conversationId) return conversationId;
  const data = await api("/v1/conversations", { body: {} });
  conversationId = data.conversation.id;
  store.set("conversationId", conversationId);
  return conversationId;
}

async function sendChat(text) {
  text = (text || "").trim();
  if (!text || sending) return;
  if (!token) { showAuth(); return; }
  sending = true;
  chatAbort = new AbortController();
  $("go").disabled = false; $("go").textContent = "Stop";
  addMsg(text, "me");
  $("in").value = ""; autoGrow();
  orb.classList.add("think"); setStatus("thinking…");
  const bubble = addMsg("", "bot");
  bubble.innerHTML = '<div class="typing" aria-label="SeshBud is typing"><i></i><i></i><i></i></div>';
  let answer = "", learned = [], actions = [], aborted = false;
  try {
    await ensureConversation();
    const payload = { messages: [{ role: "user", content: text }], persona: vibe().persona, conversationId };
    try {
      const res = await fetch(API + "/v1/chat/stream", {
        method: "POST",
        headers: { "Content-Type": "application/json", Authorization: "Bearer " + token },
        body: JSON.stringify(payload),
        signal: chatAbort.signal
      });
      if (res.status === 401) { signOut(true); throw new Error("Session expired. Sign in again."); }
      if (!res.ok || !res.body) {
        const data = await res.json().catch(() => ({}));
        throw new Error(data.error || "Stream failed");
      }
      const reader = res.body.getReader(), decoder = new TextDecoder();
      let buf = "";
      for (;;) {
        const { done, value } = await reader.read();
        if (done) break;
        buf += decoder.decode(value, { stream: true });
        const lines = buf.split("\n"); buf = lines.pop() || "";
        for (const line of lines) {
          const t = line.trim();
          if (!t.startsWith("data:")) continue;
          try {
            const evt = JSON.parse(t.slice(5).trim());
            if (evt.delta) { answer += evt.delta; bubble.innerHTML = mdLite(answer); scrollChat(); }
            if (Array.isArray(evt.actions)) actions = evt.actions;
            if (evt.done) { learned = evt.learned || []; if (Array.isArray(evt.actions)) actions = evt.actions; }
          } catch {}
        }
      }
      if (!answer) throw new Error("Empty stream");
    } catch (streamErr) {
      if (streamErr && streamErr.name === "AbortError") {
        aborted = true;
      } else if (answer) {
        throw streamErr;
      } else {
        const data = await api("/v1/chat", { body: payload });
        answer = data.reply || ""; learned = data.learned || []; actions = Array.isArray(data.actions) ? data.actions : [];
      }
    }
    const finalText = answer || (aborted ? "Stopped." : "…");
    bubble.innerHTML = mdLite(finalText);
    if (aborted) {
      const note = document.createElement("span");
      note.className = "meta"; note.textContent = "⏹ Stopped";
      bubble.appendChild(note);
    } else if (learned.length) {
      const note = document.createElement("span");
      note.className = "meta"; note.textContent = "🧠 Remembered: " + learned.join(" · ");
      bubble.appendChild(note);
    }
    if (answer) attachCopyBtn(bubble, answer);
    cacheChat();
    if (!aborted && actions.length) renderActionChips(bubble, actions);
    if (!aborted) speak(answer);
  } catch (err) {
    bubble.innerHTML = mdLite("Hit a snag: " + err.message + " Try again in a sec. 🌿");
  } finally {
    chatAbort = null;
    sending = false; $("go").disabled = false; $("go").textContent = "Send";
    orb.classList.remove("think"); setStatus(vibe().n.toLowerCase() + " vibes");
    scrollChat();
  }
}


/* ---------- 2.0: inline action confirmation chips ---------- */
function renderActionChips(bubble, actions) {
  const bar = document.createElement("div");
  bar.className = "actionbar";
  bar.setAttribute("aria-label", "Suggested actions — confirm to run");
  actions.slice(0, 4).forEach(a => {
    if (!a || typeof a !== "object") return;
    const chip = document.createElement("span");
    chip.className = "actionchip";
    const label = document.createElement("span");
    label.textContent = a.label || a.type || "Action";
    const warn = /edible/i.test(JSON.stringify(a.payload || {})) && recentEdibleWait();
    if (warn) label.textContent += " ⚠️ edible wait still running";
    const ok = document.createElement("button");
    ok.textContent = "Confirm";
    ok.setAttribute("aria-label", "Confirm: " + label.textContent);
    const no = document.createElement("button");
    no.className = "dismiss"; no.textContent = "Dismiss";
    no.onclick = () => chip.remove();
    ok.onclick = async () => {
      ok.disabled = true; no.disabled = true; ok.textContent = "…";
      try {
        // Confirm is the ONLY path that executes an action.
        const data = await api("/v1/actions/execute", { body: {
          actionId: a.id, id: a.id, type: a.type, payload: a.payload || {},
          requiresConfirmation: a.requiresConfirmation !== false
        }});
        chip.classList.add("done");
        label.textContent = "✓ " + (data?.message || data?.result?.message || (a.label || a.type) + " done");
        ok.remove(); no.remove();
        if (typeof refreshSession === "function") refreshSession();
        if (typeof refreshStash === "function") refreshStash();
        if (typeof refreshJournal === "function") refreshJournal();
        if (/edible/i.test(JSON.stringify(a.payload || {}))) offerEdibleTimer();
      } catch (err) {
        ok.disabled = false; no.disabled = false; ok.textContent = "Retry";
        toast(err.message);
      }
    };
    chip.append(label, ok, no);
    bar.appendChild(chip);
  });
  if (bar.children.length) { bubble.appendChild(bar); scrollChat(); }
}
function recentEdibleWait() {
  const waitMin = Number(settings.edibleTimerMinutes) || 120;
  const pool = [...(seshData?.dosesToday || []), ...doses30];
  const last = pool.filter(d => d.method === "edible")
    .map(d => new Date(d.logged_at).getTime()).filter(isFinite).sort((x, y) => y - x)[0];
  if (!last) return null;
  const leftMin = Math.ceil((last + waitMin * 60000 - Date.now()) / 60000);
  return leftMin > 0 ? leftMin : null;
}
function offerEdibleTimer() {
  const waitMin = Number(settings.edibleTimerMinutes) || 120;
  const bubble = addMsg("🍬 Edible logged. They can take 1–2 hours to peak — start low, go slow, and don't re-dose early. Want the wait timer?", "bot");
  const bar = document.createElement("div"); bar.className = "actionbar";
  const chip = document.createElement("span"); chip.className = "actionchip";
  const lab = document.createElement("span"); lab.textContent = "⏱️ " + waitMin + "-min edible wait";
  const ok = document.createElement("button"); ok.textContent = "Start timer";
  ok.onclick = () => { startEdibleTimer(waitMin); chip.classList.add("done"); lab.textContent = "✓ Timer running"; ok.remove(); no.remove(); };
  const no = document.createElement("button"); no.className = "dismiss"; no.textContent = "No thanks";
  no.onclick = () => chip.remove();
  chip.append(lab, ok, no); bar.appendChild(chip); bubble.appendChild(bar); scrollChat();
}

/* ---------- voice orb ---------- */
let ttsOn = store.get("tts", false);
function paintTts() { $("ttsBtn").setAttribute("aria-pressed", String(ttsOn)); }
function speak(text) {
  if (!ttsOn || !text || !("speechSynthesis" in window)) return;
  try {
    speechSynthesis.cancel();
    const u = new SpeechSynthesisUtterance(text.replace(/[*#•]/g, "").slice(0, 600));
    u.rate = 1.02;
    u.onend = () => {
      if (voicePrefs().autoListen && ttsOn && !sending) setTimeout(() => { if (!sending) orbTap(); }, 450);
    };
    speechSynthesis.speak(u);
  } catch {}
}
$("ttsBtn").onclick = () => {
  if (!("speechSynthesis" in window)) { toast("Spoken replies aren't supported in this browser."); return; }
  ttsOn = !ttsOn; store.set("tts", ttsOn); paintTts();
  if (!ttsOn) speechSynthesis.cancel();
  toast(ttsOn ? "🔊 Spoken replies on" : "🔇 Spoken replies off");
};
function orbTap() {
  const SR = window.SpeechRecognition || window.webkitSpeechRecognition;
  if (!SR) { toast("Voice input isn't supported here — try Chrome on Android/desktop. 🎙️"); return; }
  if (!token) { showAuth(); return; }
  const rec = new SR();
  const vp = voicePrefs();
  rec.lang = "en-US"; rec.interimResults = true; rec.continuous = true;
  let heard = "", silenceTimer = null, finished = false;
  const finish = () => {
    if (finished) return; finished = true;
    clearTimeout(silenceTimer);
    try { rec.stop(); } catch {}
    const said = heard.trim();
    if (!said) return;
    if (vp.autoSend) sendChat(said);
    else { $("in").value = said; autoGrow(); $("in").focus(); }
  };
  orb.classList.add("listening");
  setStatus(vp.autoSend ? "listening… pauses send it" : "listening… tap orb to finish");
  orb.onclick = finish;
  rec.onresult = e => {
    heard = [...e.results].map(r => r[0]?.transcript || "").join(" ").trim();
    if (heard) { $("in").value = heard; autoGrow(); }
    clearTimeout(silenceTimer);
    if (heard) silenceTimer = setTimeout(finish, Math.max(1, Number(vp.silenceSec) || 2) * 1000);
  };
  rec.onerror = e => { if (e.error !== "aborted") toast("Mic hiccup: " + e.error); };
  rec.onend = () => {
    clearTimeout(silenceTimer);
    orb.classList.remove("listening"); setStatus(vibe().n.toLowerCase() + " vibes");
    orb.onclick = orbTap;
    if (!finished && heard.trim()) finish();
  };
  try { rec.start(); } catch { orb.classList.remove("listening"); orb.onclick = orbTap; }
}
orb.onclick = orbTap;


/* ---------- orb face (detailed, per-vibe) + interior smoke ---------- */
const FACES = [
  // Chill, Creative, Munchies, Sleepy, Social
  { mouth: "M37 72 Q50 80 63 72", browL: "M22 31 Q33 26 44 30", browR: "M56 30 Q67 26 78 31", lid: 3.6, px: 0, py: 1.2, cheek: .25 },
  { mouth: "M35 71 Q50 84 65 70", browL: "M22 27 Q33 20 44 26", browR: "M56 26 Q67 20 78 27", lid: -1.2, px: -2.2, py: -1.8, cheek: .4 },
  { mouth: "M34 70 Q50 88 66 70", browL: "M22 28 Q33 21 44 27", browR: "M56 27 Q67 21 78 28", lid: 1.2, px: 0, py: .6, cheek: .85 },
  { mouth: "M42 74 Q50 78 58 74", browL: "M22 33 Q33 29 44 32", browR: "M56 32 Q67 29 78 33", lid: 6.8, px: 0, py: 2.2, cheek: .15 },
  { mouth: "M33 70 Q50 87 67 70", browL: "M22 27 Q33 20 44 26", browR: "M56 26 Q67 20 78 27", lid: .4, px: 1.6, py: -.6, cheek: .9 }
];
function paintFace() {
  const f = FACES[vibeIdx] || FACES[0];
  const face = $("orbFace"); if (!face) return;
  $("mouth").setAttribute("d", f.mouth);
  $("browL").setAttribute("d", f.browL);
  $("browR").setAttribute("d", f.browR);
  face.querySelectorAll(".lid").forEach(l => l.setAttribute("transform", "translate(0 " + f.lid + ")"));
  face.querySelectorAll(".iris,.pupil").forEach(c => c.setAttribute("transform", "translate(" + f.px + " " + f.py + ")"));
  $("cheekL").setAttribute("fill", "rgba(201,162,39," + f.cheek * .45 + ")");
  $("cheekR").setAttribute("fill", "rgba(201,162,39," + f.cheek * .45 + ")");
}
(function blink() {
  setTimeout(() => {
    const face = $("orbFace");
    if (face && !document.hidden) {
      face.classList.add("blink");
      setTimeout(() => face.classList.remove("blink"), 150);
    }
    blink();
  }, 2600 + Math.random() * 2800);
})();
/* Wispy trails inside the glass: thin curls born at the bottom of the orb,
   swaying wider as they rise, growing and dissipating — joint smoke in a
   snow globe, not fog. */
(function orbSmoke() {
  const cv = $("orbSmoke"); if (!cv) return;
  const cx = cv.getContext("2d");
  const W = cv.width, H = cv.height;
  const reduced = matchMedia("(prefers-reduced-motion: reduce)").matches;
  let parts = [], last = 0, acc = 0;
  function spawn() {
    return {
      x: W / 2 + (Math.random() - .5) * W * .34, y: H * .96,
      age: 0, life: 2.6 + Math.random() * 2.2,
      sway: 6 + Math.random() * 16, freq: 1.4 + Math.random() * 1.6,
      phase: Math.random() * 6.28, r: 5 + Math.random() * 8,
      amber: Math.random() < .32
    };
  }
  function frame(now) {
    if (!reduced) requestAnimationFrame(frame);
    if (document.hidden || now - last < 33) return;
    const dt = Math.min(.05, (now - last) / 1000 || .033); last = now;
    const mode = window.__smokeModeValue ? window.__smokeModeValue() : "full";
    cx.clearRect(0, 0, W, H);
    if (mode === "off") { parts = []; return; }
    const boost = orb.classList.contains("think") || orb.classList.contains("listening") ? 1.9 : 1;
    acc += dt * (mode === "subtle" ? 7 : 16) * boost;
    while (acc >= 1) { acc -= 1; if (parts.length < 90) parts.push(spawn()); }
    const hue = parseFloat(root.style.getPropertyValue("--h")) || 140;
    const alphaMul = mode === "subtle" ? .45 : 1;
    parts = parts.filter(pt => (pt.age += dt * boost) < pt.life);
    for (const pt of parts) {
      const k = pt.age / pt.life;
      pt.y -= dt * H * .30 * boost * (1 - k * .35);
      const x = pt.x + Math.sin(pt.age * pt.freq + pt.phase) * pt.sway * (0.25 + k);
      const r = pt.r * (1 + k * 3.4);
      const a = Math.sin(Math.min(1, k) * Math.PI) * .30 * alphaMul;
      const g = cx.createRadialGradient(x, pt.y, 0, x, pt.y, r);
      const col = pt.amber ? "hsla(38,55%,58%," : "hsla(" + hue + ",35%,72%,";
      g.addColorStop(0, col + a + ")");
      g.addColorStop(.55, col + a * .45 + ")");
      g.addColorStop(1, col + "0)");
      cx.fillStyle = g;
      cx.beginPath(); cx.ellipse(x, pt.y, r * .62, r, Math.sin(pt.age + pt.phase) * .5, 0, 6.28); cx.fill();
    }
  }
  if (reduced) {
    // One still frame of wisps, no motion.
    for (let i = 0; i < 26; i++) { const pt = spawn(); pt.age = Math.random() * pt.life; pt.y = H * (1 - pt.age / pt.life * .85); parts.push(pt); }
    last = performance.now() - 50; frame(performance.now());
  } else requestAnimationFrame(frame);
})();

/* ---------- vibes ---------- */
function setVibe(i, quiet) {
  vibeIdx = i; store.set("vibe", i);
  root.style.setProperty("--h", VIBES[i].h);
  document.querySelectorAll(".vibe").forEach((b, j) => b.setAttribute("aria-pressed", String(j === i)));
  setStatus(VIBES[i].n.toLowerCase() + " vibes");
  if (window.__stagec) __stagec.onVibe(i);
  paintFace();
  paintPlaylists();
  if (token && !quiet) {
    api("/v1/me", { method: "PATCH", body: { preferredPersona: VIBES[i].persona } }).catch(() => {});
    addMsg(VIBES[i].g, "bot");
  }
}
VIBES.forEach((v, i) => {
  const b = document.createElement("button");
  b.className = "vibe"; b.textContent = v.e + " " + v.n;
  b.setAttribute("aria-label", v.n + " vibe");
  b.onclick = () => setVibe(i);
  $("vibes").appendChild(b);
});
["Pick me a strain vibe", "Snack ideas 🍿", "Explain terpenes", "Plan a chill night", "What should I sesh from my stash?"].forEach(c => {
  const b = document.createElement("button");
  b.className = "chip"; b.textContent = c;
  b.onclick = () => sendChat(c);
  $("chips").appendChild(b);
});

/* ---------- composer ---------- */
function autoGrow() { const el = $("in"); el.style.height = "auto"; el.style.height = Math.min(120, el.scrollHeight) + "px"; }
$("in").addEventListener("input", () => {
  autoGrow();
  orb.style.filter = "drop-shadow(0 0 52px var(--a)) brightness(1.3)";
  clearTimeout(window._pulse);
  window._pulse = setTimeout(() => orb.style.filter = "", 300);
});
$("in").addEventListener("keydown", e => {
  if (e.key === "Enter" && !e.shiftKey) { e.preventDefault(); sendChat($("in").value); }
});
$("go").onclick = () => {
  if (sending && chatAbort) { chatAbort.abort(); return; }
  sendChat($("in").value);
};
$("newChat").onclick = () => {
  conversationId = null; store.del("conversationId");
  chatEl.innerHTML = "";
  addMsg("Fresh sesh, fresh chat. " + vibe().g, "bot");
};

/* ---------- theme ---------- */
function paintTheme() {
  const t = store.get("theme", null) || (settings && settings.colorMode) || "midnight";
  const resolved = themeDataValue(t, matchMedia("(prefers-color-scheme: light)").matches);
  root.setAttribute("data-theme", resolved);
}
$("themeBtn").onclick = async () => {
  const cur = root.getAttribute("data-theme");
  const next = (cur === "daylight" || cur === "light") ? "midnight" : "daylight";
  store.set("theme", next); paintTheme();
  const sel = $("setColor"); if (sel) sel.value = next;
  const tz = deviceTimeZone();
  const res = await syncSettingsPatch(
    { settings: { colorMode: next, ...(tz ? { timezone: tz } : {}) } }, { toast: true });
  if (res.ok) toast(next === "daylight" ? "Daylight theme 🌿" : "Midnight theme 🌿");
};

/* ---------- background smoke: real wispy trails ----------
   WebGL1 fragment shader: domain-warped fbm, vertically stretched so the
   noise forms thin rising curls, masked into separated plumes that are
   born at the bottom of the screen and dissipate as they climb — like
   joint smoke in a dark room. Soft translucent white-green/amber.
   Rendered at half resolution, capped at 30fps, paused when hidden.
   Falls back to 2D canvas wisps when WebGL is unavailable.
   smokeMode: full | subtle | off (settings; cached for first paint). */
(function smoke() {
  const cv = $("smoke");
  const reduced = matchMedia("(prefers-reduced-motion: reduce)").matches;
  let mode = (settings && settings.smokeMode) || "full";
  if (!["full", "subtle", "off"].includes(mode)) mode = "full";
  window.__smokeModeValue = () => mode;
  const hueNow = () => parseFloat(root.style.getPropertyValue("--h")) || 140;
  const isLight = () => ["daylight", "light"].includes(root.getAttribute("data-theme"));

  const FRAG = [
    "precision highp float;",
    "uniform float u_time; uniform vec2 u_res;",
    "uniform float u_hue; uniform float u_alpha; uniform float u_light;",
    "float hash(vec2 p){ return fract(sin(dot(p, vec2(127.1,311.7))) * 43758.5453); }",
    "float noise(vec2 p){ vec2 i = floor(p), f = fract(p);",
    "  vec2 u = f*f*(3.0-2.0*f);",
    "  return mix(mix(hash(i), hash(i+vec2(1,0)), u.x),",
    "             mix(hash(i+vec2(0,1)), hash(i+vec2(1,1)), u.x), u.y); }",
    "float fbm(vec2 p){ float v = 0.0, a = 0.5;",
    "  mat2 rot = mat2(0.8, 0.6, -0.6, 0.8);",
    "  for(int i = 0; i < 6; i++){ v += a * noise(p); p = rot * p * 2.03 + vec2(11.3, 7.9); a *= 0.52; }",
    "  return v; }",
    "vec3 hsl2rgb(vec3 c){ vec3 rgb = clamp(abs(mod(c.x*6.0 + vec3(0.0,4.0,2.0), 6.0) - 3.0) - 1.0, 0.0, 1.0);",
    "  return c.z + c.y * (rgb - 0.5) * (1.0 - abs(2.0*c.z - 1.0)); }",
    "void main(){",
    "  vec2 uv = gl_FragCoord.xy / u_res;",
    "  float aspect = u_res.x / u_res.y;",
    "  vec2 p = vec2(uv.x * aspect, uv.y);",
    "  float t = u_time;",
    // Vertically stretched sampling: high x frequency, low y frequency,
    // scrolling so the pattern rises. This is what makes trails, not fog.
    "  vec2 sp = vec2(p.x * 3.6, p.y * 1.12 - t * 0.055);",
    // Domain warp: curls the trails sideways, more as they climb.
    "  vec2 q = vec2(fbm(sp + vec2(0.0, -t * 0.020)),",
    "                fbm(sp + vec2(5.2, 1.3) - vec2(0.0, t * 0.016)));",
    "  float turb = 0.35 + 1.9 * uv.y * uv.y;", // laminar low, turbulent high
    "  vec2 sp2 = sp + turb * (q - 0.5);",
    "  sp2.x += sin(uv.y * 4.2 - t * 0.38 + q.x * 6.2831) * 0.085 * (0.25 + uv.y);",
    "  float d  = fbm(sp2 + vec2(1.7, 9.2));",
    "  float d2 = fbm(sp2 * 2.35 + vec2(-3.1, 2.8) - vec2(0.0, t * 0.030));",
    "  float density = d * 0.80 + d2 * 0.45;",
    // Plume mask: separated columns with clear gaps between trails.
    "  float col = fbm(vec2(p.x * 3.1 + (q.y - 0.5) * 1.5, -t * 0.018));",
    "  float plume = smoothstep(0.30, 0.68, col);",
    // Thin wisps: hard threshold + power so only the curls survive.
    "  float wisp = pow(smoothstep(0.44, 0.88, density), 1.35);",
    "  float wisp2 = pow(smoothstep(0.55, 0.95, d2), 1.8) * 0.7;",
    // Born at the bottom, dissipating with height; soft side falloff.
    "  float env = pow(max(0.0, 1.0 - uv.y * 0.72), 1.25);",
    "  float side = smoothstep(0.0, 0.10, uv.x) * smoothstep(1.0, 0.90, uv.x);",
    "  float puffCycle = fract(t * 0.055);",
    "  vec2 puffC = vec2(0.60 + puffCycle * 0.22, 0.72 + puffCycle * 0.20);",
    "  vec2 pd = (uv - puffC) * vec2(aspect, 1.35);",
    "  float puffN = fbm(p * 5.0 + vec2(-t * 0.05, -t * 0.08));",
    "  float puff = exp(-dot(pd, pd) * (14.0 - puffCycle * 8.0)) * smoothstep(0.35, 0.85, puffN) * sin(puffCycle * 3.14159);",
    "  float ringCycle = fract(t * 0.028 + 0.4);",
    "  float ringR = 0.035 + ringCycle * 0.16;",
    "  float ringD = abs(length((uv - vec2(0.62, 0.74)) * vec2(aspect, 1.25)) - ringR);",
    "  float ring = exp(-ringD * ringD * 2600.0) * (1.0 - ringCycle) * smoothstep(0.4, 0.9, puffN);",
    "  float alpha = ((wisp + wisp2) * plume * env + puff * 0.55 + ring * 0.35) * side * u_alpha;",
    "  vec3 green = hsl2rgb(vec3(u_hue / 360.0, 0.45, 0.42));",
    "  vec3 amber = hsl2rgb(vec3(0.115, 0.55, 0.48));",
    "  vec3 colr = mix(green, amber, smoothstep(0.52, 0.88, q.x));",
    "  float core = smoothstep(0.35, 0.95, wisp + puff);",
    "  colr = mix(colr, vec3(0.97, 0.99, 0.97), core * (1.0 - u_light * 0.75) * 0.82);", // white lit core, tint at edges
    "  colr += mix(green, amber, q.x) * pow(clamp(wisp + puff, 0.0, 1.0), 3.0) * 0.35;", // scattering glow
    "  vec3 darkSmoke = hsl2rgb(vec3(u_hue / 360.0, 0.40, 0.24));",
    "  colr = mix(colr, darkSmoke, u_light);",
    "  gl_FragColor = vec4(colr, alpha);",
    "}"
  ].join("\n");
  const VERT = "attribute vec2 a_pos; void main(){ gl_Position = vec4(a_pos, 0.0, 1.0); }";

  let gl = null, prog = null, uni = {}, raf = 0, last = 0, simT = Math.random() * 60;
  function initGL() {
    try {
      gl = cv.getContext("webgl", { alpha: true, antialias: false, depth: false, stencil: false })
        || cv.getContext("experimental-webgl", { alpha: true, antialias: false, depth: false });
    } catch { gl = null; }
    if (!gl) return false;
    const compile = (type, src) => {
      const sh = gl.createShader(type);
      gl.shaderSource(sh, src); gl.compileShader(sh);
      if (!gl.getShaderParameter(sh, gl.COMPILE_STATUS)) { gl.deleteShader(sh); return null; }
      return sh;
    };
    const vs = compile(gl.VERTEX_SHADER, VERT);
    const fs = compile(gl.FRAGMENT_SHADER, FRAG);
    if (!vs || !fs) return false;
    prog = gl.createProgram();
    gl.attachShader(prog, vs); gl.attachShader(prog, fs); gl.linkProgram(prog);
    if (!gl.getProgramParameter(prog, gl.LINK_STATUS)) return false;
    gl.useProgram(prog);
    const buf = gl.createBuffer();
    gl.bindBuffer(gl.ARRAY_BUFFER, buf);
    gl.bufferData(gl.ARRAY_BUFFER, new Float32Array([-1, -1, 3, -1, -1, 3]), gl.STATIC_DRAW);
    const loc = gl.getAttribLocation(prog, "a_pos");
    gl.enableVertexAttribArray(loc);
    gl.vertexAttribPointer(loc, 2, gl.FLOAT, false, 0, 0);
    ["u_time", "u_res", "u_hue", "u_alpha", "u_light"].forEach(n => uni[n] = gl.getUniformLocation(prog, n));
    gl.enable(gl.BLEND);
    gl.blendFunc(gl.SRC_ALPHA, gl.ONE_MINUS_SRC_ALPHA);
    gl.clearColor(0, 0, 0, 0);
    return true;
  }
  function resizeGL() {
    // Half resolution: smoke is soft, pixels are wasted here.
    const scale = Math.min(0.55, 1150 / Math.max(1, innerWidth));
    cv.width = Math.max(2, Math.round(innerWidth * scale));
    cv.height = Math.max(2, Math.round(innerHeight * scale));
    if (gl) gl.viewport(0, 0, cv.width, cv.height);
  }
  function drawGL() {
    gl.clear(gl.COLOR_BUFFER_BIT);
    if (mode === "off") return;
    gl.uniform1f(uni.u_time, simT);
    gl.uniform2f(uni.u_res, cv.width, cv.height);
    gl.uniform1f(uni.u_hue, hueNow());
    gl.uniform1f(uni.u_alpha, (mode === "subtle" ? 0.38 : 1.05) * (isLight() ? 0.55 : 1));
    gl.uniform1f(uni.u_light, isLight() ? 1 : 0);
    gl.drawArrays(gl.TRIANGLES, 0, 3);
  }

  /* 2D fallback: same idea with particles — thin trails spawned along the
     bottom, curling wider as they rise, growing and breaking apart. */
  let cx2 = null, parts = [], acc = 0;
  function init2D() {
    cx2 = cv.getContext("2d");
    if (!cx2) return false;
    cv.width = innerWidth; cv.height = innerHeight;
    return true;
  }
  function draw2D(dt) {
    const W = cv.width, H = cv.height;
    cx2.clearRect(0, 0, W, H);
    if (mode === "off") { parts = []; return; }
    acc += dt * (mode === "subtle" ? 14 : 30);
    while (acc >= 1) {
      acc -= 1;
      if (parts.length < 260) parts.push({
        x: Math.random() * W, y: H + 10, age: 0,
        life: 7 + Math.random() * 7, sway: 18 + Math.random() * 46,
        freq: .5 + Math.random() * .8, phase: Math.random() * 6.28,
        r: 7 + Math.random() * 13, amber: Math.random() < .3
      });
    }
    const hue = hueNow(), mul = (mode === "subtle" ? .4 : 1) * (isLight() ? .5 : 1);
    parts = parts.filter(pt => (pt.age += dt) < pt.life);
    for (const pt of parts) {
      const k = pt.age / pt.life;
      pt.y -= dt * H * .085 * (1 - k * .3);
      const x = pt.x + Math.sin(pt.age * pt.freq + pt.phase) * pt.sway * (0.2 + k);
      const r = pt.r * (1 + k * 3.2);
      const a = Math.sin(Math.min(1, k) * Math.PI) * .085 * mul;
      const g = cx2.createRadialGradient(x, pt.y, 0, x, pt.y, r);
      const col = pt.amber ? "hsla(38,55%,58%," : "hsla(" + hue + ",35%,70%,";
      g.addColorStop(0, col + a + ")"); g.addColorStop(.55, col + a * .4 + ")"); g.addColorStop(1, col + "0)");
      cx2.fillStyle = g;
      cx2.beginPath(); cx2.ellipse(x, pt.y, r * .55, r, Math.sin(pt.age * .7 + pt.phase) * .45, 0, 6.28); cx2.fill();
    }
  }

  const useGL = initGL();
  if (useGL) { resizeGL(); addEventListener("resize", () => { resizeGL(); if (reduced) drawGL(); }); }
  else if (!init2D()) return;
  else addEventListener("resize", () => { cv.width = innerWidth; cv.height = innerHeight; });

  function frame(now) {
    raf = requestAnimationFrame(frame);
    if (document.hidden || now - last < 33) return; // 30fps is plenty for smoke
    const dt = Math.min(.06, (now - last) / 1000 || .033); last = now;
    simT += dt * (mode === "subtle" ? .55 : 1);
    if (useGL) drawGL(); else draw2D(dt);
  }
  window.__setSmokeMode = m => {
    if (!["full", "subtle", "off"].includes(m)) return;
    mode = m;
    if (reduced) { if (useGL) drawGL(); else draw2D(.033); }
  };
  if (reduced) { if (useGL) drawGL(); else { for (let i = 0; i < 40; i++) draw2D(.25); } }
  else raf = requestAnimationFrame(frame);
})();
"use strict";
/* ---------- auth + boot ---------- */
let authMode = "login";
function showAuth() { $("authGate").hidden = false; $("authEmail").focus(); }
function hideAuth() { $("authGate").hidden = true; }
$("authToggle").onclick = () => {
  authMode = authMode === "login" ? "register" : "login";
  $("authTitle").textContent = authMode === "login" ? "Welcome back 🌿" : "Join the sesh 🌿";
  $("authSub").textContent = authMode === "login"
    ? "Sign in with your SeshBudAI app account — same memories, journal, stash and vault."
    : "Create your account (password 10+ characters). Works in the Android app too.";
  $("authGo").textContent = authMode === "login" ? "Sign in" : "Create account";
  $("authToggle").textContent = authMode === "login" ? "New here? Create an account" : "Already have an account? Sign in";
  $("authPass").autocomplete = authMode === "login" ? "current-password" : "new-password";
  $("authErr").textContent = "";
  $("forgotBtn").hidden = authMode !== "login";
  $("resetReq").hidden = true; $("resetConfirm").hidden = true;
  $("authForm").hidden = false;
};
$("authForm").onsubmit = async e => {
  e.preventDefault();
  const email = $("authEmail").value.trim(), password = $("authPass").value;
  if (authMode === "register" && password.length < 10) { $("authErr").textContent = "Password needs at least 10 characters."; return; }
  $("authGo").disabled = true; $("authErr").textContent = "";
  try {
    const data = await api("/v1/auth/" + authMode, { body: { email, password }, noAuth: true });
    token = data.token; store.set("token", token);
    hideAuth();
    await boot(true);
  } catch (err) {
    $("authErr").textContent = err.message;
  } finally { $("authGo").disabled = false; }
};
/* ---------- passkeys + session manager (2.7.0) ----------
   Plain gating, nothing silent: unsupported browser, a 404 from the
   live older server, and 503 passkeys_unavailable (RP env unset) each
   say exactly what happened and that password sign-in still works. */
function b64urlToBuffer(value) {
  const pad = "=".repeat((4 - value.length % 4) % 4);
  const raw = atob(value.replace(/-/g, "+").replace(/_/g, "/") + pad);
  const buf = new Uint8Array(raw.length);
  for (let i = 0; i < raw.length; i++) buf[i] = raw.charCodeAt(i);
  return buf.buffer;
}
function bufferToB64url(buffer) {
  const bytes = new Uint8Array(buffer);
  let raw = "";
  bytes.forEach(b => { raw += String.fromCharCode(b); });
  return btoa(raw).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/, "");
}
function passkeySupported() {
  return Boolean(window.PublicKeyCredential && navigator.credentials &&
    navigator.credentials.create && navigator.credentials.get);
}
function passkeyErrorText(err, action) {
  if (err && err.status === 404)
    return "Passkeys need the updated server — this server doesn't support them yet. " +
      "Your password still works.";
  if (err && (err.status === 503 || err.code === "passkeys_unavailable"))
    return "Passkeys aren't set up on this server yet. Your password still works.";
  if (err && err.name === "NotAllowedError")
    return "Passkey " + action + " was cancelled or timed out. Nothing changed.";
  if (err && err.name === "InvalidStateError")
    return "This device already has a passkey for this account.";
  if (err && err.name === "NotSupportedError")
    return "This browser/device doesn't support the passkey type the server asked for.";
  return "Passkey " + action + " failed: " + ((err && err.message) || "unknown error");
}
$("passkeySignIn").onclick = async () => {
  const state = $("passkeyAuthState");
  if (!passkeySupported()) {
    state.textContent = "This browser doesn't support passkeys. Sign in with your password instead.";
    return;
  }
  $("passkeySignIn").disabled = true;
  state.textContent = "Asking the server for a passkey challenge…";
  try {
    const email = $("authEmail").value.trim();
    const options = await api("/v1/auth/passkey/auth/options",
      { body: email ? { email } : {}, noAuth: true });
    const publicKey = options.publicKey;
    publicKey.challenge = b64urlToBuffer(publicKey.challenge);
    publicKey.allowCredentials = (publicKey.allowCredentials || []).map(c =>
      ({ ...c, id: b64urlToBuffer(c.id) }));
    state.textContent = "Waiting for your passkey…";
    const credential = await navigator.credentials.get({ publicKey });
    if (!credential) throw new Error("No passkey was returned");
    const data = await api("/v1/auth/passkey/auth/verify", {
      noAuth: true,
      body: {
        id: credential.id,
        rawId: bufferToB64url(credential.rawId),
        type: credential.type,
        response: {
          clientDataJSON: bufferToB64url(credential.response.clientDataJSON),
          authenticatorData: bufferToB64url(credential.response.authenticatorData),
          signature: bufferToB64url(credential.response.signature),
          userHandle: credential.response.userHandle
            ? bufferToB64url(credential.response.userHandle) : null
        }
      }
    });
    token = data.token; store.set("token", token);
    if (data.user) me = data.user;
    state.textContent = "";
    hideAuth();
    toast("Signed in with passkey 🔐");
    await boot(true);
  } catch (err) {
    state.textContent = passkeyErrorText(err, "sign-in");
  } finally { $("passkeySignIn").disabled = false; }
};
async function refreshPasskeysAndSessions() {
  if (!token) return;
  const info = $("sessionInfo"), list = $("passkeyList"), state = $("passkeyState");
  if (!info || !list) return;
  try {
    const data = await api("/v1/me/sessions");
    const current = (data.sessions || [])[0] || {};
    const when = v => v ? new Date(v).toLocaleString() : "unknown";
    info.textContent = "This session: token generation " + (current.tokenVersion ?? "?") +
      ", issued " + when(current.issuedAt) + ", expires " + when(current.expiresAt) +
      ". " + (data.note || "");
  } catch (err) {
    info.textContent = err.status === 404
      ? "Session details need the updated server — this server doesn't support them yet."
      : "Couldn't load session details: " + err.message;
  }
  try {
    const data = await api("/v1/me/passkeys");
    const passkeys = data.passkeys || [];
    list.innerHTML = "";
    if (!passkeys.length) {
      state.textContent = "No passkeys yet. Create one above to sign in without a password.";
      return;
    }
    state.textContent = passkeys.length + " passkey" + (passkeys.length === 1 ? "" : "s") + " on this account.";
    passkeys.forEach(pk => {
      const row = document.createElement("div");
      row.className = "row";
      const label = document.createElement("span");
      label.textContent = "🔐 " + (pk.name || "Passkey") + " · added " +
        new Date(pk.createdAt).toLocaleDateString() +
        (pk.lastUsedAt ? " · last used " + new Date(pk.lastUsedAt).toLocaleDateString() : " · never used");
      const revoke = document.createElement("button");
      revoke.className = "btn small ghost";
      revoke.textContent = "Revoke";
      revoke.onclick = async () => {
        if (!confirm("Revoke this passkey? It will no longer sign in.")) return;
        revoke.disabled = true;
        try {
          await api("/v1/me/passkeys/" + pk.id, { method: "DELETE" });
          toast("Passkey revoked 🔐");
          await refreshPasskeysAndSessions();
        } catch (err) {
          state.textContent = err.status === 404
            ? "That passkey is already gone — refreshing the list."
            : "Couldn't revoke: " + err.message;
          revoke.disabled = false;
          if (err.status === 404) refreshPasskeysAndSessions();
        }
      };
      row.append(label, revoke);
      list.appendChild(row);
    });
  } catch (err) {
    list.innerHTML = "";
    state.textContent = err.status === 404
      ? "Passkeys need the updated server — this server doesn't support them yet."
      : passkeyErrorText(err, "list");
  }
}
$("passkeyCreate").onclick = async () => {
  const state = $("passkeyState");
  if (!token) { showAuth(); return; }
  if (!passkeySupported()) {
    state.textContent = "This browser doesn't support passkeys, so none was created.";
    return;
  }
  $("passkeyCreate").disabled = true;
  state.textContent = "Asking the server for a passkey challenge…";
  try {
    const options = await api("/v1/auth/passkey/register/options", { body: {} });
    const publicKey = options.publicKey;
    publicKey.challenge = b64urlToBuffer(publicKey.challenge);
    publicKey.user = { ...publicKey.user, id: b64urlToBuffer(publicKey.user.id) };
    publicKey.excludeCredentials = (publicKey.excludeCredentials || []).map(c =>
      ({ ...c, id: b64urlToBuffer(c.id) }));
    state.textContent = "Waiting for your device to create the passkey…";
    const credential = await navigator.credentials.create({ publicKey });
    if (!credential) throw new Error("No passkey was returned");
    const name = $("passkeyName").value.trim() || "This browser";
    await api("/v1/auth/passkey/register/verify", {
      body: {
        id: credential.id,
        rawId: bufferToB64url(credential.rawId),
        type: credential.type,
        name,
        response: {
          clientDataJSON: bufferToB64url(credential.response.clientDataJSON),
          attestationObject: bufferToB64url(credential.response.attestationObject),
          transports: credential.response.getTransports
            ? credential.response.getTransports() : []
        }
      }
    });
    $("passkeyName").value = "";
    state.textContent = "Passkey created 🔐 You can sign in with it next time.";
    toast("Passkey created 🔐");
    await refreshPasskeysAndSessions();
  } catch (err) {
    state.textContent = passkeyErrorText(err, "creation");
  } finally { $("passkeyCreate").disabled = false; }
};

/* ---------- password reset (2.5.0) ----------
   Degrades plainly against the live 2.1.0 backend: a 404 means the
   server has no reset endpoints yet; 503 reset_unavailable means
   the updated server has no mailer configured. Nothing is faked. */
let pendingResetToken = null;
function showAuthForm() {
  $("resetReq").hidden = true; $("resetConfirm").hidden = true;
  $("authForm").hidden = false;
}
$("forgotBtn").onclick = () => {
  $("authForm").hidden = true; $("resetConfirm").hidden = true;
  $("resetReq").hidden = false;
  $("resetEmail").value = $("authEmail").value.trim();
  $("resetReqState").textContent = "";
  $("resetEmail").focus();
};
$("resetReqBack").onclick = showAuthForm;
$("resetConfirmBack").onclick = showAuthForm;
$("resetReqGo").onclick = async () => {
  const email = $("resetEmail").value.trim();
  if (!/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(email)) {
    $("resetReqState").textContent = "Enter the email you signed up with.";
    return;
  }
  $("resetReqGo").disabled = true;
  $("resetReqState").textContent = "Sending…";
  try {
    const data = await api("/v1/auth/password-reset/request", { body: { email }, noAuth: true });
    $("resetReqState").textContent = data.message ||
      "If that email has an account, a reset link is on its way. Check your inbox.";
  } catch (err) {
    if (err.status === 404)
      $("resetReqState").textContent =
        "Password reset needs the updated server — this server doesn't support it yet. Your password is unchanged.";
    else if (err.status === 503 || err.code === "reset_unavailable")
      $("resetReqState").textContent =
        "Reset email isn't set up on this server yet, so no link was sent. Your password is unchanged.";
    else
      $("resetReqState").textContent = "Couldn't request a reset: " + err.message;
  }
  $("resetReqGo").disabled = false;
};
$("resetConfirmGo").onclick = async () => {
  const pw = $("resetPass").value, pw2 = $("resetPass2").value;
  if (pw.length < 10) { $("resetConfirmState").textContent = "New password needs at least 10 characters."; return; }
  if (pw !== pw2) { $("resetConfirmState").textContent = "Those passwords don't match — try again."; return; }
  if (!pendingResetToken) {
    $("resetConfirmState").textContent = "This reset link is missing its token — request a fresh link.";
    return;
  }
  $("resetConfirmGo").disabled = true;
  $("resetConfirmState").textContent = "Setting your new password…";
  try {
    const data = await api("/v1/auth/password-reset/confirm",
      { body: { token: pendingResetToken, newPassword: pw }, noAuth: true });
    pendingResetToken = null;
    $("resetPass").value = ""; $("resetPass2").value = "";
    if (data.token) { token = data.token; store.set("token", token); }
    if (data.user) me = data.user;
    showAuthForm(); hideAuth();
    toast("Password reset — you're signed in 🔑");
    await boot(true);
  } catch (err) {
    if (err.status === 404)
      $("resetConfirmState").textContent =
        "Password reset needs the updated server — this server doesn't support it yet. Your password is unchanged.";
    else
      $("resetConfirmState").textContent =
        "Couldn't reset: " + err.message + " The link may have expired — request a fresh one.";
  }
  $("resetConfirmGo").disabled = false;
};
/* Reset links land as /?reset=<token>: capture it, strip it from the
   URL immediately so it doesn't linger in history, show the form. */
function captureResetToken() {
  try {
    const params = new URLSearchParams(location.search);
    const t = params.get("reset");
    if (!t) return false;
    pendingResetToken = t;
    params.delete("reset");
    const qs = params.toString();
    history.replaceState(null, "", location.pathname + (qs ? "?" + qs : "") + location.hash);
    return true;
  } catch { return false; }
}
function signOut(expired) {
  token = null; me = null; activeSesh = null;
  conversationId = null; settings = {};
  if (typeof stashItems !== "undefined") stashItems = [];
  if (typeof journal !== "undefined") journal = [];
  if (typeof galleryItems !== "undefined") galleryItems = [];
  if (typeof galleryUsage !== "undefined") { galleryUsage = null; galleryLegacy = false; }
  if (typeof seshData !== "undefined") seshData = null;
  if (typeof doses30 !== "undefined") doses30 = [];
  if (typeof editImage !== "undefined") editImage = null;
  if (typeof scanImage !== "undefined") scanImage = null;
  try {
    if (typeof clockTimer !== "undefined" && clockTimer) { clearInterval(clockTimer); clockTimer = null; }
    if (typeof edibleTimer !== "undefined" && edibleTimer) { clearInterval(edibleTimer); edibleTimer = null; }
    if (typeof wdTimer !== "undefined" && wdTimer) { clearInterval(wdTimer); wdTimer = null; }
    if (typeof breathTimer !== "undefined" && breathTimer) { clearInterval(breathTimer); breathTimer = null; }
  } catch {}
  try {
    Object.keys(localStorage).forEach(k => {
      if (k.startsWith("sbw_") && k !== "sbw_theme" && k !== "sbw_age21") localStorage.removeItem(k);
    });
  } catch {}
  if (chatEl) { chatEl.innerHTML = ""; syncQuickPrompts(); }
  if (expired) toast("Session expired — sign in again. 🌿");
  if (window.__stagec) __stagec.onSignOut();
  showAuth();
}
$("logoutBtn").onclick = () => { signOut(false); toast("Signed out. See you next sesh. 🌿"); };

async function loadHistory() {
  try {
    if (!conversationId) {
      const data = await api("/v1/conversations");
      if (data.conversations?.length) {
        conversationId = data.conversations[0].id;
        store.set("conversationId", conversationId);
      }
    }
    if (conversationId) {
      const data = await api("/v1/conversations/" + conversationId + "/messages");
      const msgs = (data.messages || []).slice(-30);
      if (msgs.length) {
        store.set("cacheChat_" + conversationId, msgs.map(m => ({ role: m.role, content: m.content })));
        chatEl.innerHTML = "";
        msgs.forEach(m => addMsg(m.content, m.role === "user" ? "me" : "bot"));
        return true;
      }
    }
  } catch {
    const cached = store.get("cacheChat_" + (conversationId || "local"), null) || store.get("cacheLastChat", []);
    if (cached && cached.length) {
      chatEl.innerHTML = "";
      cached.forEach(m => addMsg(m.content, m.role === "user" ? "me" : "bot"));
      addMsg("📴 Offline — this is your cached chat. New doses will queue and sync when you're back.", "bot");
      return true;
    }
    conversationId = null; store.del("conversationId");
  }
  return false;
}

async function boot(fresh) {
  paintTheme(); paintTts(); setVibe(vibeIdx, true);
  if (pendingResetToken) {
    $("authGate").hidden = false;
    $("authForm").hidden = true; $("resetReq").hidden = true;
    $("resetConfirm").hidden = false;
    $("resetConfirmState").textContent = "";
    $("resetPass").focus();
    return;
  }
  if (!store.get("age21", false)) { $("ageGate").hidden = false; return; }
  if (!token) { showAuth(); return; }
  hideAuth();
  let offlineBoot = false;
  try {
    const data = await api("/v1/me");
    me = data.user;
    settings = mergeServerSettings(me && me.settings);
    const pending = store.get("pendingSettings", null);
    if (pending) applySettingsPatchLocally(pending);
    store.set("settingsCache", settings);
    applySettings();
    paintSettingsForm();
    // Retry anything queued, and keep the server's timezone current so
    // day boundaries (doses today, check-ins) use this device's day.
    const tz = deviceTimeZone();
    if (pending) retryPendingSettings();
    else if (tz && settings.timezone !== tz)
      syncSettingsPatch({ settings: { timezone: tz } }, {});
  } catch (err) {
    if (!token) return; // 401 triggered signOut
    offlineBoot = true;
    settings = store.get("settingsCache", {}) || {};
    applySettings();
    paintSettingsForm();
    if (store.get("pendingSettings", null)) showSettingsSyncFailure(false);
    toast("📴 Offline mode — showing cached data.");
  }
  const hadHistory = await loadHistory();
  if (!hadHistory) {
    chatEl.innerHTML = "";
    addMsg("Yo" + (me?.display_name ? " " + me.display_name : "") + ", I'm SeshBud — now on the web, synced with your app. Pick a vibe above, tap the orb to talk, or open 🧰 for your sesh tools. 🌿", "bot");
  } else if (fresh) {
    toast("Signed in — welcome back 🌿");
  }
  paintNet();
  if (window.__stagec) __stagec.onBoot();
  if (!offlineBoot) {
    syncDoseQueue(); refreshSession(); refreshStash(); refreshJournal(); paintTbreak(); refreshSweetSpot();
  } else {
    refreshStash(); refreshJournal(); paintTbreak();
  }
}
$("ageYes").onclick = () => { store.set("age21", true); $("ageGate").hidden = true; boot(false); };

/* ---------- drawer ---------- */
function openDrawer(tab) {
  $("drawer").classList.add("open");
  if (tab) switchTab(tab);
}
function switchTab(name) {
  document.querySelectorAll(".tab").forEach(t => t.setAttribute("aria-selected", String(t.dataset.tab === name)));
  ["session", "toolkit", "create", "social", "rooms", "history", "memory", "journal", "settings"].forEach(n => $("pane-" + n).hidden = n !== name);
  if (name === "create") refreshGallery();
  if (name === "session") { refreshSession(); refreshStash(); refreshSweetSpot(); }
  if (name === "history") refreshHistory();
  if (name === "memory") refreshMemories();
  if (name === "journal") refreshJournal();
  if (name === "settings") paintSettingsForm();
  if (name === "rooms") { refreshRooms(); if (roomCurrent) startRoomPoll(5000); }
  else stopRoomPoll();
  if (window.__stagec) __stagec.onTab(name);
}
document.querySelectorAll(".tab").forEach(t => t.onclick = () => switchTab(t.dataset.tab));
$("panelBtn").onclick = () => { const open = $("drawer").classList.toggle("open"); $("panelBtn").setAttribute("aria-expanded", String(open)); };
$("drawerClose").onclick = () => { $("drawer").classList.remove("open"); $("panelBtn").setAttribute("aria-expanded", "false"); };
$("clockBtn").onclick = () => { if (!token) { showAuth(); return; } openDrawer("session"); };

/* ---------- sesh / doses / check-in ---------- */
let clockTimer = null, hydrationAt = 0;
function fmtDur(ms) {
  const s = Math.max(0, Math.floor(ms / 1000));
  const h = Math.floor(s / 3600), m = Math.floor(s % 3600 / 60), sec = s % 60;
  return (h ? h + ":" : "") + m + ":" + String(sec).padStart(2, "0");
}
function paintClock() {
  const btn = $("clockBtn");
  if (activeSesh) {
    const elapsed = Date.now() - new Date(activeSesh.started_at).getTime();
    $("clockTxt").textContent = fmtDur(elapsed);
    $("arc").style.strokeDashoffset = 94.2 * (1 - (elapsed / 1000 % 1200) / 1200);
    btn.classList.add("live");
    $("seshState").textContent = "🌿 " + (activeSesh.strain_name || activeSesh.method) + " · " + fmtDur(elapsed);
    $("seshToggle").textContent = "End sesh";
    if (elapsed > hydrationAt) {
      hydrationAt = elapsed + 20 * 60 * 1000;
      // 3.0.0: match Android — only when the reminder setting is on
      // and outside local quiet hours (22:00-08:00 default).
      const hour = new Date().getHours();
      const quiet = hour >= 22 || hour < 8;
      if (elapsed > 60 * 1000 && settings.hydrationReminders && !quiet)
        addMsg("Hydration check! Water time. 💧", "bot");
    }
  } else {
    $("clockTxt").textContent = "Start sesh";
    $("arc").style.strokeDashoffset = 94.2;
    btn.classList.remove("live");
    $("seshState").textContent = "No active sesh";
    $("seshToggle").textContent = "Start sesh";
    hydrationAt = 0;
  }
}
async function refreshSession() {
  if (!token) return;
  try {
    seshData = await api("/v1/sesh");
    activeSesh = seshData.active;
    await refreshTolerance(); // doses30, for the local-day count below
    const st = seshData.stats || {};
    // Doses today by this device's local day, not the server's UTC day:
    // merge the server list with the 30-day list and filter locally.
    const todayKey = localDayKey();
    const byId = new Map();
    [...(seshData.dosesToday || []), ...doses30].forEach(d => {
      if (d && localDayKey(d.logged_at) === todayKey) byId.set(d.id ?? d.logged_at, d);
    });
    const localDosesToday = [...byId.values()]
      .sort((a, b) => new Date(b.logged_at) - new Date(a.logged_at));
    seshData.dosesToday = localDosesToday;
    $("seshStats").textContent =
      "Sessions this week: " + (st.sessionsThisWeek ?? 0) +
      " · Doses today: " + localDosesToday.length +
      (st.daysSinceLastDose != null && st.daysSinceLastDose >= 1 ? " · T-break day " + st.daysSinceLastDose : "");
    paintClock();
    clearInterval(clockTimer);
    if (activeSesh) clockTimer = setInterval(paintClock, 1000);
    paintDoses(localDosesToday);
    paintEdibleWarn();
    paintCheckin(seshData.checkins || []);
    drawOnset(localDosesToday);
  } catch (err) { $("seshStats").textContent = err.message; }
}
$("seshToggle").onclick = async () => {
  if (!token) { showAuth(); return; }
  try {
    if (activeSesh) {
      const started = new Date(activeSesh.started_at).getTime();
      await api("/v1/sesh/" + activeSesh.id + "/end", { body: {} });
      addMsg("Sesh wrapped at " + Math.round((Date.now() - started) / 60000) + " min. Hydrate and grab a snack. 💧", "bot");
    } else {
      const data = await api("/v1/sesh/start", { body: { method: $("seshMethod").value, strainName: $("seshStrain").value.trim() } });
      addMsg("Sesh clock started" + (data.session.strain_name ? " with " + data.session.strain_name : "") + ". I'll nudge you to hydrate every 20 minutes. 💧", "bot");
    }
    refreshSession();
  } catch (err) { toast(err.message); }
};
function paintDoses(doses) {
  const list = $("doseList");
  const queued = store.get("doseQueue", []) || [];
  list.innerHTML = (doses.length || queued.length) ? "" : '<div class="sub">No doses logged today.</div>';
  queued.forEach(q => {
    const row = document.createElement("div"); row.className = "item";
    row.innerHTML = '<div class="grow"><div class="t">📴 ' + esc(q.body.strainName || q.body.method) + '</div><div class="s">queued offline — syncs when back online</div></div>';
    list.appendChild(row);
  });
  doses.forEach(d => {
    const row = document.createElement("div"); row.className = "item";
    const feelingAt = d.onset_feeling_at || d.feeling_at || d.feelingAt;
    const peakingAt = d.onset_peak_at || d.peaking_at || d.onset_peaking_at || d.peakingAt;
    const onsetNote = [feelingAt ? "feeling it " + new Date(feelingAt).toLocaleTimeString([], { hour: "numeric", minute: "2-digit" }) : "",
      peakingAt ? "peaking " + new Date(peakingAt).toLocaleTimeString([], { hour: "numeric", minute: "2-digit" }) : ""].filter(Boolean).join(" · ");
    row.innerHTML = '<div class="grow"><div class="t">' + esc(d.strain_name || d.method) + '</div><div class="s">' +
      esc([d.method, d.amount_label, d.mg ? d.mg + "mg" : "", new Date(d.logged_at).toLocaleTimeString([], { hour: "numeric", minute: "2-digit" }), onsetNote].filter(Boolean).join(" · ")) + "</div></div>";
    [["feeling", "🌱 Feeling it", feelingAt], ["peaking", "✨ Peaking", peakingAt]].forEach(([stage, label, already]) => {
      const b = document.createElement("button");
      b.className = "btn small ghost"; b.textContent = already ? "✓ " + label : label;
      b.disabled = !!already;
      b.setAttribute("aria-label", "Mark " + stage + " for this dose");
      b.onclick = async () => {
        b.disabled = true;
        try {
          await api("/v1/doses/" + d.id + "/onset", { method: "PATCH", body: { phase: stage } });
          toast(stage === "feeling" ? "🌱 Noted — feeling it" : "✨ Noted — peaking");
          refreshSession(); refreshSweetSpot();
        } catch (e) { b.disabled = false; toast(e.message); }
      };
      row.appendChild(b);
    });
    const del = document.createElement("button"); del.className = "ib"; del.textContent = "✕"; del.setAttribute("aria-label", "Delete dose");
    del.onclick = async () => { try { await api("/v1/doses/" + d.id, { method: "DELETE" }); refreshSession(); } catch (e) { toast(e.message); } };
    row.appendChild(del); list.appendChild(row);
  });
}
let syncingQueue = false;
async function syncDoseQueue() {
  if (syncingQueue || !token || !navigator.onLine) { paintNet(); return; }
  let queue = store.get("doseQueue", []) || [];
  if (!queue.length) { paintNet(); return; }
  syncingQueue = true;
  try {
    const left = [];
    for (const q of queue) {
      try {
        const synced = await api("/v1/doses", { body: q.body });
        if (q.stashId && !(synced && synced.deduped)) {
          const item = stashItems.find(x => x.id === q.stashId);
          if (item) {
            const nextGrams = Math.max(0, Math.round((Number(item.grams) - 0.5) * 100) / 100);
            item.grams = nextGrams;
            await api("/v1/stash/" + q.stashId, { method: "PATCH", body: { grams: nextGrams } }).catch(() => {});
          }
        }
      } catch (err) {
        const msg = String(err?.message || "");
        // Drop permanent client validation/missing-ref errors (keep 401/429/5xx/network).
        if (/^Invalid dose|Sesh not found|400|404/i.test(msg)) continue;
        left.push(q);
      }
    }
    store.set("doseQueue", left);
    paintNet();
    if (left.length < queue.length) { toast("📴→🌿 Queued dose(s) synced"); refreshSession(); refreshStash(); }
  } finally {
    syncingQueue = false;
  }
}
function paintEdibleWarn() {
  const el = $("edibleWarn"); if (!el) return;
  const left = $("doseMethod").value === "edible" ? recentEdibleWait() : null;
  if (!left) { el.hidden = true; el.innerHTML = ""; return; }
  el.hidden = false;
  el.innerHTML = "⚠️ <strong>Edible guardrail:</strong> your last edible may still be kicking in — about <strong>" +
    left + " min</strong> left in the wait window. Re-dosing now is how people end up way too high. ";
  const b = document.createElement("button");
  b.className = "btn small"; b.textContent = "⏱️ Start " + left + "-min wait timer";
  b.onclick = () => startEdibleTimer(left);
  el.appendChild(b);
}
$("doseMethod").addEventListener("change", paintEdibleWarn);
$("doseAdd").onclick = async () => {
  if (!token) { showAuth(); return; }
  const method = $("doseMethod").value;
  if (method === "edible") {
    paintEdibleWarn();
    const left = recentEdibleWait();
    if (left && !confirm("⚠️ Edible guardrail: ~" + left + " min left in your wait window. Log another edible anyway?")) return;
  }
  const mgMatch = $("doseAmount").value.match(/(\d+(?:\.\d+)?)\s*mg/i);
  const body = {
    idempotencyKey: (crypto.randomUUID ? crypto.randomUUID() :
      "xxxxxxxx-xxxx-4xxx-yxxx-xxxxxxxxxxxx".replace(/[xy]/g, c => {
        const r = Math.random() * 16 | 0;
        return (c === "x" ? r : (r & 0x3 | 0x8)).toString(16);
      })),
    method,
    amountLabel: $("doseAmount").value.trim(),
    strainName: $("doseStrain").value.trim() || (activeSesh?.strain_name || ""),
    ...(mgMatch ? { mg: Number(mgMatch[1]) } : {}),
    ...(activeSesh ? { sessionId: activeSesh.id } : {})
  };
  const stashId = $("doseStash").value || null;
  if (!navigator.onLine) {
    const q = store.get("doseQueue", []) || [];
    q.push({ body, stashId, queuedAt: new Date().toISOString() });
    store.set("doseQueue", q);
    $("doseAmount").value = ""; paintNet();
    paintDoses(seshData?.dosesToday || []);
    toast("📴 Offline — dose queued, will sync automatically");
    return;
  }
  try {
    const logged = await api("/v1/doses", { body });
    if (stashId && !(logged && logged.deduped)) {
      const item = stashItems.find(x => x.id === stashId);
      if (item) await api("/v1/stash/" + stashId, { method: "PATCH", body: { grams: Math.max(0, Math.round((item.grams - 0.5) * 100) / 100) } });
      refreshStash();
    }
    $("doseAmount").value = "";
    toast(logged && logged.deduped ? "Already logged — no double dose 🌿" : "Dose logged 🌿");
    if (method === "edible") offerEdibleTimer();
    refreshSession();
  } catch (err) {
    if (!navigator.onLine || /failed to fetch|network/i.test(err.message)) {
      const q = store.get("doseQueue", []) || [];
      q.push({ body, stashId, queuedAt: new Date().toISOString() });
      store.set("doseQueue", q); paintNet(); paintDoses(seshData?.dosesToday || []);
      toast("📴 Connection dropped — dose queued for sync");
    } else toast(err.message);
  }
};
const checkVals = { mood: 3, sleep: 3, pain: 3 };
document.querySelectorAll(".seg").forEach(seg => {
  const key = seg.dataset.check;
  for (let i = 1; i <= 5; i++) {
    const b = document.createElement("button");
    b.textContent = i; b.setAttribute("aria-pressed", String(checkVals[key] === i));
    b.setAttribute("aria-label", key + " " + i + " of 5");
    b.onclick = () => { checkVals[key] = i; seg.querySelectorAll("button").forEach((x, j) => x.setAttribute("aria-pressed", String(j + 1 === i))); };
    seg.appendChild(b);
  }
});
function paintCheckin(checkins) {
  const today = localDayKey();
  const t = checkins.find(c => String(c.day).slice(0, 10) === today);
  if (t) {
    checkVals.mood = t.mood; checkVals.sleep = t.sleep; checkVals.pain = t.pain;
    document.querySelectorAll(".seg").forEach(seg => {
      const key = seg.dataset.check;
      seg.querySelectorAll("button").forEach((x, j) => x.setAttribute("aria-pressed", String(j + 1 === checkVals[key])));
    });
    $("checkState").textContent = "Checked in today: mood " + t.mood + " · sleep " + t.sleep + " · pain " + t.pain + ". SeshBud sees this in chat.";
  }
  const latest = checkins[0];
  if (latest) {
    $("playlistHint").textContent = latest.mood <= 2
      ? "Mood's been low (" + latest.mood + "/5) — a mellow playlist might help. Paste a Spotify/YouTube link per vibe."
      : latest.mood >= 4
        ? "Mood's up (" + latest.mood + "/5) — match it with something bright. Paste a Spotify/YouTube link per vibe."
        : "Paste a Spotify or YouTube playlist link per vibe — saved on this device.";
  }
}
$("checkSave").onclick = async () => {
  if (!token) { showAuth(); return; }
  try {
    await api("/v1/checkins", { body: { ...checkVals, note: $("checkNote").value.trim() } });
    toast("Check-in saved 🌿");
    refreshSession();
  } catch (err) { toast(err.message); }
};

/* ---------- onset curve ---------- */
const ONSET = { flower: [20, 40], vape: [15, 32], dab: [10, 26], edible: [90, 80], other: [30, 50] };
function drawOnset(doses) {
  const cv = $("onsetCanvas"), cx = cv.getContext("2d");
  const W = cv.width, H = cv.height;
  cx.clearRect(0, 0, W, H);
  const now = Date.now(), start = now - 3 * 3600e3, end = now + 2 * 3600e3;
  const levelAt = t => doses.reduce((sum, d) => {
    const [peakMin, sigmaMin] = ONSET[d.method] || ONSET.other;
    const peak = new Date(d.logged_at).getTime() + peakMin * 60000;
    const x = (t - peak) / (sigmaMin * 60000);
    return sum + Math.exp(-x * x);
  }, 0);
  let max = 0.001;
  for (let x = 0; x <= W; x += 4) max = Math.max(max, levelAt(start + (end - start) * x / W));
  const hue = getComputedStyle(root).getPropertyValue("--h") || 140;
  cx.beginPath();
  for (let x = 0; x <= W; x += 4) {
    const t = start + (end - start) * x / W;
    const y = H - 24 - (levelAt(t) / max) * (H - 60);
    x === 0 ? cx.moveTo(x, y) : cx.lineTo(x, y);
  }
  cx.strokeStyle = "hsl(" + hue + " 45% 42%)"; cx.lineWidth = 4; cx.stroke();
  cx.lineTo(W, H - 24); cx.lineTo(0, H - 24); cx.closePath();
  cx.fillStyle = "hsla(" + hue + ",45%,38%,.18)"; cx.fill();
  const nowX = (now - start) / (end - start) * W;
  cx.strokeStyle = "#c9a227"; cx.lineWidth = 3;
  cx.beginPath(); cx.moveTo(nowX, 10); cx.lineTo(nowX, H - 24); cx.stroke();
  cx.fillStyle = "#c9a227"; cx.font = "bold 22px system-ui";
  cx.fillText("now", Math.min(W - 52, nowX + 8), 32);
  if (!doses.length) { $("onsetPhase").textContent = "Log a dose and I'll sketch where you're at. Rough estimate only — your body, your call."; return; }
  const cur = levelAt(now), soon = levelAt(now + 15 * 60000);
  const phase = cur < 0.08 ? "barely started — give it time" : soon > cur * 1.05 ? "rising 📈" : soon < cur * 0.92 ? "coming down 🌙" : "peaking ✨";
  $("onsetPhase").textContent = "Estimate: you're " + phase + " (from " + doses.length + " dose" + (doses.length > 1 ? "s" : "") + " today). Not medical advice.";
}

/* ---------- tolerance + T-break ---------- */
async function refreshTolerance() {
  if (!token) return;
  try {
    const data = await api("/v1/doses?days=30");
    doses30 = data.doses || [];
    const weekAgo = Date.now() - 7 * 86400e3;
    const d7 = doses30.filter(d => new Date(d.logged_at).getTime() >= weekAgo).length;
    const sessionsWeek = seshData?.stats?.sessionsThisWeek ?? 0;
    const pct = Math.min(100, Math.round(d7 * 8 + sessionsWeek * 6));
    $("tolBar").style.width = pct + "%";
    $("tolLabel").textContent = pct < 25 ? "🌱 Low" : pct < 55 ? "🌿 Building" : pct < 85 ? "🔥 High" : "🌶️ Spicy";
    $("tolDetail").textContent = d7 + " doses + " + sessionsWeek + " sessions in the last 7 days · " + doses30.length + " doses in 30 days.";
    paintWeeklySpend();
  } catch { /* tolerance is best-effort; doses30 may be stale */ }
}
function paintTbreak() {
  const el = $("tbreakState");
  if (!me?.tbreak_target_days || !me?.tbreak_started_at) { el.textContent = "No T-break planned."; return; }
  const startKey = localDayKey(me.tbreak_started_at);
  const day = Math.round((Date.parse(localDayKey() + "T12:00:00") -
    Date.parse(startKey + "T12:00:00")) / 86400e3) + 1;
  const left = me.tbreak_target_days - day + 1;
  el.textContent = left > 0
    ? "T-break day " + Math.min(day, me.tbreak_target_days) + " of " + me.tbreak_target_days + " — " + left + " day" + (left === 1 ? "" : "s") + " to go. You got this. 💪"
    : "T-break complete (" + me.tbreak_target_days + " days)! First sesh back: start low. 🌿";
}
$("tbreakStart").onclick = async () => {
  const days = Number($("tbreakDays").value);
  if (!days || days < 1) { toast("Pick a target number of days."); return; }
  try {
    const data = await api("/v1/me", { method: "PATCH", body: { tbreakTargetDays: days, tbreakStartedAt: new Date().toISOString() } });
    me = data.user; paintTbreak(); toast("T-break started — day 1 of " + days + " 💪");
  } catch (err) { toast(err.message); }
};
$("tbreakClear").onclick = async () => {
  try {
    const data = await api("/v1/me", { method: "PATCH", body: { tbreakTargetDays: null, tbreakStartedAt: null } });
    me = data.user; paintTbreak(); toast("T-break cleared.");
  } catch (err) { toast(err.message); }
};

/* ---------- stash ---------- */
function paintWeeklySpend() {
  const el = $("weeklySpend"); if (!el) return;
  const local = computeSpendRunway(doses30, stashItems, Date.now());
  // Prefer the backend insights estimate when we have it (same
  // semantics); fall back to the identical local computation.
  const backendEst = insightsSpend && isFinite(Number(insightsSpend.estimated))
    && insightsSpend.estimated !== null ? Number(insightsSpend.estimated) : null;
  const spend = backendEst !== null ? backendEst : local.estimated;
  const budget = effectiveWeeklyBudget();
  const runwayDays = local.estimatedDaysLeft !== null ? local.estimatedDaysLeft
    : (insightsRunway && insightsRunway.estimatedDaysLeft != null
        ? Number(insightsRunway.estimatedDaysLeft) : null);
  let text;
  if (spend === null) {
    text = "Est. value used (7d): add $/gram to stash items to estimate it" +
      (local.weeklyGrams ? " (" + local.weeklyGrams + "g logged, excl. edibles)" : "");
  } else {
    text = "Est. value used (7d, excl. edibles): $" + spend.toFixed(2) +
      (budget ? " of $" + budget.toFixed(0) + " weekly budget" + (spend > budget ? " — over budget ⚠️" : "")
              : " · set a weekly budget below");
  }
  if (runwayDays !== null && local.runwayGrams > 0)
    text += " · ~" + runwayDays + "d runway at your 7d pace (excl. edibles)";
  if (local.stashValue > 0) text += " · stash on hand ~$" + local.stashValue.toFixed(2);
  el.textContent = text;
  el.title = (insightsSpend && insightsSpend.basis) ||
    ("Last 7 days of logged flower/vape/dab amounts (" + local.weeklyGrams + "g" +
     (local.assumedDoses ? ", incl. " + local.assumedDoses + " dose(s) assumed at 0.5g" : "") +
     ") at your average stash price. Edibles are not included.");
  $("budgetBar").style.width = budget && spend !== null
    ? Math.min(100, spend / budget * 100) + "%" : "0%";
  if (budget) $("weeklyBudget").value = budget;
}
$("budgetSave").onclick = async () => {
  const v = Math.max(0, Number($("weeklyBudget").value) || 0);
  store.set("weeklyBudget", v); paintWeeklySpend();
  const res = await syncSettingsPatch({ settings: { weeklyBudget: v } }, { toast: true });
  if (res.ok) toast(v ? "Weekly budget set: $" + v : "Weekly budget cleared");
};
async function refreshStash() {
  if (!token) return;
  try {
    const data = await api("/v1/stash");
    stashItems = data.items || [];
    store.set("cacheStash", stashItems);
    const list = $("stashList");
    list.innerHTML = stashItems.length ? "" : '<div class="sub">Stash is empty. Add what you have on hand.</div>';
    stashItems.forEach(item => {
      const row = document.createElement("div"); row.className = "item";
      const meta = [item.type,
        (item.thc_percent ?? item.thcPercent) != null ? "THC " + (item.thc_percent ?? item.thcPercent) + "%" : "",
        (item.cbd_percent ?? item.cbdPercent) != null ? "CBD " + (item.cbd_percent ?? item.cbdPercent) + "%" : "",
        terpList(item.terpenes).join(", "),
        (item.price_per_gram ?? item.pricePerGram) != null ? "$" + Number(item.price_per_gram ?? item.pricePerGram).toFixed(2) + "/g" : "",
        item.notes || ""].filter(Boolean).join(" · ");
      row.innerHTML = '<div class="grow"><div class="t">' + esc(item.strain_name) + '</div><div class="s">' + esc(meta) + "</div></div>";
      const grams = document.createElement("div"); grams.className = "grams";
      const minus = document.createElement("button"); minus.textContent = "−"; minus.setAttribute("aria-label", "Use 0.5 grams of " + item.strain_name);
      const label = document.createElement("span"); label.textContent = Number(item.grams).toFixed(1) + "g";
      const plus = document.createElement("button"); plus.textContent = "+"; plus.setAttribute("aria-label", "Add 0.5 grams of " + item.strain_name);
      const adjust = async delta => {
        try {
          await api("/v1/stash/" + item.id, { method: "PATCH", body: { grams: Math.max(0, Math.round((item.grams + delta) * 100) / 100) } });
          refreshStash();
        } catch (e) { toast(e.message); }
      };
      minus.onclick = () => adjust(-0.5); plus.onclick = () => adjust(0.5);
      const del = document.createElement("button"); del.className = "ib"; del.textContent = "✕"; del.setAttribute("aria-label", "Remove " + item.strain_name);
      del.onclick = async () => { try { await api("/v1/stash/" + item.id, { method: "DELETE" }); refreshStash(); } catch (e) { toast(e.message); } };
      grams.append(minus, label, plus);
      row.append(grams, del);
      list.appendChild(row);
    });
    const sel = $("doseStash");
    sel.innerHTML = '<option value="">No stash deduction</option>' +
      stashItems.filter(s => s.grams > 0).map(s => '<option value="' + s.id + '">−0.5g from ' + esc(s.strain_name) + " (" + Number(s.grams).toFixed(1) + "g)</option>").join("");
    paintWeeklySpend();
  } catch (err) {
    const cached = store.get("cacheStash", []);
    if (cached.length && !stashItems.length) {
      stashItems = cached;
      $("stashList").innerHTML = '<div class="sub">📴 Offline — cached stash:</div>' +
        cached.map(i => '<div class="item"><div class="grow"><div class="t">' + esc(i.strain_name) + '</div><div class="s">' +
          esc([i.type, terpList(i.terpenes).join(", ")].filter(Boolean).join(" · ")) + "</div></div><span>" + Number(i.grams || 0).toFixed(1) + "g</span></div>").join("");
      paintWeeklySpend();
    } else $("stashList").innerHTML = '<div class="sub">' + esc(err.message) + "</div>";
  }
}
$("stashAdd").onclick = async () => {
  const name = $("stashName").value.trim();
  if (!name) { toast("Name the strain first."); return; }
  try {
    const thc = numOrNull($("stashThc").value), cbd = numOrNull($("stashCbd").value), ppg = numOrNull($("stashPrice").value);
    await api("/v1/stash", { body: { strainName: name, grams: Number($("stashGrams").value) || 0, type: $("stashType").value,
      thcPercent: thc, cbdPercent: cbd, pricePerGram: ppg,
      terpenes: terpList($("stashTerpenes").value) } });
    ["stashName","stashGrams","stashThc","stashCbd","stashPrice","stashTerpenes"].forEach(id => $(id).value = "");
    toast("Stashed 🌿"); refreshStash();
  } catch (err) { toast(err.message); }
};
"use strict";
/* ---------- edible timer ---------- */
let edibleEnd = null, edibleTimer = null;
function startEdibleTimer(mins) {
  mins = Math.max(1, Number(mins) || Number($("edibleMinutes").value) || 120);
  $("edibleMinutes").value = mins;
  clearInterval(edibleTimer);
  edibleEnd = Date.now() + mins * 60000;
  $("edibleToggle").textContent = "Cancel";
  if ("Notification" in window && Notification.permission === "default") Notification.requestPermission().catch(() => {});
  const tick = () => {
    const sec = Math.max(0, Math.round((edibleEnd - Date.now()) / 1000));
    $("edibleClock").textContent = Math.floor(sec / 3600) + ":" + String(Math.floor(sec % 3600 / 60)).padStart(2, "0") + ":" + String(sec % 60).padStart(2, "0");
    if (!sec) {
      clearInterval(edibleTimer); edibleEnd = null; $("edibleToggle").textContent = "Start wait";
      addMsg("Edible wait is up. Check in with yourself before taking more. 🍬", "bot");
      toast("🍬 Edible wait complete");
      if ("Notification" in window && Notification.permission === "granted") {
        try { new Notification("SeshBud", { body: "Edible wait is up. Check in with yourself first. 🍬" }); } catch {}
      }
    }
  };
  tick(); edibleTimer = setInterval(tick, 1000);
  toast("⏱️ Edible wait timer running (" + mins + " min)");
}
$("edibleToggle").onclick = () => {
  if (edibleEnd) {
    clearInterval(edibleTimer); edibleEnd = null;
    $("edibleClock").textContent = "2:00:00"; $("edibleToggle").textContent = "Start wait";
    return;
  }
  startEdibleTimer(Number($("edibleMinutes").value) || 120);
};

/* ---------- munchie roulette deluxe ---------- */
const DEFAULT_SNACKS = ["Nachos 🧀", "Cereal bowl 🥣", "Grilled cheese 🥪", "Ice cream 🍨", "Pizza rolls 🍕", "Popcorn 🍿", "Gummy worms 🐛", "PB&J 🥜", "Quesadilla 🌮", "Milkshake 🥤", "Fruit + Tajín 🍉", "Ramen upgrade 🍜"];
let favorites = store.get("favorites", DEFAULT_SNACKS);
function paintFavorites() {
  const list = $("favList");
  list.innerHTML = "";
  favorites.forEach((f, i) => {
    const row = document.createElement("div"); row.className = "item";
    row.innerHTML = '<div class="grow t">' + esc(f) + "</div>";
    const del = document.createElement("button"); del.className = "ib"; del.textContent = "✕"; del.setAttribute("aria-label", "Remove " + f);
    del.onclick = () => { favorites.splice(i, 1); store.set("favorites", favorites); paintFavorites(); };
    row.appendChild(del); list.appendChild(row);
  });
}
$("favAdd").onclick = () => {
  const v = $("favInput").value.trim();
  if (!v) return;
  favorites.push(v); store.set("favorites", favorites);
  $("favInput").value = ""; paintFavorites();
};
$("rouletteSpin").onclick = () => {
  const pool = favorites.length ? favorites : DEFAULT_SNACKS;
  const out = $("rouletteOut");
  $("orderLinks").hidden = true;
  let n = 0;
  const t = setInterval(() => {
    out.textContent = pool[Math.floor(Math.random() * pool.length)];
    if (++n > 16) {
      clearInterval(t);
      const pick = out.textContent.replace(/[^\p{L}\p{N} ]/gu, "").trim();
      const q = encodeURIComponent(pick);
      $("orderDD").href = "https://www.doordash.com/search/store/" + q;
      $("orderUE").href = "https://www.ubereats.com/search?q=" + q;
      $("orderMaps").href = "https://www.google.com/maps/search/" + q + "+near+me";
      $("orderLinks").hidden = false;
      addMsg("Roulette says: " + out.textContent + ". No arguments. 🍽️", "bot");
    }
  }, 80);
};
paintFavorites();

/* ---------- box breathing ---------- */
let breathTimer = null, breathCycles = 0;
function startBreathing() {
  if (breathTimer) return;
  const phases = ["Breathe in…", "Hold…", "Breathe out…", "Hold…"];
  let i = 0;
  const step = () => {
    $("breathPhase").textContent = phases[i % 4];
    $("breathBall").style.transform = (i % 4 === 0 || i % 4 === 1) ? "scale(1.7)" : "scale(1)";
    if (i > 0 && i % 4 === 0) { breathCycles++; $("breathCycles").textContent = "Cycles: " + breathCycles; }
    i++;
  };
  step(); breathTimer = setInterval(step, 4000);
  $("breathToggle").textContent = "Stop breathing";
}
function stopBreathing() {
  clearInterval(breathTimer); breathTimer = null;
  $("breathBall").style.transform = "";
  $("breathPhase").textContent = "4 · 4 · 4 · 4 — tap start";
  $("breathToggle").textContent = "Start breathing";
}
$("breathToggle").onclick = () => breathTimer ? stopBreathing() : startBreathing();

/* ---------- Ground Me (2.6.0, client-side) ---------- */
let groundTimer = null;
function paintGroundContact() {
  const name = String((settings && settings.groundMeContactName) || "").trim();
  $("groundContact").textContent = name
    ? "Your trusted contact: " + name + ". Reach out if company would help."
    : "No trusted contact saved yet — add a name in Settings, or just text someone you trust.";
  // The SMS link only acts when tapped; nothing is sent automatically.
  $("groundSms").href = "sms:?&body=" + encodeURIComponent(groundMeMessage(name));
}
function stopGroundPacer() {
  if (groundTimer) { clearInterval(groundTimer); groundTimer = null; }
  $("groundBall").style.transform = "";
  $("groundPhase").textContent = "Breathe with the circle — in as it grows, out as it shrinks.";
  $("groundBreathToggle").textContent = "Start breathing pacer";
}
function openGroundMe() {
  openDrawer("toolkit");
  $("groundMePanel").hidden = false;
  paintGroundContact();
  $("groundMeTool").scrollIntoView({ behavior: "smooth", block: "start" });
}
$("groundMeOpen").onclick = openGroundMe;
$("groundMeQuick").onclick = openGroundMe;
$("groundMeExit").onclick = () => {
  stopGroundPacer();
  $("groundMePanel").hidden = true;
  toast("Ground Me closed. Take care 🫂");
};
$("groundBreathToggle").onclick = () => {
  if (groundTimer) { stopGroundPacer(); return; }
  const phases = ["Breathe in slowly…", "Hold, easy…", "Breathe out slowly…", "Rest…"];
  let i = 0;
  const step = () => {
    $("groundPhase").textContent = phases[i % 4];
    $("groundBall").style.transform = (i % 4 === 0 || i % 4 === 1) ? "scale(1.7)" : "scale(1)";
    i++;
  };
  step(); groundTimer = setInterval(step, 4000);
  $("groundBreathToggle").textContent = "Stop pacer";
};
$("groundShare").onclick = async () => {
  const text = groundMeMessage(settings && settings.groundMeContactName);
  try {
    if (navigator.share) { await navigator.share({ text }); $("groundState").textContent = "Shared — help is on the way."; }
    else if (navigator.clipboard) { await navigator.clipboard.writeText(text); $("groundState").textContent = "Message copied — paste it to someone you trust."; }
    else $("groundState").textContent = text;
  } catch { $("groundState").textContent = "Share cancelled. The Text button works too — nothing sends until you tap send there."; }
};

/* ---------- onset simulator (2.6.0, client-side) ---------- */
function simCurveAt(t, onset, peak, duration) {
  if (t <= onset || t >= duration) return 0;
  if (t < peak) { const x = (t - onset) / Math.max(1, peak - onset); return x * x * (3 - 2 * x); }
  const x = (t - peak) / Math.max(1, duration - peak);
  return Math.cos(x * Math.PI / 2) ** 1.5;
}
function fmtRange(range) {
  const f = m => m < 90 ? m + " min" : (Math.round(m / 30) / 2) + " h";
  return f(range[0]) + "–" + f(range[1]);
}
function drawSimulator() {
  const method = $("simMethod").value;
  const mg = Number($("simMg").value);
  const offset = Math.min(720, Math.max(-720, Math.round(Number($("simOffset").value) || 0)));
  const plan = onsetSimPlan(method, mg,
    settings && settings.redoseBufferMinutes, settings && settings.dailySoftCapMg);
  const warn = $("simWarn");
  warn.hidden = !plan.warnings.length;
  warn.textContent = plan.warnings.join(" ");
  const r = plan.ranges;
  $("simOut").textContent =
    "Typical " + method + " ranges: first effects often " + fmtRange(r.onset) +
    " after the dose, strongest often around " + fmtRange(r.peak) +
    ", and effects can last " + fmtRange(r.duration) + " or longer. " +
    "Estimates only — food, tolerance, product and your body shift these a lot, " +
    "and this cannot tell where you are in the range. When in doubt, wait.";
  const cv = $("simCanvas"), cx = cv.getContext("2d");
  const W = cv.width, H = cv.height, base = H - 34, top = 18;
  cx.clearRect(0, 0, W, H);
  const tMin = -30, tMax = r.duration[1] + 60;
  const x = t => (t - tMin) / (tMax - tMin) * W;
  const amp = isFinite(mg) && mg > 0 ? Math.min(1, 0.35 + 0.65 * (mg / (mg + 20))) : 0.5;
  const y = v => base - v * amp * (base - top);
  const paths = [
    { onset: r.onset[0], peak: r.peak[0], duration: r.duration[0] },
    { onset: (r.onset[0] + r.onset[1]) / 2, peak: (r.peak[0] + r.peak[1]) / 2, duration: (r.duration[0] + r.duration[1]) / 2 },
    { onset: r.onset[1], peak: r.peak[1], duration: r.duration[1] }
  ];
  const pts = paths.map(path => {
    const out = [];
    for (let t = tMin; t <= tMax; t += 5) out.push([x(t), y(simCurveAt(t, path.onset, path.peak, path.duration))]);
    return out;
  });
  // Band between fast-typical and slow-typical (emerald), middle path gold.
  cx.beginPath();
  pts[0].forEach(([px, py], i) => i === 0 ? cx.moveTo(px, py) : cx.lineTo(px, py));
  [...pts[2]].reverse().forEach(([px, py]) => cx.lineTo(px, py));
  cx.closePath();
  cx.fillStyle = "hsla(140,50%,30%,.28)"; cx.fill();
  cx.beginPath();
  pts[1].forEach(([px, py], i) => i === 0 ? cx.moveTo(px, py) : cx.lineTo(px, py));
  cx.strokeStyle = "#c9a227"; cx.lineWidth = 4; cx.stroke();
  cx.strokeStyle = "hsla(45,45%,62%,.5)"; cx.lineWidth = 2;
  cx.beginPath(); cx.moveTo(0, base); cx.lineTo(W, base); cx.stroke();
  // "Now" marker: offset minutes from now means now sits at -offset.
  const nowX = x(-offset);
  if (nowX >= 0 && nowX <= W) {
    cx.strokeStyle = "#c9a227"; cx.lineWidth = 3;
    cx.beginPath(); cx.moveTo(nowX, 8); cx.lineTo(nowX, base); cx.stroke();
    cx.fillStyle = "#c9a227"; cx.font = "bold 20px system-ui";
    cx.fillText("now", Math.min(W - 52, nowX + 6), 28);
  }
  cx.fillStyle = "hsla(45,50%,68%,.9)"; cx.font = "18px system-ui";
  cx.fillText("dose", Math.max(2, x(0) + 4), H - 10);
  cx.fillText(fmtRange(r.duration), Math.max(2, W - 130), H - 10);
}
$("simDraw").onclick = drawSimulator;
$("simJump").onclick = () => {
  openDrawer("toolkit");
  drawSimulator();
  $("simTool").scrollIntoView({ behavior: "smooth", block: "start" });
};

/* ---------- vibe playlists ---------- */
function paintPlaylists() {
  const links = store.get("playlists", {});
  const list = $("playlistList");
  list.innerHTML = "";
  VIBES.forEach(v => {
    const row = document.createElement("div"); row.className = "item";
    const label = document.createElement("div");
    label.className = "grow";
    label.innerHTML = '<div class="t">' + v.e + " " + v.n + '</div>' +
      (links[v.n] ? '<div class="s">' + esc(links[v.n].slice(0, 42)) + "…</div>" : '<div class="s">No playlist yet</div>');
    const input = document.createElement("input");
    input.type = "url"; input.placeholder = "Paste Spotify/YouTube URL"; input.value = links[v.n] || "";
    input.setAttribute("aria-label", v.n + " playlist URL"); input.style.width = "150px";
    input.onchange = () => {
      const val = input.value.trim();
      if (val && !/^https:\/\//.test(val)) { toast("Playlist link must start with https://"); return; }
      links[v.n] = val; store.set("playlists", links); paintPlaylists();
      toast(v.n + " playlist saved 🎧");
    };
    const open = document.createElement("button");
    open.className = "btn small"; open.textContent = "Open";
    open.disabled = !links[v.n];
    open.onclick = () => {
      try {
        const u = new URL(links[v.n]);
        if (u.protocol !== "https:") throw new Error("unsafe");
        window.open(u.href, "_blank", "noopener,noreferrer");
      } catch { toast("Invalid playlist URL — must start with https://"); }
    };
    row.append(label, input, open);
    list.appendChild(row);
  });
}

function safeImageMime(m) {
  return /^image\/(jpeg|png|webp)$/.test(String(m || "")) ? String(m) : "image/jpeg";
}
function showSafeImg(container, src, alt) {
  if (!container) return;
  container.innerHTML = "";
  const im = document.createElement("img");
  im.src = src;
  im.alt = alt || "Image";
  im.style.cssText = "width:100%;border-radius:14px;border:1px solid var(--line)";
  container.appendChild(im);
}

/* ---------- create + gallery ---------- */
async function generateArt(prompt) {
  if (!token) { showAuth(); return null; }
  $("artState").textContent = "Painting… 🎨";
  const data = await api("/v1/images/generate", { body: { prompt } });
  const src = "data:" + safeImageMime(data.mimeType) + ";base64," + data.imageBase64;
  showSafeImg($("artOut"), src, "Generated art");
  $("artState").textContent = data.galleryId ? "Saved to your cloud vault ☁️" : "Done (vault save skipped).";
  refreshGallery();
  return data;
}
$("artGo").onclick = async () => {
  const prompt = $("artPrompt").value.trim();
  if (prompt.length < 3) { toast("Describe the art first."); return; }
  $("artGo").disabled = true;
  try { await generateArt(prompt); } catch (err) { $("artState").textContent = err.message; }
  $("artGo").disabled = false;
};
$("dailyArt").onclick = async () => {
  const strain = activeSesh?.strain_name || stashItems[0]?.strain_name || "cosmic bud";
  const day = new Date().toLocaleDateString([], { weekday: "long" });
  const prompt = "Maximalist poster art: a cannabis bud mascot with gold headphones, " + vibe().n.toLowerCase() +
    " mood, inspired by " + strain + ", matte emerald and antique gold, smoke swirls, " + day + " energy, rich detail, no text";
  $("artPrompt").value = prompt;
  $("dailyArt").disabled = true;
  try { await generateArt(prompt); } catch (err) { $("artState").textContent = err.message; }
  $("dailyArt").disabled = false;
};
let galleryLoaded = false, galleryItems = [], galleryTagTimer = null;
let galleryUsage = null, galleryLegacy = false;
const galFav = img => img.favorite === true || img.is_favorite === true || img.isFavorite === true;
const galTags = img => terpList(img.tags);
/* Signed thumb/full paths are relative to the API origin. */
const apiUrl = path => /^https?:\/\//i.test(String(path || ""))
  ? String(path) : API + (String(path).startsWith("/") ? path : "/" + path);
function paintGalleryUsage() {
  const text = galleryUsageText(galleryUsage);
  for (const id of ["galleryUsage", "profileGalleryUsage"]) {
    const el = $(id); if (!el) continue;
    el.hidden = !text; el.textContent = text;
  }
}
/* Legacy servers (live 2.1.0) have no thumbnails: fetch full images
   only as their tile scrolls near, at most 2 at a time, instead of
   firing every GET at once. Failures say so on the tile. */
let legacyQueue = [], legacyActive = 0, legacyObserver = null;
function pumpLegacyQueue() {
  while (legacyActive < 2 && legacyQueue.length) {
    const job = legacyQueue.shift();
    if (job.img._src) { job.el.src = job.img._src; continue; }
    legacyActive++;
    api("/v1/gallery/" + job.img.id)
      .then(d => {
        job.img._src = "data:" + safeImageMime(d.mimeType) + ";base64," + d.imageBase64;
        job.el.src = job.img._src;
      })
      .catch(() => { job.cap.textContent = "Couldn't load this image — tap Open to retry."; })
      .finally(() => { legacyActive--; pumpLegacyQueue(); });
  }
}
function queueLegacyThumb(img, el, cap) {
  if (!("IntersectionObserver" in window)) { legacyQueue.push({ img, el, cap }); pumpLegacyQueue(); return; }
  if (!legacyObserver) {
    legacyObserver = new IntersectionObserver(entries => {
      for (const e of entries) {
        if (!e.isIntersecting) continue;
        legacyObserver.unobserve(e.target);
        legacyQueue.push(e.target._legacyJob); pumpLegacyQueue();
      }
    }, { rootMargin: "240px" });
  }
  el._legacyJob = { img, el, cap };
  legacyObserver.observe(el);
}
async function openGalleryImage(img) {
  const viewer = $("galleryViewer");
  viewer.hidden = false;
  viewer.innerHTML = '<div class="sub">Loading full image…</div>';
  try {
    let src = null;
    if (img.fullUrl) src = apiUrl(img.fullUrl);
    else if (img._src) src = img._src;
    else {
      const d = await api("/v1/gallery/" + img.id);
      src = "data:" + safeImageMime(d.mimeType) + ";base64," + d.imageBase64;
      img._src = src;
    }
    viewer.innerHTML = "";
    const el = document.createElement("img");
    el.src = src; el.alt = img.file_name || "Vault art";
    el.style.cssText = "width:100%;border-radius:14px;border:1px solid var(--line)";
    el.onerror = () => {
      viewer.innerHTML = '<div class="sub">That image link expired or failed to load — hit Refresh, then Open again.</div>';
    };
    const close = document.createElement("button");
    close.className = "btn small ghost"; close.textContent = "Close";
    close.onclick = () => { viewer.hidden = true; viewer.innerHTML = ""; };
    viewer.append(el, close);
    viewer.scrollIntoView({ behavior: "smooth", block: "nearest" });
  } catch (e) {
    viewer.innerHTML = "";
    const msg = document.createElement("div");
    msg.className = "sub"; msg.textContent = "Couldn't open that image: " + e.message;
    viewer.appendChild(msg);
  }
}
function paintGallery() {
  const filter = $("galleryFilter").value;
  const tagQ = $("galleryTag").value.trim().toLowerCase();
  const images = galleryItems.filter(img =>
    (filter !== "favorites" || galFav(img)) &&
    (!tagQ || galTags(img).some(t => t.toLowerCase().includes(tagQ))));
  const grid = $("galleryGrid");
  grid.innerHTML = "";
  $("galleryState").textContent = galleryItems.length
    ? "Showing " + images.length + " of " + galleryItems.length + " piece(s)" +
      (galleryItems.some(galFav) ? " · ⭐ " + galleryItems.filter(galFav).length + " favorite(s)" : "") +
      (galleryLegacy ? " · Older server — no thumbnails yet, full images load as you scroll." : "")
    : "Vault is empty — generate something!";
  paintGalleryUsage();
  if (!images.length && galleryItems.length)
    grid.innerHTML = '<div class="sub">Nothing matches that filter.</div>';
  for (const img of images) {
    const fig = document.createElement("figure");
    const el = document.createElement("img");
    el.alt = img.file_name || img.prompt || "Vault art"; el.loading = "lazy"; el.decoding = "async";
    const cap = document.createElement("figcaption");
    cap.textContent = galTags(img).map(t => "#" + t).join(" ");
    if (img.thumbUrl) {
      el.src = apiUrl(img.thumbUrl);
      el.onerror = () => { cap.textContent = "Thumbnail didn't load — tap Open, or Refresh for a fresh link."; };
    } else if (img._src) el.src = img._src;
    else queueLegacyThumb(img, el, cap);
    const fav = document.createElement("button");
    fav.className = "fav"; fav.textContent = galFav(img) ? "⭐" : "☆";
    fav.setAttribute("aria-label", (galFav(img) ? "Unfavorite" : "Favorite") + " image");
    fav.setAttribute("aria-pressed", String(galFav(img)));
    fav.onclick = async () => {
      const next = !galFav(img);
      try {
        await api("/v1/gallery/" + img.id + "/meta", { method: "PATCH", body: { favorite: next, tags: galTags(img) } });
        img.favorite = next; paintGallery();
        toast(next ? "⭐ Favorited" : "Removed from favorites");
      } catch (e) { toast(e.message); }
    };
    const del = document.createElement("button");
    del.className = "del"; del.textContent = "✕"; del.setAttribute("aria-label", "Delete image");
    del.onclick = async () => {
      try { await api("/v1/gallery/" + img.id, { method: "DELETE" });
        galleryItems = galleryItems.filter(x => x.id !== img.id); paintGallery(); toast("Deleted from vault."); }
      catch (e) { toast(e.message); }
    };
    const btns = document.createElement("div"); btns.className = "gbtns";
    const open = document.createElement("button"); open.textContent = "🔍 Open";
    open.setAttribute("aria-label", "Open full image");
    open.onclick = () => openGalleryImage(img);
    const remix = document.createElement("button"); remix.textContent = "🪄 Remix";
    remix.setAttribute("aria-label", "Remix this image in the editor");
    remix.onclick = async () => {
      remix.disabled = true; remix.textContent = "Loading…";
      try {
        const d = img._src ? null : await api("/v1/gallery/" + img.id);
        const src = img._src || ("data:" + safeImageMime(d.mimeType) + ";base64," + d.imageBase64);
        img._src = src;
        editImage = { imageData: src.split(",")[1], imageMime: (src.match(/^data:([^;]+)/) || [])[1] || "image/jpeg" };
        showSafeImg($("editPreview"), src, "Image to remix");
        $("editState").textContent = "Remix loaded — describe the change and hit Edit. 🪄";
        $("editPrompt").focus();
        $("editPrompt").scrollIntoView({ behavior: "smooth", block: "center" });
      } catch (e) { toast(e.message); }
      remix.disabled = false; remix.textContent = "🪄 Remix";
    };
    const tagBtn = document.createElement("button"); tagBtn.textContent = "🏷️ Tags";
    tagBtn.setAttribute("aria-label", "Edit image tags");
    tagBtn.onclick = async () => {
      const val = prompt("Tags (comma separated):", galTags(img).join(", "));
      if (val === null) return;
      const tags = terpList(val).slice(0, 12);
      try {
        await api("/v1/gallery/" + img.id + "/meta", { method: "PATCH", body: { favorite: galFav(img), tags } });
        img.tags = tags; paintGallery(); toast("🏷️ Tags saved");
      } catch (e) { toast(e.message); }
    };
    btns.append(open, remix, tagBtn);
    fig.append(el, fav, del, btns, cap); grid.appendChild(fig);
  }
}
async function refreshGallery() {
  if (!token) return;
  try {
    const data = await api("/v1/gallery");
    const prev = Object.fromEntries(galleryItems.map(i => [i.id, i._src]));
    galleryItems = (data.images || []).slice(0, 48);
    galleryItems.forEach(i => { if (prev[i.id]) i._src = prev[i.id]; });
    galleryUsage = data.usage || null;
    galleryLegacy = !data.usage && !galleryItems.some(i => i.thumbUrl);
    paintGallery();
    galleryLoaded = true;
  } catch (err) { $("galleryState").textContent = err.message; }
}
/* Upload with a canvas thumbnail (~320px JPEG, kept under the
   server's 256 KB thumb cap). Older servers ignore thumbBase64 and
   still accept the upload; quota (413) is reported plainly. */
function canvasJpeg(img, maxPx, quality) {
  const scale = Math.min(1, maxPx / Math.max(img.naturalWidth, img.naturalHeight));
  const cv = document.createElement("canvas");
  cv.width = Math.max(1, Math.round(img.naturalWidth * scale));
  cv.height = Math.max(1, Math.round(img.naturalHeight * scale));
  cv.getContext("2d").drawImage(img, 0, 0, cv.width, cv.height);
  return cv.toDataURL("image/jpeg", quality).split(",")[1];
}
$("galleryUpload").onclick = () => {
  if (!token) { showAuth(); return; }
  const file = $("galleryFile").files && $("galleryFile").files[0];
  if (!file) { $("galleryUploadState").textContent = "Pick an image first, then hit Upload."; return; }
  const url = URL.createObjectURL(file);
  const img = new Image();
  img.onload = async () => {
    URL.revokeObjectURL(url);
    $("galleryUpload").disabled = true;
    $("galleryUploadState").textContent = "Uploading to your vault…";
    try {
      const imageBase64 = canvasJpeg(img, 1600, .88);
      let thumbBase64 = canvasJpeg(img, 320, .8);
      if (thumbBase64.length * 3 / 4 > 256 * 1024) thumbBase64 = canvasJpeg(img, 240, .65);
      if (thumbBase64.length * 3 / 4 > 256 * 1024) thumbBase64 = null;
      const body = { fileName: (file.name || "upload.jpg").slice(0, 120),
        mimeType: "image/jpeg", imageBase64 };
      if (thumbBase64) body.thumbBase64 = thumbBase64;
      await api("/v1/gallery", { body });
      $("galleryFile").value = "";
      $("galleryUploadState").textContent = "Saved to your cloud vault ☁️";
      toast("Uploaded to vault 🖼️");
      refreshGallery();
    } catch (err) {
      if (err.status === 413 || err.code === "gallery_quota_exceeded") {
        if (err.data && err.data.usage) { galleryUsage = err.data.usage; paintGalleryUsage(); }
        $("galleryUploadState").textContent =
          "Vault is full — this upload was not saved. " +
          (galleryUsageText(galleryUsage) || err.message) +
          ". Delete some art, then try again.";
      } else {
        $("galleryUploadState").textContent = "Upload failed: " + err.message;
      }
    }
    $("galleryUpload").disabled = false;
  };
  img.onerror = () => {
    URL.revokeObjectURL(url);
    $("galleryUploadState").textContent = "That file could not be read as an image.";
  };
  img.src = url;
};
$("galleryRefresh").onclick = refreshGallery;
$("galleryFilter").onchange = paintGallery;
$("galleryTag").addEventListener("input", () => {
  clearTimeout(galleryTagTimer);
  galleryTagTimer = setTimeout(paintGallery, 200);
});

/* ---------- social: sesh card ---------- */
let cardBlob = null, cardUrl = null;
(function restoreCardPrefs() {
  const cp = store.get("cardPrefs", null); if (!cp) return;
  if (cp.tpl) $("cardTemplate").value = cp.tpl;
  $("cardShowStrain").checked = cp.strain !== false;
  $("cardShowVibe").checked = cp.vibe !== false;
  $("cardShowDuration").checked = cp.duration !== false;
  $("cardShowDate").checked = cp.date !== false;
})();
$("cardMake").onclick = () => {
  const cv = document.createElement("canvas");
  cv.width = 1080; cv.height = 1350;
  const cx = cv.getContext("2d");
  const hue = vibe().h;
  const tpl = $("cardTemplate").value;
  store.set("cardPrefs", { tpl, strain: $("cardShowStrain").checked, vibe: $("cardShowVibe").checked,
    duration: $("cardShowDuration").checked, date: $("cardShowDate").checked });
  const palettes = {
    classic: ["hsl(" + hue + " 65% 14%)", "hsl(38 60% 16%)", "hsl(42 70% 14%)"],
    neon: ["hsl(38 45% 12%)", "hsl(8 40% 16%)", "hsl(140 45% 12%)"],
    gold: ["hsl(42 70% 12%)", "hsl(32 75% 16%)", "hsl(140 55% 12%)"],
    minimal: ["hsl(150 30% 7%)", "hsl(150 25% 10%)", "hsl(150 30% 7%)"]
  };
  const pal = palettes[tpl] || palettes.classic;
  const grad = cx.createLinearGradient(0, 0, 1080, 1350);
  grad.addColorStop(0, pal[0]); grad.addColorStop(.55, pal[1]); grad.addColorStop(1, pal[2]);
  cx.fillStyle = grad; cx.fillRect(0, 0, 1080, 1350);
  for (let i = 0; i < (tpl === "minimal" ? 14 : tpl === "gold" ? 110 : 60); i++) {
    cx.beginPath();
    cx.arc(Math.random() * 1080, Math.random() * 1350, 2 + Math.random() * 5, 0, 6.28);
    cx.fillStyle = "hsla(" + [140, 42, 18, 8][Math.floor(Math.random() * 4)] + ",50%,55%,.5)"; cx.fill();
  }
  const orbGrad = cx.createRadialGradient(460, 430, 40, 540, 520, 330);
  orbGrad.addColorStop(0, "hsla(" + hue + ",50%,52%,.95)");
  orbGrad.addColorStop(.6, "hsla(42,55%,42%,.8)");
  orbGrad.addColorStop(1, "hsla(38,50%,35%,0)");
  cx.fillStyle = orbGrad;
  cx.beginPath(); cx.arc(540, 520, 330, 0, 6.28); cx.fill();
  cx.textAlign = "center"; cx.fillStyle = "#c9a227";
  cx.font = "900 92px system-ui"; cx.fillText("SeshBud", 540, 210);
  cx.font = "600 40px system-ui"; cx.fillStyle = "#f3ead3";
  if ($("cardShowVibe").checked) cx.fillText(vibe().e + " " + vibe().n + " vibe", 540, 280);
  const strain = activeSesh?.strain_name || stashItems[0]?.strain_name || "Mystery strain";
  cx.font = "800 84px system-ui";
  cx.fillText($("cardShowStrain").checked ? strain.slice(0, 22) : "🌿🌿🌿", 540, 940);
  cx.font = "500 44px system-ui"; cx.fillStyle = "#cfe6d2";
  const dur = activeSesh ? fmtDur(Date.now() - new Date(activeSesh.started_at).getTime()) + " and counting" : "good vibes only";
  if ($("cardShowDuration").checked) cx.fillText(dur, 540, 1020);
  if ($("cardShowDate").checked)
    cx.fillText(new Date().toLocaleDateString([], { weekday: "long", month: "long", day: "numeric" }), 540, 1090);
  cx.font = "700 38px system-ui"; cx.fillStyle = "#c9a227";
  cx.fillText("🌿 seshbud-web.vercel.app", 540, 1240);
  cv.toBlob(blob => {
    if (cardUrl) URL.revokeObjectURL(cardUrl);
    cardBlob = blob;
    cardUrl = URL.createObjectURL(blob);
    showSafeImg($("cardOut"), cardUrl, "Your sesh card");
    const dl = $("cardDownload"); dl.href = cardUrl; dl.hidden = false;
    $("cardShare").hidden = !(navigator.canShare && navigator.canShare({ files: [new File([blob], "seshbud-card.png", { type: "image/png" })] }));
  }, "image/png");
};
$("cardShare").onclick = async () => {
  if (!cardBlob) return;
  try {
    await navigator.share({ files: [new File([cardBlob], "seshbud-card.png", { type: "image/png" })], title: "My SeshBud card 🌿" });
  } catch {}
};

/* ---------- social: strain battle ---------- */
async function refreshJournal() {
  if (!token) return;
  try {
    const data = await api("/v1/strains");
    journal = data.strains || data.items || [];
    store.set("cacheJournal", journal);
    const opts = journal.map((s, i) => '<option value="' + i + '">' + esc(s.strain) + " (" + s.rating + "/5)</option>").join("");
    $("battleA").innerHTML = opts; $("battleB").innerHTML = opts;
    if (journal.length > 1) $("battleB").selectedIndex = 1;
    paintBattle();
    paintJournalList();
    if (typeof refreshSweetSpot === "function") refreshSweetSpot();
  } catch {
    const cached = store.get("cacheJournal", []);
    if (cached.length && !journal.length) {
      journal = cached;
      const opts = journal.map((x, i) => '<option value="' + i + '">' + esc(x.strain) + " (" + x.rating + "/5)</option>").join("");
      $("battleA").innerHTML = opts; $("battleB").innerHTML = opts;
      paintBattle(); paintJournalList();
      $("jrState").textContent = "📴 Offline — cached journal (" + journal.length + " strains).";
    }
  }
}
function paintBattle() {
  const a = journal[Number($("battleA").value)], b = journal[Number($("battleB").value)];
  if (!a || !b) { $("battleCompare").textContent = "Log strains in the app journal to battle them here."; return; }
  $("battleCompare").textContent =
    a.strain + ": " + a.rating + "/5" + (a.effects ? " — " + a.effects : "") +
    "  ⚔️  " + b.strain + ": " + b.rating + "/5" + (b.effects ? " — " + b.effects : "");
}
$("battleA").onchange = paintBattle;
$("battleB").onchange = paintBattle;
$("battleGo").onclick = () => {
  const a = journal[Number($("battleA").value)], b = journal[Number($("battleB").value)];
  if (!a || !b) { toast("Log at least two strains in your journal first."); return; }
  $("drawer").classList.remove("open");
  sendChat("Strain battle! " + a.strain + " (I rated it " + a.rating + "/5" + (a.effects ? ", effects: " + a.effects : "") +
    ") vs " + b.strain + " (" + b.rating + "/5" + (b.effects ? ", effects: " + b.effects : "") +
    "). For a " + vibe().n.toLowerCase() + " vibe tonight, who wins and why? Keep it fun.");
};

/* ---------- sleepy wind-down ---------- */
let wdTimer = null;
$("wdStart").onclick = () => {
  setVibe(3, true);
  const mins = Number($("wdMinutes").value) || 20;
  const end = Date.now() + mins * 60000;
  const overlay = $("winddown");
  overlay.classList.add("on");
  overlay.setAttribute("aria-hidden", "false");
  openDrawer("toolkit");
  startBreathing();
  setTimeout(() => { try { $("wdCancel").focus(); } catch {} }, 100);
  const tick = () => {
    const left = Math.max(0, end - Date.now());
    const done = 1 - left / (mins * 60000);
    overlay.style.opacity = String(0.25 + done * 0.7);
    $("wdClock").textContent = fmtDur(left);
    $("wdPhase").textContent = left <= 0 ? "Lights out. Sleep well. 🌙" : "Dimming slowly… breathe calmly.";
    if (left <= 0) { clearInterval(wdTimer); wdTimer = null; stopBreathing(); }
  };
  tick(); clearInterval(wdTimer); wdTimer = setInterval(tick, 1000);
  toast("Wind-down started 🌙");
};
$("wdCancel").onclick = () => {
  clearInterval(wdTimer); wdTimer = null;
  $("winddown").classList.remove("on");
  $("winddown").setAttribute("aria-hidden", "true");
  $("winddown").style.opacity = "0";
  stopBreathing();
};


/* ---------- settings / profile (1.9.0) ---------- */
function applySettings() {
  if (settings.colorMode) { store.set("theme", normalizeColorMode(settings.colorMode)); paintTheme(); }
  if (window.__setSmokeMode) window.__setSmokeMode(settings.smokeMode || "full");
  if (settings.defaultMethod) {
    $("seshMethod").value = settings.defaultMethod;
    $("doseMethod").value = settings.defaultMethod;
  }
  if (settings.edibleTimerMinutes && !edibleEnd) {
    $("edibleMinutes").value = settings.edibleTimerMinutes;
    const m = settings.edibleTimerMinutes;
    $("edibleClock").textContent = Math.floor(m / 60) + ":" + String(m % 60).padStart(2, "0") + ":00";
  }
  root.style.setProperty("--ts", settings.textScale || 1);
}
function ensureSelectValue(sel, value) {
  if (value == null || value === "") return;
  if (![...sel.options].some(o => o.value === String(value))) {
    const opt = document.createElement("option");
    opt.value = String(value); opt.textContent = String(value) + " (from app)";
    sel.appendChild(opt);
  }
  sel.value = String(value);
}
function paintSettingsForm() {
  if (!me) return;
  const cs = settings.contextSources || {};
  $("setEmail").textContent = me.email ? "Signed in as " + me.email : "";
  $("setName").value = me.display_name || "";
  ensureSelectValue($("setPersona"), me.preferred_persona || "classic");
  $("setAutoMemory").checked = me.auto_memory !== false;
  $("setDeep").checked = me.deep_answers === true;
  $("setCustom").value = settings.customInstructions || "";
  ensureSelectValue($("setLength"), settings.responseLength || "balanced");
  $("ctxStash").checked = cs.stash !== false;
  $("ctxJournal").checked = cs.journal !== false;
  $("ctxSesh").checked = cs.sesh !== false;
  $("ctxCheckins").checked = cs.checkins !== false;
  $("ctxMemories").checked = cs.memories !== false;
  $("setPauseAutoMemory").checked = settings.pauseAutoMemory === true;
  $("setExcludeJournal").checked = settings.excludeJournalFromContext === true;
  $("setExcludeStash").checked = settings.excludeStashFromContext === true;
  $("setDailyCap").value = settings.dailySoftCapMg ?? 0;
  $("setRedoseBuffer").value = settings.redoseBufferMinutes ?? 90;
  $("setGroundContact").value = settings.groundMeContactName || "";
  const colorVal = normalizeColorMode(settings.colorMode, store.get("theme", "midnight"));
  ensureSelectValue($("setColor"), colorVal);
  ensureSelectValue($("setSmoke"), settings.smokeMode || "full");
  ensureSelectValue($("setMethod"), settings.defaultMethod || "flower");
  paintGalleryUsage();
  $("setEdible").value = settings.edibleTimerMinutes || 120;
  const vp = voicePrefs();
  $("voiceAutoSend").checked = vp.autoSend !== false;
  $("voiceSilence").value = vp.silenceSec || 2;
  $("voiceAutoListen").checked = vp.autoListen === true;
  if (window.__stagec) __stagec.onSettings();
  refreshPasskeysAndSessions();
}
$("settingsBtn").onclick = () => { if (!token) { showAuth(); return; } openDrawer("settings"); };
$("setSave").onclick = async () => {
  if (!token) { showAuth(); return; }
  const edible = Math.min(240, Math.max(5, Math.round(Number($("setEdible").value) || 120)));
  const voiceObj = {
    autoSend: $("voiceAutoSend").checked,
    silenceSec: Math.min(10, Math.max(1, Math.round(Number($("voiceSilence").value) || 2))),
    autoListen: $("voiceAutoListen").checked
  };
  store.set("voicePrefs", voiceObj);
  $("setSave").disabled = true; $("setState").textContent = "Saving…";
  const tz = deviceTimeZone();
  // Never send "": fall back to the stored mode, then Midnight. A
  // showcase/future value from the app round-trips unchanged.
  const colorMode = normalizeColorMode($("setColor").value,
    settings.colorMode || store.get("theme", "midnight"));
  const res = await syncSettingsPatch({
    displayName: $("setName").value.trim(),
    preferredPersona: $("setPersona").value,
    autoMemory: $("setAutoMemory").checked,
    deepAnswers: $("setDeep").checked,
    settings: {
      customInstructions: $("setCustom").value.slice(0, 1000),
      responseLength: $("setLength").value,
      contextSources: {
        stash: $("ctxStash").checked, journal: $("ctxJournal").checked,
        sesh: $("ctxSesh").checked, checkins: $("ctxCheckins").checked,
        memories: $("ctxMemories").checked
      },
      colorMode,
      smokeMode: $("setSmoke").value,
      defaultMethod: $("setMethod").value,
      edibleTimerMinutes: edible,
      weeklyBudget: effectiveWeeklyBudget(),
      ...(tz ? { timezone: tz } : {}),
      pauseAutoMemory: $("setPauseAutoMemory").checked,
      excludeJournalFromContext: $("setExcludeJournal").checked,
      excludeStashFromContext: $("setExcludeStash").checked,
      dailySoftCapMg: Math.min(10000, Math.max(0, Number($("setDailyCap").value) || 0)),
      redoseBufferMinutes: Math.min(720, Math.max(0, Math.round(Number($("setRedoseBuffer").value) || 0))),
      groundMeContactName: $("setGroundContact").value.trim().slice(0, 80),
      voice: voiceObj,
      // Android's split of the same voice settings, kept in step.
      handsFree: voiceObj.autoSend,
      voiceSilenceSeconds: voiceObj.silenceSec,
      autoListenAfterTts: voiceObj.autoListen
    }
  }, { toast: false });
  store.set("voicePrefs", (settings && settings.voice) || voiceObj);
  applySettings(); paintSettingsForm();
  if (res.ok) {
    $("setState").textContent = "Saved — synced with the app. 🌿 · Web 3.0.2";
    toast("Settings saved 🌿");
  } else if (res.legacy) {
    $("setState").textContent = "Saved — a few newer settings will sync when the server updates. · Web 3.0.2";
    toast("Settings saved 🌿 (newer ones queue for the updated server)");
  } else {
    showSettingsSyncFailure(false);
    toast("Saved here, sync failed — will retry.");
  }
  $("setSave").disabled = false;
};
$("exportBtn").onclick = async () => {
  if (!token) { showAuth(); return; }
  $("exportBtn").disabled = true;
  try {
    const data = await api("/v1/me/export");
    const blob = new Blob([JSON.stringify(data, null, 2)], { type: "application/json" });
    const a = document.createElement("a");
    a.href = URL.createObjectURL(blob);
    a.download = "seshbud-export-" + localDayKey() + ".json";
    document.body.appendChild(a); a.click(); a.remove();
    setTimeout(() => URL.revokeObjectURL(a.href), 4000);
    toast("Export downloaded 📦");
  } catch (err) { toast(err.message); }
  $("exportBtn").disabled = false;
};
document.querySelectorAll("[data-csv]").forEach(btn => {
  btn.onclick = async () => {
    if (!token) { showAuth(); return; }
    const type = btn.getAttribute("data-csv");
    btn.disabled = true;
    try {
      const res = await fetch(API + "/v1/me/export/csv?type=" + encodeURIComponent(type), {
        headers: { Authorization: "Bearer " + token }
      });
      if (res.status === 401) { signOut(true); throw new Error("Session expired. Sign in again."); }
      if (!res.ok) {
        const d = await res.json().catch(() => ({}));
        throw new Error(d.error || ("CSV export failed (" + res.status + ")"));
      }
      const blob = await res.blob();
      const a = document.createElement("a");
      a.href = URL.createObjectURL(blob);
      a.download = "seshbud-" + type + "-" + localDayKey() + ".csv";
      document.body.appendChild(a); a.click(); a.remove();
      setTimeout(() => URL.revokeObjectURL(a.href), 4000);
      toast(type + " CSV downloaded 📄");
    } catch (err) { toast(err.message); }
    btn.disabled = false;
  };
});
$("pwSave").onclick = async () => {
  const currentPassword = $("pwCurrent").value, newPassword = $("pwNew").value;
  if (newPassword.length < 10) { $("pwState").textContent = "New password needs at least 10 characters."; return; }
  $("pwSave").disabled = true;
  try {
    const data = await api("/v1/me/password", { method: "PATCH", body: { currentPassword, newPassword } });
    if (data.token) { token = data.token; store.set("token", token); }
    $("pwCurrent").value = ""; $("pwNew").value = "";
    $("pwState").textContent = data.message || "Password updated. 🔑";
    toast("Password updated 🔑");
  } catch (err) { $("pwState").textContent = err.message; }
  $("pwSave").disabled = false;
};
$("signOutAll").onclick = async () => {
  if (!token) { showAuth(); return; }
  if (!confirm("Sign out every other device? This browser stays signed in.")) return;
  $("signOutAll").disabled = true;
  $("signOutAllState").textContent = "Signing out other devices…";
  try {
    const data = await api("/v1/auth/sign-out-all", { body: {} });
    if (data.token) { token = data.token; store.set("token", token); }
    if (data.user) me = data.user;
    $("signOutAllState").textContent = data.message ||
      "Done — all other devices are signed out. This browser stays signed in.";
    toast("Other devices signed out 🔐");
  } catch (err) {
    $("signOutAllState").textContent = err.status === 404
      ? "This needs the updated server — other devices are still signed in. Changing your password signs them out today."
      : "Couldn't sign out other devices: " + err.message;
  }
  $("signOutAll").disabled = false;
};
$("delAccount").onclick = async () => {
  const password = $("delPassword").value;
  if (!password) { $("delState").textContent = "Enter your password to confirm."; return; }
  if (!confirm("Delete your SeshBud account and ALL synced data permanently? This cannot be undone.")) return;
  $("delAccount").disabled = true;
  try {
    await api("/v1/me", { method: "DELETE", body: { password } });
    $("delPassword").value = "";
    chatEl.innerHTML = "";
    signOut(false);
    toast("Account deleted. Take care. 🌿");
  } catch (err) { $("delState").textContent = err.message; }
  $("delAccount").disabled = false;
};

/* ---------- history switcher ---------- */
let histSearchTimer = null;
async function refreshHistory(qOverride) {
  if (!token) return;
  const searchEl = $("histSearch");
  const q = (typeof qOverride === "string" ? qOverride : (searchEl ? searchEl.value : "")).trim();
  try {
    const path = q ? "/v1/conversations?q=" + encodeURIComponent(q) : "/v1/conversations";
    const data = await api(path);
    const convs = data.conversations || [];
    if (!q) store.set("cacheConversations", convs);
    const list = $("histList");
    list.innerHTML = convs.length ? "" : '<div class="sub">' + (q ? "No matching conversations." : "No conversations yet — say hi to SeshBud.") + "</div>";
    $("histState").textContent = convs.length + " conversation" + (convs.length === 1 ? "" : "s") + (q ? ' matching "' + q + '".' : ", newest first.");
    convs.forEach(c => {
      const row = document.createElement("div");
      row.className = "item" + (c.id === conversationId ? " active" : "");
      const open = document.createElement("button");
      open.className = "open";
      open.innerHTML = '<div class="t">' + esc(c.title || "Conversation") + '</div><div class="s">' +
        esc(new Date(c.updated_at).toLocaleString([], { month: "short", day: "numeric", hour: "numeric", minute: "2-digit" })) + "</div>";
      open.onclick = () => openConversation(c.id);
      const ren = document.createElement("button");
      ren.className = "ib"; ren.textContent = "✎"; ren.setAttribute("aria-label", "Rename conversation");
      ren.onclick = async () => {
        const next = prompt("Rename conversation", c.title || "");
        if (next == null) return;
        const title = next.trim();
        if (!title || title.length > 120) { toast("Title must be 1 to 120 characters."); return; }
        try {
          await api("/v1/conversations/" + c.id, { method: "PATCH", body: { title } });
          refreshHistory(); toast("Conversation renamed.");
        } catch (e) { toast(e.message); }
      };
      const del = document.createElement("button");
      del.className = "ib"; del.textContent = "✕"; del.setAttribute("aria-label", "Delete conversation");
      del.onclick = async () => {
        if (!confirm("Delete this conversation?")) return;
        try {
          await api("/v1/conversations/" + c.id, { method: "DELETE" });
          if (c.id === conversationId) { conversationId = null; store.del("conversationId"); chatEl.innerHTML = ""; syncQuickPrompts(); }
          refreshHistory(); toast("Conversation deleted.");
        } catch (e) { toast(e.message); }
      };
      row.append(open, ren, del); list.appendChild(row);
    });
  } catch (err) { $("histState").textContent = err.message; }
}
if ($("histSearch")) {
  $("histSearch").addEventListener("input", () => {
    clearTimeout(histSearchTimer);
    histSearchTimer = setTimeout(() => refreshHistory(), 220);
  });
}
async function openConversation(id) {
  try {
    const data = await api("/v1/conversations/" + id + "/messages");
    store.set("cacheChat_" + id, (data.messages || []).map(m => ({ role: m.role, content: m.content })));
    conversationId = id; store.set("conversationId", id);
    chatEl.innerHTML = "";
    const msgs = data.messages || [];
    if (msgs.length) msgs.forEach(m => addMsg(m.content, m.role === "user" ? "me" : "bot"));
    else addMsg("This chat is empty — start it off. 🌿", "bot");
    $("drawer").classList.remove("open");
    scrollChat();
  } catch (err) { toast(err.message); }
}
function startNewChat() {
  conversationId = null; store.del("conversationId");
  chatEl.innerHTML = "";
  addMsg("Fresh sesh, fresh chat. " + vibe().g, "bot");
  $("drawer").classList.remove("open");
}
$("histNew").onclick = startNewChat;
$("histRefresh").onclick = refreshHistory;

/* ---------- memory viewer / editor ---------- */
let editingMemoryId = null;
async function refreshMemories() {
  if (!token) return;
  try {
    const data = await api("/v1/memories");
    const mems = data.memories || [];
    paintRecentMemories(mems);
    const list = $("memList");
    list.innerHTML = mems.length ? "" : '<div class="sub">Nothing remembered yet. Chat with auto-memory on, or add one above.</div>';
    $("memState").textContent = mems.length + " memor" + (mems.length === 1 ? "y" : "ies") + " saved.";
    mems.forEach(m => {
      const row = document.createElement("div"); row.className = "item";
      row.innerHTML = '<div class="grow"><div class="t">' + esc(m.content) + '</div><div class="s">' + esc(m.category) + "</div></div>";
      const edit = document.createElement("button");
      edit.className = "ib"; edit.textContent = "✏️"; edit.setAttribute("aria-label", "Edit memory");
      edit.onclick = () => {
        editingMemoryId = m.id;
        $("memContent").value = m.content;
        $("memCategory").value = m.category;
        $("memSave").textContent = "Save memory";
        $("memCancel").hidden = false;
        $("memContent").focus();
      };
      const del = document.createElement("button");
      del.className = "ib"; del.textContent = "✕"; del.setAttribute("aria-label", "Delete memory");
      del.onclick = async () => {
        try { await api("/v1/memories/" + m.id, { method: "DELETE" }); refreshMemories(); toast("Memory deleted."); }
        catch (e) { toast(e.message); }
      };
      row.append(edit, del); list.appendChild(row);
    });
  } catch (err) { $("memState").textContent = err.message; }
}
/* Recently learned: auto-extracted memories from the last 7 days,
   with Undo (delete) and Keep (reviewed, hidden here). Servers that
   don't send source simply show no section — no error, no guessing. */
function paintRecentMemories(mems) {
  const wrap = $("recentMemWrap"), list = $("recentMemList");
  if (!wrap || !list) return;
  const dismissed = store.get("memReviewed", []) || [];
  const recent = recentAutoMemories(mems, Date.now(), dismissed);
  wrap.hidden = !recent.length;
  list.innerHTML = "";
  recent.forEach(m => {
    const row = document.createElement("div"); row.className = "item";
    const when = new Date(m.created_at ?? m.createdAt ?? "");
    row.innerHTML = '<div class="grow"><div class="t">' + esc(m.content) + '</div><div class="s">' +
      esc(m.category || "preference") +
      (isNaN(when.getTime()) ? "" : " · learned " + when.toLocaleDateString([], { month: "short", day: "numeric" })) +
      "</div></div>";
    const keep = document.createElement("button");
    keep.className = "ib"; keep.textContent = "✓"; keep.setAttribute("aria-label", "Keep this memory");
    keep.title = "Keep";
    keep.onclick = () => {
      const next = [...(store.get("memReviewed", []) || []), String(m.id)].slice(-100);
      store.set("memReviewed", next);
      row.remove();
      if (!list.children.length) wrap.hidden = true;
      toast("Kept 🧠");
    };
    const undo = document.createElement("button");
    undo.className = "ib"; undo.textContent = "↩"; undo.setAttribute("aria-label", "Undo — delete this memory");
    undo.title = "Undo (delete)";
    undo.onclick = async () => {
      undo.disabled = true;
      try {
        await api("/v1/memories/" + m.id, { method: "DELETE" });
        toast("Undone — memory deleted.");
        refreshMemories();
      } catch (e) { toast("Couldn't delete: " + e.message); undo.disabled = false; }
    };
    row.append(keep, undo); list.appendChild(row);
  });
}
function resetMemoryForm() {
  editingMemoryId = null;
  $("memContent").value = ""; $("memCategory").value = "preference";
  $("memSave").textContent = "Add memory"; $("memCancel").hidden = true;
}
$("memCancel").onclick = resetMemoryForm;
$("memSave").onclick = async () => {
  const content = $("memContent").value.trim();
  if (!content) { toast("Write the memory first."); return; }
  try {
    if (editingMemoryId) {
      await api("/v1/memories/" + editingMemoryId, { method: "PATCH", body: { content, category: $("memCategory").value } });
      toast("Memory updated 🧠");
    } else {
      await api("/v1/memories", { body: { content, category: $("memCategory").value } });
      toast("Memory saved 🧠");
    }
    resetMemoryForm(); refreshMemories();
  } catch (err) { toast(err.message); }
};

/* ---------- strain journal CRUD ---------- */
let editingStrainId = null;
function paintJournalList() {
  const list = $("jrList"); if (!list) return;
  list.innerHTML = journal.length ? "" : '<div class="sub">Journal is empty — log your first strain above.</div>';
  $("jrState").textContent = journal.length + " strain" + (journal.length === 1 ? "" : "s") + " logged.";
  journal.forEach(st => {
    const row = document.createElement("div"); row.className = "item";
    row.innerHTML = '<div class="grow"><div class="t">' + esc(st.strain) +
      ' <span class="stars">' + "★".repeat(st.rating) + "</span></div>" +
      '<div class="s">' + esc([st.effects,
        (st.thc_percent ?? st.thcPercent) != null ? "THC " + (st.thc_percent ?? st.thcPercent) + "%" : "",
        (st.cbd_percent ?? st.cbdPercent) != null ? "CBD " + (st.cbd_percent ?? st.cbdPercent) + "%" : "",
        terpList(st.terpenes).join(", "),
        (st.price_per_gram ?? st.pricePerGram) != null ? "$" + Number(st.price_per_gram ?? st.pricePerGram).toFixed(2) + "/g" : "",
        st.notes].filter(Boolean).join(" · ")) + "</div></div>";
    const edit = document.createElement("button");
    edit.className = "ib"; edit.textContent = "✏️"; edit.setAttribute("aria-label", "Edit " + st.strain);
    edit.onclick = () => {
      editingStrainId = st.id;
      $("jrStrain").value = st.strain;
      $("jrEffects").value = st.effects || "";
      $("jrRating").value = String(st.rating);
      $("jrNotes").value = st.notes || "";
      $("jrThc").value = st.thc_percent ?? st.thcPercent ?? "";
      $("jrCbd").value = st.cbd_percent ?? st.cbdPercent ?? "";
      $("jrPrice").value = st.price_per_gram ?? st.pricePerGram ?? "";
      $("jrTerpenes").value = terpList(st.terpenes).join(", ");
      $("jrSave").textContent = "Save changes";
      $("jrCancel").hidden = false;
      $("jrStrain").focus();
    };
    const del = document.createElement("button");
    del.className = "ib"; del.textContent = "✕"; del.setAttribute("aria-label", "Delete " + st.strain);
    del.onclick = async () => {
      if (!confirm("Delete " + st.strain + " from your journal?")) return;
      try { await api("/v1/strains/" + st.id, { method: "DELETE" }); refreshJournal(); toast("Journal entry deleted."); }
      catch (e) { toast(e.message); }
    };
    row.append(edit, del); list.appendChild(row);
  });
}
function resetJournalForm() {
  editingStrainId = null;
  ["jrStrain","jrEffects","jrNotes","jrThc","jrCbd","jrPrice","jrTerpenes"].forEach(id => $(id).value = "");
  $("jrRating").value = "5";
  $("jrSave").textContent = "Add to journal"; $("jrCancel").hidden = true;
}
$("jrCancel").onclick = resetJournalForm;
$("jrSave").onclick = async () => {
  const strain = $("jrStrain").value.trim();
  if (!strain) { toast("Name the strain first."); return; }
  const thc = numOrNull($("jrThc").value), cbd = numOrNull($("jrCbd").value), ppg = numOrNull($("jrPrice").value);
  const terps = terpList($("jrTerpenes").value);
  // Explicit nulls clear chemistry fields; terpenes always an array
  // (empty clears them on edit) instead of omitting the field.
  const body = {
    strain, effects: $("jrEffects").value.trim(),
    rating: Number($("jrRating").value), notes: $("jrNotes").value.trim(),
    thcPercent: thc, cbdPercent: cbd, pricePerGram: ppg, terpenes: terps
  };
  try {
    if (editingStrainId) {
      await api("/v1/strains/" + editingStrainId, { method: "PATCH", body });
      toast("Journal updated 📓");
    } else {
      await api("/v1/strains", { body });
      toast("Logged 📓");
    }
    resetJournalForm(); refreshJournal();
  } catch (err) { toast(err.message); }
};

/* ---------- image editing ---------- */
let editImage = null; // { imageData, imageMime }
$("editFile").onchange = () => {
  const file = $("editFile").files && $("editFile").files[0];
  editImage = null; $("editPreview").innerHTML = ""; $("editOut").innerHTML = "";
  if (!file) return;
  const url = URL.createObjectURL(file);
  const img = new Image();
  img.onload = () => {
    // Downscale to <=512px: the edit provider wants small inputs, and it
    // keeps the upload light. Re-encode as JPEG.
    const scale = Math.min(1, 512 / Math.max(img.naturalWidth, img.naturalHeight));
    const cv = document.createElement("canvas");
    cv.width = Math.max(1, Math.round(img.naturalWidth * scale));
    cv.height = Math.max(1, Math.round(img.naturalHeight * scale));
    cv.getContext("2d").drawImage(img, 0, 0, cv.width, cv.height);
    const dataUrl = cv.toDataURL("image/jpeg", .88);
    editImage = { imageData: dataUrl.split(",")[1], imageMime: "image/jpeg" };
    showSafeImg($("editPreview"), dataUrl, "Image to edit");
    $("editState").textContent = "Ready — describe the edit and hit Edit. 🪄";
    URL.revokeObjectURL(url);
  };
  img.onerror = () => { $("editState").textContent = "That file could not be read as an image."; URL.revokeObjectURL(url); };
  img.src = url;
};
$("editGo").onclick = async () => {
  if (!token) { showAuth(); return; }
  const prompt = $("editPrompt").value.trim();
  if (!editImage) { toast("Pick an image first."); return; }
  if (prompt.length < 3) { toast("Describe the edit first."); return; }
  $("editGo").disabled = true; $("editState").textContent = "Remixing… 🪄";
  try {
    const data = await api("/v1/images/edit", { body: { prompt, imageData: editImage.imageData, imageMime: editImage.imageMime } });
    const src = "data:" + safeImageMime(data.mimeType) + ";base64," + data.imageBase64;
    showSafeImg($("editOut"), src, "Edited image");
    $("editState").textContent = data.galleryId ? "Done — saved to your cloud vault ☁️" : "Done (vault save skipped).";
    refreshGallery();
  } catch (err) { $("editState").textContent = err.message; }
  $("editGo").disabled = false;
};


/* ---------- 2.0: Sweet Spot insights ---------- */
async function refreshSweetSpot() {
  const el = $("sweetSpot"); if (!el || !token) return;
  try {
    const data = await api("/v1/insights/sweet-spot");
    insightsSpend = (data && data.weeklySpend) || null;
    insightsRunway = (data && data.stashRunway) || null;
    paintWeeklySpend();
    el.innerHTML = "";
    const pills = [];
    if (data && data.idealDoseMg != null) pills.push("Edible: " + data.idealDoseMg + "mg");
    if (data && data.idealAmountGrams != null) pills.push("Typical: " + data.idealAmountGrams + "g");
    if (data && data.bestTiming && data.bestTiming.hourBucket) pills.push(data.bestTiming.hourBucket);
    if (data && data.weeklySpend && data.weeklySpend.estimated != null) {
      pills.push("7d used ~$" + Number(data.weeklySpend.estimated).toFixed(2));
    }
    const runway = computeSpendRunway(doses30, stashItems, Date.now());
    const runwayDays = runway.estimatedDaysLeft !== null ? runway.estimatedDaysLeft
      : (data && data.stashRunway && data.stashRunway.estimatedDaysLeft != null
          ? data.stashRunway.estimatedDaysLeft : null);
    if (runwayDays != null && (runway.runwayGrams > 0 || (data.stashRunway && data.stashRunway.totalGrams > 0))) {
      pills.push("~" + runwayDays + "d runway (excl. edibles)");
    }
    if (data && data.wellnessAverages && data.wellnessAverages.days >= 1 && data.wellnessAverages.mood != null) {
      pills.push("Mood " + data.wellnessAverages.mood + "/5 · Sleep " + (data.wellnessAverages.sleep ?? "—") + "/5");
    }
    if (pills.length) {
      const row = document.createElement("div");
      row.className = "metric-row";
      pills.slice(0, 6).forEach(label => {
        const span = document.createElement("span");
        span.className = "metric-pill";
        span.textContent = label;
        row.appendChild(span);
      });
      el.appendChild(row);
    }
    const insights = (data && Array.isArray(data.insights)) ? data.insights.filter(Boolean) : [];
    if (insights.length) {
      const ul = document.createElement("ul");
      ul.className = "sweet-list";
      insights.forEach(line => {
        const li = document.createElement("li");
        li.textContent = String(line);
        ul.appendChild(li);
      });
      el.appendChild(ul);
    } else if (!pills.length) {
      el.textContent = "Not enough logged data yet — log doses, tap 🌱 Feeling / ✨ Peaking, and rate strains in your journal.";
    }
  } catch (err) {
    // Honest local fallback from cached journal while endpoint rolls out.
    const top = [...journal].sort((a, b) => (b.rating || 0) - (a.rating || 0))[0];
    el.textContent = top
      ? "✨ From your journal so far: " + top.strain + " (" + top.rating + "/5" +
        (terpList(top.terpenes).length ? ", " + terpList(top.terpenes).join(", ") : "") +
        "). Full Sweet Spot insights need the updated backend (" + err.message + ")."
      : "Sweet Spot needs the updated backend and a few logged doses/journal entries. (" + err.message + ")";
  }
}
$("sweetRefresh").onclick = refreshSweetSpot;

/* ---------- 2.0: label scanner ---------- */
let scanImage = null;
$("scanFile").onchange = () => {
  const file = $("scanFile").files && $("scanFile").files[0];
  scanImage = null; $("scanPreview").innerHTML = ""; $("scanForm").hidden = true;
  if (!file) return;
  if (!token) { showAuth(); return; }
  const url = URL.createObjectURL(file);
  const img = new Image();
  img.onload = async () => {
    const scale = Math.min(1, 1024 / Math.max(img.naturalWidth, img.naturalHeight));
    const cv = document.createElement("canvas");
    cv.width = Math.max(1, Math.round(img.naturalWidth * scale));
    cv.height = Math.max(1, Math.round(img.naturalHeight * scale));
    cv.getContext("2d").drawImage(img, 0, 0, cv.width, cv.height);
    const dataUrl = cv.toDataURL("image/jpeg", .88);
    scanImage = { imageData: dataUrl.split(",")[1], imageMime: "image/jpeg" };
    $("scanPreview").innerHTML = '<img src="' + dataUrl + '" alt="Label to scan" class="scan-img">';
    URL.revokeObjectURL(url);
    $("scanState").textContent = "Reading the label… 🏷️";
    try {
      const data = await api("/v1/scan/label", { body: {
        imageData: scanImage.imageData, imageBase64: scanImage.imageData, imageMime: scanImage.imageMime } });
      const d = data.extraction || data.label || data.extracted || data.result || data.fields || data || {};
      $("scanStrain").value = d.strain || d.strainName || d.name || d.productName || "";
      $("scanThc").value = d.thcPercent ?? d.thc_percent ?? d.thc ?? "";
      $("scanCbd").value = d.cbdPercent ?? d.cbd_percent ?? d.cbd ?? "";
      $("scanGrams").value = d.grams ?? d.weightGrams ?? d.weight ?? "";
      $("scanTerpenes").value = terpList(d.terpenes).join(", ");
      $("scanPrice").value = d.pricePerGram ?? d.price_per_gram ?? "";
      if (d.type && [...$("scanType").options].some(o => o.value === d.type)) $("scanType").value = d.type;
      $("scanEffects").value = Array.isArray(d.effects) ? d.effects.join(", ") : (d.effects || "");
      $("scanForm").hidden = false;
      if (extractionIsEmpty(d)) {
        $("scanState").textContent = "Couldn't read anything from that label — type it in manually below, or try a closer, brighter photo. Nothing was saved.";
        toast("Label scan came back empty — type it in manually.");
      } else {
        const conf = Number(d.confidence);
        $("scanState").textContent = "Check every field — labels get misread." +
          (isFinite(conf) && conf > 0 && conf < 0.4 ? " This scan looks low-confidence, so double-check the numbers." : "") +
          " Edit, then confirm where it goes. Nothing is saved yet.";
      }
    } catch (err) {
      $("scanState").textContent = "Scan failed: " + err.message + " — you can still type it in manually below.";
      $("scanForm").hidden = false;
    }
  };
  img.onerror = () => { $("scanState").textContent = "That file could not be read as an image."; URL.revokeObjectURL(url); };
  img.src = url;
};
function scanFields() {
  return {
    strain: $("scanStrain").value.trim(),
    thc: numOrNull($("scanThc").value), cbd: numOrNull($("scanCbd").value),
    grams: Number($("scanGrams").value) || 0, ppg: numOrNull($("scanPrice").value),
    terpenes: terpList($("scanTerpenes").value), type: $("scanType").value,
    effects: $("scanEffects").value.trim()
  };
}
$("scanToStash").onclick = async () => {
  const f = scanFields();
  if (!f.strain) { toast("Strain name is empty — check the scan."); return; }
  try {
    await api("/v1/stash", { body: { strainName: f.strain, grams: f.grams, type: f.type,
      thcPercent: f.thc, cbdPercent: f.cbd, pricePerGram: f.ppg,
      terpenes: f.terpenes } });
    toast("🏷️→🌿 " + f.strain + " added to stash");
    $("scanState").textContent = "Saved to stash. Scan another label anytime.";
    refreshStash();
  } catch (err) { toast(err.message); }
};
$("scanToJournal").onclick = async () => {
  const f = scanFields();
  if (!f.strain) { toast("Strain name is empty — check the scan."); return; }
  try {
    await api("/v1/strains", { body: { strain: f.strain, effects: f.effects, rating: 3,
      notes: "From label scan — update rating after trying.",
      thcPercent: f.thc, cbdPercent: f.cbd, pricePerGram: f.ppg,
      terpenes: f.terpenes } });
    toast("🏷️→📓 " + f.strain + " added to journal");
    $("scanState").textContent = "Saved to journal (3★ placeholder — rate it after your sesh).";
    refreshJournal();
  } catch (err) { toast(err.message); }
};

/* ---------- sesh rooms (2.8.0 Stage B) ----------
   Ephemeral group rooms. Only the display name picked here and the
   messages posted in the room are ever shared — the API payloads
   carry nothing else. Polling every pollAfterMs (5s); every failure
   is shown plainly where the user tapped, never swallowed. An older
   server without /v1/rooms answers 404: say so instead of pretending
   the room is missing. */
let roomCurrent = null;      // room summary of the open room
let roomMessages = [];       // deduped by id, ascending
let roomCursor = null;       // last message id seen
let roomPollTimer = null;
let roomPolling = false;
let roomsLive = null;        // null unknown, true/false once probed

function roomErrText(err) {
  if (err && err.status === 404 && roomsLive !== true)
    return "Rooms need the updated server — not live yet. Try again after the next update.";
  return (err && err.message) || "Something went wrong — try again.";
}
function roomDisplayName() {
  const name = $("roomDisplayName").value.trim();
  if (name) store.set("roomDisplayName", name);
  return name;
}
function roomNeedName() {
  const name = roomDisplayName();
  if (!name) {
    $("roomState").textContent = "Pick a display name for rooms first — that's the only name anyone in a room sees.";
    $("roomDisplayName").focus();
  }
  return name;
}
function roomEndsText(expiresAt) {
  const ms = new Date(expiresAt).getTime() - Date.now();
  if (!isFinite(ms) || ms <= 0) return "ending now";
  const mins = Math.floor(ms / 60000);
  if (mins < 60) return "ends in " + Math.max(1, mins) + " min";
  const h = Math.floor(mins / 60), m = mins % 60;
  return "ends in " + h + "h" + (m ? " " + m + "m" : "");
}

async function refreshRooms() {
  if (!token) { $("roomListState").textContent = "Sign in to use rooms."; return; }
  $("roomListState").textContent = "Loading your rooms…";
  try {
    const data = await api("/v1/rooms");
    roomsLive = true;
    const rooms = data.rooms || [];
    $("roomListState").textContent = rooms.length
      ? rooms.length + " active room" + (rooms.length === 1 ? "" : "s") + "."
      : "No active rooms yet — create one or join with a code.";
    $("roomList").innerHTML = "";
    rooms.forEach(r => {
      const item = document.createElement("div");
      item.className = "item" + (roomCurrent && roomCurrent.id === r.id ? " active" : "");
      item.innerHTML = '<div class="grow"><div class="t">' + esc(r.title) + '</div>' +
        '<div class="s">Code ' + esc(r.code) + " · " + esc(r.role) + " · " +
        r.memberCount + "/" + r.maxMembers + " people · " + esc(roomEndsText(r.expiresAt)) + "</div></div>";
      const open = document.createElement("button");
      open.className = "btn small ghost";
      open.textContent = "Open";
      open.onclick = () => openRoom(r.id);
      item.appendChild(open);
      $("roomList").appendChild(item);
    });
  } catch (err) {
    if (err && err.status === 404) roomsLive = false;
    $("roomList").innerHTML = "";
    $("roomListState").textContent = roomErrText(err);
  }
}

function renderRoomMembers(members) {
  const host = roomCurrent && roomCurrent.role === "host";
  $("roomMembers").innerHTML = "";
  (members || []).forEach(m => {
    const item = document.createElement("div");
    item.className = "item";
    item.innerHTML = '<div class="grow"><div class="t">' + esc(m.displayName) +
      (m.isSelf ? " (you)" : "") + '</div><div class="s">' + esc(m.role) + "</div></div>";
    if (!m.isSelf) {
      const block = document.createElement("button");
      block.className = "btn small ghost"; block.textContent = "Block";
      block.onclick = () => roomBlock(m);
      const report = document.createElement("button");
      report.className = "btn small ghost"; report.textContent = "Report";
      report.onclick = () => roomReport(m.userId, m.displayName);
      item.append(block, report);
      if (host) {
        const kick = document.createElement("button");
        kick.className = "btn small danger"; kick.textContent = "Remove";
        kick.onclick = () => roomKick(m);
        item.appendChild(kick);
      }
    }
    $("roomMembers").appendChild(item);
  });
}

function renderRoomMessages() {
  const box = $("roomMessages");
  if (!roomMessages.length) {
    box.innerHTML = '<div class="sub">No messages yet — say hello 🌿</div>';
    return;
  }
  box.innerHTML = roomMessages.map(m =>
    '<div class="item room-msg' + (m.isSelf ? " active" : "") + '"><div class="grow">' +
    '<div class="t">' + esc(m.displayName) + (m.isSelf ? " (you)" : "") +
    ' <span class="s">' + esc(new Date(m.createdAt).toLocaleTimeString([], { hour: "numeric", minute: "2-digit" })) + "</span></div>" +
    '<div>' + esc(m.body).replace(/\n/g, "<br>") + "</div></div></div>"
  ).join("");
  box.scrollTop = box.scrollHeight;
}

function applyRoomDetail(data, replaceMessages) {
  roomCurrent = data.room;
  if (replaceMessages) roomMessages = [];
  const seen = new Set(roomMessages.map(m => m.id));
  (data.messages || []).forEach(m => { if (!seen.has(m.id)) roomMessages.push(m); });
  roomMessages.sort((a, b) => new Date(a.createdAt) - new Date(b.createdAt));
  if (data.nextCursor) roomCursor = data.nextCursor;
  $("roomView").hidden = false;
  $("roomViewTitle").textContent = roomCurrent.title;
  $("roomViewCode").textContent = roomCurrent.code;
  $("roomViewMeta").textContent =
    roomCurrent.memberCount + "/" + roomCurrent.maxMembers + " people · " +
    roomEndsText(roomCurrent.expiresAt) + " · updates every few seconds";
  $("roomLeave").hidden = roomCurrent.role === "host";
  $("roomClose").hidden = roomCurrent.role !== "host";
  renderRoomMembers(data.members);
  renderRoomMessages();
}

function stopRoomPoll() {
  if (roomPollTimer) { clearInterval(roomPollTimer); roomPollTimer = null; }
}
function startRoomPoll(pollAfterMs) {
  stopRoomPoll();
  roomPollTimer = setInterval(pollRoom, Math.max(2000, pollAfterMs || 5000));
}
async function pollRoom() {
  if (!roomCurrent || roomPolling || !token || document.hidden) return;
  roomPolling = true;
  try {
    const path = "/v1/rooms/" + roomCurrent.id +
      (roomCursor ? "?since=" + encodeURIComponent(roomCursor) : "");
    const data = await api(path);
    roomsLive = true;
    applyRoomDetail(data, false);
    $("roomViewState").textContent = "";
  } catch (err) {
    if (err && err.status === 404) {
      stopRoomPoll();
      $("roomView").hidden = true;
      roomCurrent = null; roomMessages = []; roomCursor = null;
      $("roomState").textContent = "That room has ended — expired rooms and their messages are deleted.";
      refreshRooms();
    } else if (err && err.status === 403) {
      stopRoomPoll();
      $("roomView").hidden = true;
      roomCurrent = null; roomMessages = []; roomCursor = null;
      $("roomState").textContent = roomErrText(err);
      refreshRooms();
    } else {
      $("roomViewState").textContent = "Couldn't update just now (" + roomErrText(err) + ") — retrying every few seconds.";
    }
  } finally {
    roomPolling = false;
  }
}

async function openRoom(id) {
  $("roomState").textContent = "Opening room…";
  try {
    const data = await api("/v1/rooms/" + id);
    roomsLive = true;
    roomCursor = null;
    applyRoomDetail(data, true);
    $("roomState").textContent = "";
    $("roomViewState").textContent = "";
    startRoomPoll(data.pollAfterMs);
    refreshRooms();
  } catch (err) {
    $("roomState").textContent = roomErrText(err);
  }
}

async function roomCreate() {
  const displayName = roomNeedName();
  if (!displayName) return;
  const btn = $("roomCreate");
  btn.disabled = true;
  $("roomState").textContent = "Creating room…";
  try {
    const data = await api("/v1/rooms", { body: {
      title: $("roomTitle").value.trim() || undefined,
      displayName,
      ttlHours: Number($("roomTtl").value) || 6,
      maxMembers: Math.min(50, Math.max(2, Number($("roomMax").value) || 12))
    } });
    roomsLive = true;
    roomCursor = null;
    applyRoomDetail(data, true);
    $("roomState").textContent = "Room created — share code " + data.room.code + " to invite people.";
    startRoomPoll(data.pollAfterMs);
    refreshRooms();
  } catch (err) {
    if (err && err.status === 404) roomsLive = false;
    $("roomState").textContent = roomErrText(err);
  } finally {
    btn.disabled = false;
  }
}

async function roomJoin() {
  const displayName = roomNeedName();
  if (!displayName) return;
  const code = $("roomJoinCode").value.trim();
  if (!code) {
    $("roomState").textContent = "Enter the 6-character room code first.";
    $("roomJoinCode").focus();
    return;
  }
  const btn = $("roomJoin");
  btn.disabled = true;
  $("roomState").textContent = "Joining room…";
  try {
    const data = await api("/v1/rooms/join", { body: { code, displayName } });
    roomsLive = true;
    roomCursor = null;
    applyRoomDetail(data, true);
    $("roomState").textContent = "You're in — welcome to " + data.room.title + ".";
    startRoomPoll(data.pollAfterMs);
    refreshRooms();
  } catch (err) {
    if (err && err.status === 404 && roomsLive === null) {
      // Unknown server: a 404 could be an old server or a dead code.
      // Probe the list route to tell them apart before answering.
      await refreshRooms();
    }
    $("roomState").textContent = roomErrText(err);
  } finally {
    btn.disabled = false;
  }
}

async function roomSend() {
  if (!roomCurrent) { $("roomViewState").textContent = "Open a room first."; return; }
  const body = $("roomMsgInput").value.trim();
  if (!body) { $("roomViewState").textContent = "Write a message first."; return; }
  const btn = $("roomSend");
  btn.disabled = true;
  try {
    const data = await api("/v1/rooms/" + roomCurrent.id + "/messages", { body: { body } });
    $("roomMsgInput").value = "";
    if (!roomMessages.some(m => m.id === data.message.id)) roomMessages.push(data.message);
    if (data.nextCursor) roomCursor = data.nextCursor;
    renderRoomMessages();
    $("roomViewState").textContent = "";
  } catch (err) {
    $("roomViewState").textContent = "Message not sent: " + roomErrText(err);
  } finally {
    btn.disabled = false;
  }
}

async function roomLeaveOrClose(close) {
  if (!roomCurrent) return;
  const msg = close
    ? "Close this room for everyone? Its messages are deleted right away."
    : "Leave this room?";
  if (!confirm(msg)) return;
  try {
    const data = close
      ? await api("/v1/rooms/" + roomCurrent.id, { method: "DELETE" })
      : await api("/v1/rooms/" + roomCurrent.id + "/leave", { body: {} });
    stopRoomPoll();
    roomCurrent = null; roomMessages = []; roomCursor = null;
    $("roomView").hidden = true;
    $("roomState").textContent = (data && data.message) || (close ? "Room closed." : "You left the room.");
    toast($("roomState").textContent);
    refreshRooms();
  } catch (err) {
    $("roomViewState").textContent = roomErrText(err);
  }
}

async function roomKick(member) {
  if (!roomCurrent) return;
  if (!confirm("Remove " + member.displayName + " from this room? They cannot rejoin it.")) return;
  try {
    const data = await api("/v1/rooms/" + roomCurrent.id + "/kick",
      { body: { userId: member.userId } });
    $("roomViewState").textContent = data.message || "Member removed.";
    pollRoom();
  } catch (err) {
    $("roomViewState").textContent = roomErrText(err);
  }
}

async function roomBlock(member) {
  if (!roomCurrent) return;
  if (!confirm("Block " + member.displayName + "? You will stop seeing their messages and they cannot join rooms you host. They are not told.")) return;
  try {
    const data = await api("/v1/rooms/" + roomCurrent.id + "/block",
      { body: { userId: member.userId } });
    $("roomViewState").textContent = data.message || "Blocked.";
    // Blocked messages hide server-side; reload the page of history.
    roomCursor = null;
    const fresh = await api("/v1/rooms/" + roomCurrent.id);
    applyRoomDetail(fresh, true);
  } catch (err) {
    $("roomViewState").textContent = roomErrText(err);
  }
}

async function roomReport(userId, displayName) {
  if (!roomCurrent) return;
  const who = userId ? displayName : "this room";
  const reason = prompt("Report " + who + " — what happened? (optional)", "");
  if (reason === null) {
    $("roomViewState").textContent = "Report cancelled — nothing was sent.";
    return;
  }
  try {
    const data = await api("/v1/rooms/" + roomCurrent.id + "/report",
      { body: { userId: userId || undefined, reason: reason.trim() || undefined } });
    $("roomViewState").textContent = data.message || "Report sent.";
  } catch (err) {
    $("roomViewState").textContent = "Report not sent: " + roomErrText(err);
  }
}

$("roomDisplayName").value = store.get("roomDisplayName", "") || "";
$("roomCreate").onclick = roomCreate;
$("roomJoin").onclick = roomJoin;
$("roomRefresh").onclick = refreshRooms;
$("roomSend").onclick = roomSend;
$("roomMsgInput").addEventListener("keydown", e => {
  if (e.key === "Enter" && !e.shiftKey) { e.preventDefault(); roomSend(); }
});
$("roomLeave").onclick = () => roomLeaveOrClose(false);
$("roomClose").onclick = () => roomLeaveOrClose(true);
$("roomReportRoom").onclick = () => roomReport(null, null);
$("roomCopyCode").onclick = async () => {
  if (!roomCurrent) return;
  try {
    await navigator.clipboard.writeText(roomCurrent.code);
    $("roomViewState").textContent = "Code " + roomCurrent.code + " copied — share it to invite people.";
  } catch {
    $("roomViewState").textContent = "Copy didn't work here — the code is " + roomCurrent.code + ".";
  }
};

/* ---------- keyboard shortcuts & PWA ---------- */
addEventListener("keydown", e => {
  if (e.key === "Escape") {
    const wd = $("winddown");
    if (wd && wd.classList.contains("on")) { $("wdCancel")?.click(); return; }
    if ($("drawer")?.classList.contains("open")) { $("drawer").classList.remove("open"); return; }
  }
  if ((e.metaKey || e.ctrlKey) && e.key.toLowerCase() === "k") {
    e.preventDefault();
    if (typeof openDrawer === "function") openDrawer("history");
    else $("drawer")?.classList.add("open");
    refreshHistory();
    setTimeout(() => $("histSearch")?.focus(), 40);
  }
});
if ("serviceWorker" in navigator && location.protocol === "https:") {
  addEventListener("load", () => {
    navigator.serviceWorker.register("./sw.js").catch(() => {});
  });
}

/* ---------- quick prompts & go ---------- */
document.querySelectorAll("#quickPrompts .qchip[data-prompt]").forEach(btn => {
  btn.onclick = () => sendChat(btn.getAttribute("data-prompt"));
});
syncQuickPrompts();
paintNet();
captureResetToken();
boot(false);
