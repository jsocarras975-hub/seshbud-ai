# Changelog

## 3.0.2 — N3xUs brand retheme (Wave E)
- Matte emerald #14532D-#1B6B4A, antique gold #C9A227/#B08D3E,
  cream #F3EAD3, charcoal-green #141A15-#1E241B across Android
  (phone + Wear + widgets/tiles), web, and the backend email HTML.
  Neon lime #D4FF3A and bright leaf/gold tokens remapped to antique
  gold / matte emerald; no blue, purple, cyan, or neon in own source.
  Real-smoke shader and Bud orb artwork identity kept (tints matted,
  white smoke core unchanged); raster logo/launcher/orb matte-graded.
- Accent ids preserved for stored settings ("lime" is now Cream,
  "leaf"/"bud" the matte emeralds); default accent is Gold so accent
  text stays readable on charcoal-green. Phone + Wear 3.0.2/vc38,
  backend/web source aligned to 3.0.2. NOT pushed/deployed by this
  wave — live backend/web stay 3.0.0 until Juan approves (see
  BRAND-3.0.2-DEPLOY-NOTES.md).

## 3.0.1 — Haptics fix (client-only)
- Android manifest now declares `android.permission.VIBRATE`
  (caught by CI lint during the 3.0.0 push; the delivered 3.0.0
  APK predated the fix, so haptics could silently no-op).
  Quick Settings tile deprecation suppression from the same CI
  pass included. Phone + Wear bumped to 3.0.1/vc37; backend/web
  source version aligned to 3.0.1 — no backend/web redeploy
  needed for this client fix (live server stays 3.0.0).

## 3.0.0 — Stage D: Final Consolidation (Waves 1-3 + Stages A-C complete)
- Full regression sweep: Android phone + Wear unit tests, backend
  unit tests, web pure-logic tests, and every contracts/ fixture
  (19) now parsed by backend (zod schemas), Android, and Web —
  a new fixture without client coverage fails a test. Fixed a
  stale integration-test health-version assertion (still 2.7.0).
  Integration suite syntax-checked; running it needs real
  PostgreSQL (CI provides it) — not run locally, stated plainly.
- Consistency fixes: version strings 3.0.0/vc36 everywhere (phone,
  wear, backend, web, service-worker cache, COA user-agent);
  in-app About / What's New in Settings; web toolkit index now
  lists all 15 tools (was "12", missing terpene/menu, COA,
  soundscapes); web hydration reminder now honors the reminder
  setting + local quiet hours 22:00-08:00 like Android; stale
  "2.0 backend" copy replaced; web a11y pass (focus-visible,
  44px header/tab targets, drawer dialog role + aria-expanded,
  lounge canvas role, light color-scheme declared).
- Env docs completed: GROQ_DEEP_MODEL, GROQ_MEMORY_MODEL,
  PG_POOL_MAX, TRUST_PROXY, NODE_ENV documented in
  backend/.env.example (every var the code reads is now listed).
- PRIVACY/TERMS now cover sesh rooms, decoy PIN, passkeys, email
  verification, Wear OS, diagnostics, COA fetch, Resend mail,
  rate-limit records, web token storage, and export scope.
  Counsel placeholders (effective date, governing law) remain.
- CI: web job runs app.js/stagec.js checks + web tests (incl.
  contract fixtures); Android job adds lintVitalRelease for phone
  + wear and verifies the wear APK signer too.
- Android consistency fixes from the Stage D audit: DST-safe
  daily reminders (wall-clock, no spring/fall drift), soundscape
  notification + tile error toast discreet/decoy-aware, generic
  pre-render widget layout (no real labels flash), soundscapes
  tool icon no longer duplicates playlists, custom instructions
  capped at the backend's 1000 chars so sync can't wedge,
  mic/attach/avatar/accent-swatch accessibility semantics +
  48dp targets, accent row scrolls on small screens, dead
  edible-notification code removed. Known remaining: widget/tile
  picker static labels and Wear labels can't be runtime-swapped
  (documented in DEPLOY-3.0.md limitations via README).
- DEPLOY-3.0.md added: exact ordered deploy runbook (env vars,
  additive db:init by wave, assetlinks/passkey steps, backend
  then web, smoke tests, rollback). NOT executed — push/deploy
  remains Juan's decision; live backend/web remain 2.1.0.
- Dependencies: npm audit endpoint is policy-blocked in this
  environment (403), so no audit result is claimed; npm outdated
  shows only in-range patches (@aws-sdk/client-s3, @fastify/jwt,
  tsx) and held majors — frozen for consolidation, upgrade after
  deploy with tests green.

## 2.9.0 — 3.0 Stage C: Intelligence + COA Complete + Email Verification + Web Parity
- Terpene fingerprint + menu ranking (Android + Web, backend scoring
  mirror + contract fixture): rating-weighted dominant terpenes and
  effect tendencies from your own logged strains, sample-size honesty
  ("not enough data yet" below 3 rated strains with terpenes), paste a
  menu to rank by fingerprint fit + price value with explain-why per
  item. Anecdotal only, no medical claims; THC shown, never scored.
- Procedural soundscapes (Android + Web): rain/forest/fire/night/lofi
  pad synthesized on-device, no audio assets. Play/pause, sleep timer
  with fade, volume; Android runs as a foreground media service with
  Pause/Stop notification and mixes with breathing/wind-down/Ground Me.
- COA complete: QR scan by snap-or-pick photo decoded on-device
  (ZXing, no camera permission, no live preview — stated in UI);
  decoded URL shown and confirmed before any fetch (SSRF-guarded
  backend fetch reused); plain-text QR parsed locally. PDF COAs:
  on-device file picker + dependency-free FlateDecode text extraction,
  and backend fetch now extracts PDF text too (`extractedText`,
  `sourceKind`); scanned/image-only PDFs say so plainly and route to
  manual entry — never a fake parse. Confirm-before-save throughout.
- Email verification: hashed single-use 24h tokens, throttled resend
  (60s cooldown, 5/day), no enumeration, unverified users never
  locked out. Mail via existing Resend env (`RESEND_API_KEY` +
  `MAIL_FROM`, optional `EMAIL_VERIFICATION_URL_BASE`); without a
  mailer the API honestly returns 503. Android Settings + deep links
  (`seshbud://verify-email`, `?verify=`), Web status/resend/`?verify=`.
- Full Web parity: JS/CSS externalized (`app.js`/`app.css`/`stagec.js`)
  and CSP drops `unsafe-inline` for script/style; showcase themes
  (Midnight/Daylight/Lounge/Study + classic), rotary Vibe Dial, 2.5D
  projected drag-orbit lounge with tappable labeled objects + list
  fallback (honest 2.5D, not WebGL), all 12 toolkit tools (cure +
  vape/dab added), COA UI, fingerprint/menu, soundscapes, email
  verification. Decoy/app-lock PIN remains Android-only — Web says so
  plainly in Settings; no web decoy surface.
- Baseline Profile: hand-written cold-start `baseline-prof.txt` +
  ProfileInstaller (no device/emulator here to generate one; file
  header states the Macrobenchmark collection still to do).
- Toolkit is 15 tools on Android (terpene-menu, soundscapes, coa-qr).
- No push/deploy in this stage; live backend/web remain 2.1.0.
  Deploy order when approved: `db:init` first (additive
  `email_verified_at` + verification token table), set mailer env,
  then backend, then web.

## 2.8.0 — 3.0 Stage B: Social + Decoy + Widgets + Wear
- Ephemeral group sesh rooms (backend + Android + Web): create/join by
  short code, host controls (close/kick), block/report, member cap,
  1–24h TTL with auto-delete, 5s polling labeled honestly (no push).
  Privacy by design: only the display name you choose and messages you
  explicitly post are shared — doses, health, journal and stash are
  never auto-shared (payload allowlist unit-tested). Needs the updated
  backend deployed (`db:init` first); clients say so plainly against
  the live 2.1.0 backend.
- Decoy PIN & notes (Android): a second PIN opens a functional plain
  notes surface with a separate on-device store; real account data,
  gallery, toolkit and notifications stay hidden, biometric never
  opens the decoy, wrong-PIN behavior is indistinguishable, and
  notifications/widgets/lock screen use generic labels while the decoy
  is active. Honest limits in Settings: it hides content behind
  notes, it does not encrypt the device or hide the app's existence.
- Glance widgets: Quick Log (placed widgets keep their component),
  Sesh status/timer, Ground Me shortcut, Stash & cure (real local
  next-burp; server runway is not invented locally). Discreet/decoy
  generic labels, account-scoped data, deep links.
- Quick Settings tiles: Sesh (reflects real active state; tap ends an
  active sesh, opens the sesh screen otherwise) and Ground Me.
- Wear OS companion (`android/wear`, same applicationId/signer):
  quick-log dose presets, Ground Me breathing pacer, sesh timer,
  complication. Watch↔phone Data Layer only — no token/API on the
  watch; dose messages carry UUID idempotency keys into the phone's
  offline queue, watch queues locally when the phone is absent and
  clears only on phone ack. Honest connected/queued state both ends.
- Contracts: room-create, room-join, room-message fixtures.
- No push/deploy in this stage; live backend/web remain 2.1.0.
  Deploy order when approved: `db:init` first (additive room tables),
  then backend, then web. Play listing needs the Wear form factor.

## 2.7.0 — 3.0 Stage A: Architecture Foundations
- Android architecture: Session/Settings/Toolkit state extracted into
  ViewModels with StateFlow; behavior parity is the feature (chat/sesh/
  stash state intentionally left in the composable this stage).
- Room local-first store (account-scoped) for the offline dose queue,
  cure logs, and gallery metadata cache. Migration backs up the legacy
  payload first, inserts without duplicates, read-back verifies counts/
  hash, and only then switches reads/writes; legacy data stays as a
  backup/fallback. Downgrade caveat: an older app reads only the frozen
  legacy payloads, so 2.7.0+ local changes will not appear after a
  downgrade and an already-synced legacy queued dose could re-send once.
- Dose idempotency: every dose attempt carries a UUID
  (`Idempotency-Key` header + `idempotencyKey` field, header-only retry
  against older servers). Backend dedupes on (user, key) transactionally
  and returns `deduped:true`; clients skip stash deduction on dedupe.
- Passkeys (WebAuthn): backend register/auth options+verify, credential
  list/revoke, Android Credential Manager + Web UI. Honest gating:
  until the backend is deployed with `WEBAUTHN_RP_ID`/`WEBAUTHN_ORIGINS`
  (including the Android apk-key-hash origin) and domain/assetlinks
  verification is published, clients plainly say passkeys activate
  after the server update; password sign-in is unchanged.
- Session manager: token-generation session list + revoke-others
  (stateless JWT labeled honestly), passkey revocation in Settings.
- Diagnostics: account-scoped redacted error ring buffer with a
  user-initiated Share diagnostics action (no tokens/PII/secrets).
- Sync status in Settings: pending doses/settings, last sync, named
  failures, migration status, Retry sync now.
- Contracts: idempotency-dose, passkey-options, session-list fixtures.
- No push/deploy in this stage; live backend/web remain 2.1.0.
  Deploy order when approved: `db:init` first (additive), set WebAuthn
  env + publish assetlinks, then backend, then web.

### 3.0 staged roadmap (Juan: "all of it", expanded "add all features too")
- Stage A 2.7.0 (this): architecture foundations above.
- Stage B 2.8.0: group sesh rooms + decoy PIN + Glance widgets +
  Quick Settings tile + Wear OS companion (quick-log, Ground Me
  breathing, sesh timer complications, honest pairing state).
- Stage C 2.9.0: terpene fingerprint + menu ranking, procedural
  soundscapes, QR-camera COA scan + COA PDF parsing, email
  verification, full Web parity (showcase themes, Vibe Dial, 3D lounge,
  all 12 tools, cure/COA UI) with externalized JS/CSS to drop
  unsafe-inline CSP, Baseline Profile attempt.
- Stage D 3.0.0: final consolidation (done — see top entry).

## 2.6.0 — Wave 3: Ground Me, Onset Simulator, Cure Log, COA Fetch
- Ground Me (web, client-side — works against the live 2.1.0 backend
  today): breathing pacer, hydration/snack/rest prompts, plain
  reassurance, emergency guidance (chest pain, trouble breathing,
  fainting, suicidal thoughts → local emergency number / 988 in the
  US), trusted-contact name from settings with share/SMS actions that
  only fire on tap, and an exit that stops the pacer. Quick-chip and
  Toolkit entry points.
- Onset simulator (web, client-side): planned method/mg/offset sketched
  as stacked fast-typical to slow-typical range bands with a
  middle-typical path. Ranges are labeled estimates with wide
  uncertainty; the chart never claims where you personally are in the
  range. Edible plans carry an anti-double-dose warning tied to your
  re-dose buffer, and plans over your daily soft cap say so.
- Settings (backend schema + web UI): autoLockTimeoutMinutes,
  pauseAutoMemory, excludeJournalFromContext, excludeStashFromContext,
  unitsSystem, currencyCode, dailySoftCapMg, redoseBufferMinutes,
  shaderBudget, groundMeContactName. groundMeContactPhone stays
  local-only on the device — the strict backend schema rejects it.
  Against live 2.1.0, web saves everything else and queues the new
  keys for the updated server, saying so plainly.
- Context switches enforced server-side: excludeJournal/Stash OR with
  the contextSources toggles (either disabling wins, the source is
  neither fetched nor injected); pauseAutoMemory stops new auto-memory
  extraction while saved memories still inject unless the Memories
  source is off. Needs the backend deploy to take effect.
- Cure log (backend, needs deploy + `db:init`): additive `cure_logs`
  table plus optional cure window/target columns on stash items.
  `GET /v1/cure?stashItemId=`, `POST /v1/cure`, `DELETE /v1/cure/:id`,
  own-only, validated, plain errors; included in data export.
- COA fetch (backend, needs deploy): `POST /v1/coa/fetch` reads a lab
  COA link and extracts strain/THC/CBD/terpenes/batch/lab/test date —
  never guessed, nulls when unstated. SSRF-guarded (https only, no URL
  credentials, DNS answers checked for private/reserved ranges,
  redirects revalidated, 5s/512KB caps, HTML/text/JSON only; PDFs
  degrade to manual entry). Every failure is `manualEntry:true` with a
  plain message, never a 500 leak.
- Contracts: `contracts/coa-extraction.json` and
  `contracts/cure-entry.json` added; settings fixture extended with
  the Wave 3 keys; backend tests parse all fixtures.
- No push/deploy in this wave; live web/backend remain 2.1.0. Web
  Ground Me/simulator work now; cure, COA, context enforcement and
  Wave 3 settings sync need the backend deploy Juan approves
  separately (`db:init` first — schema changes are additive).

## 2.5.0 — Wave 2: Hardening, Privacy & Performance
- Gallery thumbnails + quota: uploads carry a small JPEG thumbnail;
  the vault grid loads signed, short-lived thumbnail URLs lazily and
  fetches the full image only when opened (no more one full-image
  request per tile). Per-account quota (image count + total bytes)
  with a plain "vault is full" message and usage shown in the vault
  and profile. Against the live 2.1.0 backend (no thumbnails/usage)
  web falls back to loading full images as tiles scroll into view,
  a couple at a time, and says so.
- Password reset + sign-out-all: "Forgot password?" emails a reset
  link that lands on web (`/?reset=…`, stripped from the URL on
  load); Profile can sign out all other devices while keeping the
  current session. Both degrade with plain feedback against older
  servers (404 = needs the updated server; 503 = reset email not
  configured) — nothing fails silently. Reset email needs
  `RESEND_API_KEY` + `MAIL_FROM` set at deploy time.
- Login throttling hardened server-side; prompt/memory hardening,
  with auto-learned memories labeled by source and a "Recently
  learned" review (last 7 days) with Undo/Keep on web.
- Shader budget: background-smoke cost capped so weak hardware
  keeps a smooth frame rate; Android CSV export parity with web.
- Web parity: vault upload from the browser, recently-learned
  memory review, reset/sign-out-all, usage display; settings saves
  merge instead of clobbering keys web doesn't know (Android depth,
  showcase themes, timezone round-trip untouched).
- Headers/CSP tightened on web (form-action, frame-src, font/media
  sources, upgrade-insecure-requests; API origin allowed for signed
  gallery thumbnails). Inline script/style remain because the web
  client is a single self-contained file.
- No push/deploy in this wave; live web/backend remain 2.1.0 and
  every new surface degrades gracefully against them. `db:init`
  changes are additive. Baseline on-device profile skipped — no
  device run in this wave.

## 2.4.1 — Wave 1: Contract & Correctness Hotfix (Android versionCode 30)
- Scanner contract fixed: Android reads the backend {extraction,
  manualEntry} envelope and populates the form; empty/failed scans
  say so plainly.
- Terpenes save as arrays on every path; blank THC/CBD/price/
  terpenes send explicit nulls so fields can be cleared. Backend
  validation stays strict.
- Timezone correctness: device IANA timezone in settings drives
  check-in day, doses-today, Sweet Spot hour buckets and local-
  midnight rollover (backend source + web + Android displays).
  Works against live 2.1.0 with graceful degradation; full effect
  needs the backend deploy Juan approves separately.
- Settings contract: backend schema accepts depthIntensity,
  depthUltraMigrated and timezone; web colorMode handles showcase
  themes without sending "" or corrupting the other client;
  settings sync failure is never silent ("saved on this phone,
  sync failed — will retry") with retry on change/launch/online.
- Orbit idle spring-back clock fixed; offline queue evicts
  permanent 4xx (except 401/429) with plain feedback instead of
  wedging; PIN lockout persists across force-stop; sesh-card back
  honors hide toggles; local gallery/toolkit/favorites/playlists
  are scoped per account with safe migration (no images wiped).
- Spend/runway math honest: estimated value consumed, edibles
  excluded consistently, labels say what the number is
  (Android + web + backend agree).
- Streaming emits done before async memory extraction;
  regenerate no longer duplicates the user message.
- Hydration reminders only during an active sesh and outside
  quiet hours (22:00-08:00 local default); wind-down completes
  at 0:00 with feedback; end-sesh clears local state only on
  server success or queues a retry; Pomodoro survives leaving
  its card.
- Shared contract fixtures in contracts/ are parsed by both
  Android unit tests and backend tests, so client/backend drift
  fails a test. Backend source version aligned to 2.4.1.
  No push/deploy in this wave; live backend/web remain 2.1.0.

## 2.4.0 — More 3D: Ultra wave (Android versionCode 29)
- Ultra 3D intensity (Off / Subtle / Full / Ultra, searchable in
  Settings). Stored Full upgrades to Ultra once; stored Off/Subtle
  are preserved exactly; fresh installs default Ultra. Reduced
  motion still caps motion; smoke toggle still honored. Adaptive
  quality guard watches frame times and temporarily trims particle
  counts if frames run long — it never changes the saved setting,
  recovers when frames improve, and Settings shows its live state.
- Bud's 3D Lounge home scene: perspective floor/rug, back-wall glow,
  Bud center stage on a pedestal, layered smoke, orbiting
  trichomes/leaves. Drag orbits the camera (clamped, inertia,
  spring-back after idle, double-tap resets), phone tilt adds
  parallax. Tappable labeled objects: stash jar -> Stash, toolkit
  box -> Toolkit pop-up, vinyl -> Vibe playlists, easel -> Daily
  art, sesh clock -> Sesh. Theme environments: Midnight greenhouse,
  Daylight sunroom, Lounge lamp + vinyl wall, Study desk lamp.
  Home cards, Vibe Dial, input capsule and chat unchanged.
- Orbitable orb + true projected 3D particle field (perspective
  divide, depth sorting, size/alpha fog; front points occlude the
  art, back points hide behind it). Dragging Bud rotates the field;
  highlight/shadow/inner smoke respond. Tap-to-talk preserved.
- 3D transitions: screens cube/rise in, tool pages rise + rotateX,
  pop-ups tilt with finger/phone while open, chat messages settle
  with depth, timeline nodes gain shadow/scale. Off = flat/instant.
- A real-state 3D hero on every tool page: edible glass jar +
  countdown ring, munchie roulette spinning wheel whose segments
  are the real options/favorites and which lands on the real
  result, breathing sphere following the real phase, wind-down
  moon/lamp dimming with remaining time, spinning vinyl + tonearm
  (faster with a saved playlist), sesh-card 3D flip preview
  (front art / back details), daily-art easel reveal, strain-battle
  arena podium with winner lift/glow.
- Floating 3D nav dock: raised glass, extruded icons, active tab
  lifted with glow/shadow. Destinations, Menu and Toolkit pop-up
  behavior unchanged.
- Voice Ultra: orbiting rings + particle sphere shell reacting to
  listening/speaking/thinking state (no fake mic level; the
  recognizer exposes no amplitude). Transcript/hands-free kept.
- Persona cover-flow: deeper arc, floor shadows, drag-to-spin with
  snap to nearest persona (selection applied explicitly).
- One-time dismissible lounge hint; never over age gate/sign-in/
  app lock; hidden at Off. No new dependencies (Compose Canvas +
  graphicsLayer + existing AGSL), no purple/blue anywhere.
- Unit tests added for projection/fog/depth-sort, orbit clamp/
  inertia/reset, Ultra migration, adaptive thresholds, lounge
  routing catalog, roulette angle->segment, tool-hero mappings and
  persona snap/transitions.

## 2.3.0 — Full 3D makeover (Android versionCode 28)
- 3D Bud orb: Juan's artwork gains glass-sphere shading, a moving
  specular highlight, inner smoke at two depths, marijuana leaves
  orbiting in front of AND behind the orb, and a contact shadow.
  Tilt the phone or drag Bud horizontally and the layers lean at
  different rates, springing back on release. Tap-to-talk and
  listening/thinking/speaking states unchanged.
- Layered smoke depth: far/mid/near smoke layers (AGSL shader and
  the pre-API-33 fallback) drift at different speeds and lean with
  tilt at different rates. Still real wispy smoke; Full/Subtle/Off
  smoke setting respected.
- 3D Vibe Dial: beveled metal-and-glass body, raised detents with
  grooves, recessed inner well, drop shadow that shifts as it
  spins. Drag/haptics/wrap-snap/tap/steppers unchanged.
- Depth cards everywhere: home cards, chat timeline cards, both
  pop-up menus, Toolkit rows/cells and tool pages get layered
  glass, soft shadows, top edge light, sheen, and press tilt.
  Pop-ups rise toward you instead of flat-fading.
- Persona carousel is a cover-flow arc (center front, sides
  rotated/shrunk/dimmed); voice-mode rings tilt into an orbit
  around Bud (front arc bright and in front, back arc behind);
  Bud blob gets rim light, specular highlight, contact shadow and
  squash-and-stretch.
- All four themes (Midnight/Daylight/Lounge/Study, plus OLED/
  System) get coherent depth lighting from theme tokens; Daylight
  depth is warm-brown/white, never dark-only. Material color roles
  are now all set explicitly so chips/switches/sliders/dialogs
  can't smuggle baseline purple/blue defaults.
- New Settings control: 3D depth Off / Subtle / Full (searchable,
  default Full, applies immediately, persists, syncs via the full
  settings payload with the deployed-backend-safe subset retry).
  System reduced motion caps motion; sensor registers only while
  resumed; no new dependencies, Compose Canvas/graphicsLayer only.
- One-time dismissible hint on Home ("Bud's 3D now — tilt or drag
  him"); never over age gate/sign-in/app lock.
- Unit tests added for tilt clamp/low-pass, parallax layers,
  cover-flow, ring orbit, press tilt, intensity/reduced-motion
  and theme depth-token palette. No purple/blue anywhere.
  Backend/web untouched; NOT pushed/deployed with this build.

## 2.2.2 — Pop-up menus + a page for every tool (Android versionCode 27)
- Toolkit pop-up menu: tapping 🧰 Toolkit (nav, main menu, or any
  Toolkit entry point) now pops up a floating menu — Active now,
  Pinned tools, Recent tools, then all 8 tools in a quick grid with
  live badges — plus "Open full Toolkit" for the organized index
  (search/categories/pins/recents from 2.2.1, kept as-is).
- Main pop-up menu: ☰ Menu in the nav bar and chat header opens a
  grouped pop-up of every destination (Chat, Sesh, Stash, Journal,
  Studio, Gallery/Vault, Toolkit, History, Scan label, Memory,
  Profile & Settings) with the current screen marked. The Toolkit
  row opens the Toolkit pop-up.
- Each tool has its own page: Edible wait timer, Box breathing,
  Sleepy wind-down, Vibe playlists, Munchie roulette, Sesh card,
  Daily themed art and Strain battle each open as a dedicated page
  (back arrow, category, live status, pin toggle, full existing
  controls, All tools / Pop-up menu shortcuts, floating nav).
  Index rows, pop-up cells, Active-now and Recent taps all land on
  the tool's page; Daily art / Sesh card chips and the Lounge vinyl
  card deep-link to their tool pages.
- Back is predictable: tool page → Toolkit index if you came from
  there, otherwise back to the screen under the pop-up. Switching
  tools via the pop-up keeps the original return target.
- Tool state survives navigation: the Toolkit host stays composed
  for the whole session, so a running edible timer, breathing,
  wind-down (with a "Leave — keep running" option), roulette
  result, typed playlist links, rendered card/art and battle picks
  are all still there when you come back. Per-account state resets
  on account change.
- Unit tests added for pop-up ordering/dedupe, main-menu catalog
  completeness, and tool-page routing/return stack. No purple/blue
  anywhere; theme-aware across Midnight/Daylight/Lounge/Study.
  Backend/web untouched; NOT pushed/deployed with this build.

## 2.2.1 — Toolkit, organized (Android versionCode 26)
- The Toolkit is no longer one long scroll of eight always-open cards.
  Every tool now lives in a catalog (id, icon, one-line description,
  category, search keywords) under five categories: Sesh tools,
  Chill & sleep, Munchies, Create & share, and Play.
- Search at the top filters by title/description/keywords (timer,
  food, sleep, music, share…), auto-expands matches, has a clear
  button and an honest "no tools match" state. Category chips
  (All + the five) combine with search.
- Collapsible accordion cards: collapsed headers show icon, title,
  description, a live status badge (edible time left, breathing
  cycles, wind-down left, roulette pick, card/art ready) and a
  chevron. Opens collapsed except a running tool (a still-running
  edible wait is restored from the persisted notification end time)
  or the last tool you had open.
- Pin any tool to a Pinned section at the top (pinned tools move
  there, never duplicate; pins persist). Recently used tools show
  as a Recent row; tapping one clears filters, expands it and
  scrolls to it. An "Active now" banner appears while the edible
  timer, box breathing or wind-down is running.
- Filtering/collapsing never loses in-progress state (timer,
  roulette result, favorites, typed playlist links, card options,
  battle picks, art). All existing tool behavior preserved.
  Toolkit surfaces use the 2.2.0 theme palette tokens, so Daylight
  is light and readable. No purple/blue anywhere.
- Unit tests added for catalog completeness, search/category
  filtering, pin ordering/persistence, recents, and status badges.
  Backend/web untouched; works against the deployed backend.
  NOT pushed/deployed with this build.

## 2.2.0 — Design showcase merge (Android versionCode 25, backend 2.2.0 source)
- Merged Juan's design showcase into the real app (implemented from its
  descriptions/tokens; the showcase's offline mock engine did NOT
  replace live chat): four live-switchable themes in Profile &
  Settings — Midnight and Daylight recolored emerald/gold/cream
  (showcase lavender removed, no purple/blue anywhere), Lounge
  (forest/mustard/cream, serif display, vinyl/cassette home cards),
  Study (near-black/lime, working Pomodoro focus ring). Legacy
  Dark/Light migrate to Midnight/Daylight; OLED/System remain.
- Rotary Vibe Dial on Home (drag with haptic detents, shortest-path
  wrap snap, tap-to-jump, Prev/Next steppers) driving the real
  vibe/persona/accent behavior; animated Canvas Bud blob companion
  (idle/listening/thinking/speaking/waving) in onboarding, persona
  picker, voice mode, history empty state and profile — Juan's orb
  artwork stays the hero and real-smoke background is unchanged.
- Home: orb + Vibe Dial + recent seshes + floating input capsule.
  Chat: dashed timeline thread, frosted AI cards, gold/emerald user
  pills, quick-reaction chips that send. Voice mode: pulsing organic
  rings, live highlighted transcript (recognizer partials), floating
  Stop/mute/use-text controls; hands-free preserved.
- Onboarding welcome (waving Bud, floating snippets, skip) once after
  the 21+ gate and sign-in. Persona carousel (Chill/Hype/Sage Bud)
  mapping to backend personas the deployed 2.1.0 API already accepts,
  with voice speed/pitch and reply-length presets that apply to TTS
  and chat. History: search, real 7-day mood dot strip, mood filter
  chips, grouped timeline cards. Profile: real stats tiles, theme
  swatches, grouped preferences (all existing settings kept).
- Settings sync hardened: full payload first, deployed-backend-safe
  subset retry (the live 2.1.0 strict schema rejected newer fields);
  backend source schema updated for showcase themes/persona and the
  previously-rejected fields. NOT deployed/pushed with this build —
  the app works against the live 2.1.0 backend.
- Unit tests added for theme palette audit (no purple/blue), dial
  math, persona mapping, mood strip/filters, Pomodoro, onboarding.

## 2.1.0 — Audit waves 1, 2 & 3 hardening (Android versionCode 24, backend/web 2.1.0)
- Wave 3: RFC 4180 formula-safe CSV export (GET /v1/me/export/csv, web
  export buttons), Sweet Spot wellnessAverages + stashRunway (backend,
  Android card parsing the real payload, web metric pills), quick-start
  prompt chips, Compose primitive-state perf, csv/insights tests.
- Wave 2: backend @fastify/jwt v10 + zod v4, PATCH /v1/conversations/:id
  rename (Android + Web), X-Request-Id header, insights unit tests; Web
  installable PWA (manifest, service worker, emerald/gold icon, CSP
  worker/manifest-src), streaming Stop + Copy reply, debounced history
  search, Escape/Ctrl+K shortcuts; Android ClickableText -> Material 3
  LinkAnnotation, API 26-30 full_backup_content.xml, off-main daily-art
  save; PRIVACY/TERMS refreshed for web/PWA.
- Wave 1 hardening across Android, backend, web and CI: discreet mode now
  swaps launcher aliases (MainActivity itself is never disabled and is
  force-reconciled on launch for pre-wave discreet upgraders), PBKDF2 PIN
  hashing (legacy SHA-256 hashes rehash on successful unlock), app-lock
  state no longer survives saved-state restore, backup/data-extraction
  rules exclude all domains, FileProvider narrowed to the share cache,
  delete-account cancels sesh/edible notifications like sign-out, and
  debug builds are never signed with the release key.
- Backend: trust only the immediate proxy hop for client IPs (spoofed
  X-Forwarded-For cannot defeat per-IP rate limits), PG_POOL_MAX
  validated/clamped, settings.voice deep-merged like contextSources,
  /v1/chat/stream body limit raised to 256KiB, user-context fence escapes
  embedded closing tags, rate-limiter/image-decode bounds, additive
  performance/FK indexes, graceful shutdown + serverless handler drain.
- Web: security headers (CSP, HSTS, frame denial, nosniff, referrer and
  permissions policies) via vercel.json.
- CI: release (R8) APK build with lint; signing secrets gated to push
  events; push builds fail if the keystore secret is missing or the APK
  is unsigned, and apksigner verifies the permanent cert SHA-256
  4713dfb283a392ebcf1ded88364652a8b34891f2c4569c97a0002bda811fd8f0.
  Installs over 2.0.3 (same signing key). Real smoke, flashing leaves and
  biometric login preserved; no blue/purple reintroduced.

## 2.0.3 — No-purple retheme (Android versionCode 23)
- Juan's rule: no blue AND no purple anywhere. Full palette is now
  emerald/gold/cream/red/green/yellow/amber on Android + Web.
- Smoke shaders (AGSL + WebGL): purple haze -> amber/gold lit smoke,
  green edges, white cores unchanged.
- Purple Haze theme/accent -> Amber Haze; Pink -> Coral; Creative vibe
  gold, Sleepy ember, Social red. Saved purpleHaze/pink settings migrate.
- Orb artwork, logo and launcher icons recolored: purple headphones/smoke
  -> gold/amber, green face preserved. Sesh cards, widget, gradients and
  daily-art prompts updated. Signed with the permanent key; installs
  over 2.0.2.

## 2.0.2 — Flashing marijuana leaves (Android versionCode 22)
- The flashing star sparkles around SeshBud are now flashing/twinkling
  marijuana leaves (seven-leaflet serrated vector leaf, green/gold/amber
  tints, drift + sway), following the Full/Subtle/Off smoke setting.
  No star shapes remain around the orb. Signed with the permanent
  SeshBud key; installs over 2.0.1.

## 2.0.1 — Permanent signing + biometric login (Android versionCode 21)
- FIX: every CI build previously used a fresh ephemeral debug key, so no
  APK installed over the previous one. Builds are now signed with the
  dedicated SeshBud key (CN=N3xUs Konc3ptz, cert SHA-256
  4713dfb283a392ebcf1ded88364652a8b34891f2c4569c97a0002bda811fd8f0)
  injected via GitHub Actions secrets. One uninstall of any pre-2.0.1
  build is required; after that, updates install over each other.
- Biometric LOGIN: after password sign-in, opt in to fingerprint/face
  sign-in. Session token encrypted under a biometric-bound Android
  Keystore key (CryptoObject, strong biometrics, invalidated by new
  biometric enrollment). Password fallback always available; toggle in
  Settings > Privacy, Security & Data; wiped on sign-out, password
  change, and account deletion.

## 2.0.0 — Smart Companion (audit Phase 3; Android versionCode 20, backend/web 2.0.0)
- Chat action proposals with inline Confirm/Dismiss chips (dose/edible timer, sesh, stash, check-in, journal, memory); nothing executes until confirmed.
- Hands-free voice loop, dispensary label scanner with editable confirm form, Sweet Spot insights, edible guardrail + onset calibration.
- Persistent sesh/edible notification, Quick-Log widget, reminders, biometric/PIN lock, Discreet Mode.
- Sesh-card templates + privacy toggles, gallery favorites/tags/remix, terpene + budget tracking, offline cache/queued dose sync.
- Backend: DB-backed rate limits, action/scan/insights/onset/gallery-meta endpoints, terpene/budget fields.

## 1.9.0 — UI Overhaul + Web Parity + Real Smoke (audit Phase 2; Android versionCode 19, backend/web 1.9.0)
- REAL smoke background: AGSL RuntimeShader (API 33+) domain-warped fbm
  shaping thin wispy plume trails curling up from the bottom and
  dissipating — like someone smoking in a dark room — purple+green tinted,
  layered depth; procedural noise-tile fallback pre-33. Full/Subtle/Off.
- Hero orb is Juan's artwork: glossy green glass orb face, heavy-lidded
  bloodshot eyes, smirk with lit blunt, beanie + purple headphones, with
  animated smoke-wisp overlay, breathing/glow rings, tap-to-talk; compact
  header orb is a tight face crop. Launcher icon/logo updated to the art.
- Settings hub (searchable, grouped): AI & Brain, Voice & Audio,
  Appearance & Motion, Sesh/Stash/Alerts, Privacy/Security/Data; synced
  via users.settings JSONB + PATCH /v1/me. Backend honors context-source
  toggles, custom instructions, response length in chat.
- Themes: Dark / OLED black / Light / System; accent follow-vibe or fixed;
  text scale. Nav: Chat/Sesh/Stash&Journal/Studio/Toolkit, History drawer,
  single-row header, vibe+persona sheet. Chat: full markdown, Stop
  Generating, Copy/Regenerate/Speak/Save-to-Memory, collapsible orb.
- Web parity: settings/profile, password change, account deletion, history
  switcher, memory + journal CRUD, image editing, data export; WebGL
  wispy-smoke background + glass orb. Backend: GET /v1/me/export,
  PATCH memories/strains.

## 1.8.2 — Quick Wins (audit Phase 1; Android versionCode 18, backend 1.8.2)
- Android Back now closes sheets and returns to Chat from any sub-screen
  instead of exiting; double-back on Chat exits with a toast.
- Spoken replies run through cleanMarkdown — no asterisks/bullets aloud.
- Exit removed from the chat bar; Sign out (with confirm) lives in the
  More sheet and Profile.
- Smoke background setting in Profile: Full / Subtle / Off, persisted;
  battery saver or reduced-motion starts new installs on Subtle.
- Edge-to-edge with status-bar padding; draft + open screen survive
  rotation (rememberSaveable); streaming updates throttled to ~16/s;
  header button relabeled "◐ Accent" (cycles accent themes, vibes override).
- Bud orb redesigned as a glass smoke orb: swirling vibe-hued smoke and
  trichome sparkle inside a glass sphere (rim light, specular shine,
  refraction edge), detailed expressive face in the smoke (brows, lidded
  blinking eyes with lashes, nose, blush; per-vibe + thinking/listening
  expressions, mouth animates while TTS speaks).
- Background noticeably smokier on Full: 40 layered puffs, curling wisps,
  fog banks pooling at the bottom, trichome sparkle (Subtle/Off unchanged
  in spirit — the toggle controls density).
- Backend: prepareChat context reads run in parallel (Promise.all) for
  faster first token; /health, /ready and / report version 1.8.2 from one
  constant; memory-extraction model via GROQ_MEMORY_MODEL.

## 1.8.1 — Android: cleaner nav, richer home, more cannabisy (versionCode 17)
- Cleaner nav: 5 main tabs (Chat, Sesh, Create, Stash, Toolkit) + More
  bottom sheet (Gallery, Journal, Memory, History, Profile), persistent
  on every screen with leaf-green active glow and bigger tap targets;
  swipe the nav bar to move between main tabs, edge-swipe chat to Sesh.
- Toolkit opens as a bottom sheet over the current screen (all tools kept).
- Richer home: quick cards under the orb (today's sesh, stash + low-stock
  warning, check-in, last strain, daily art) and vibe-contextual
  suggestion chips above the composer.
- Orb expressions per vibe (sleepy Zzz, munchies grin, creative sparkles,
  social heart eyes, chill smile; thinking/listening override).
- More cannabisy coloring: deep-forest background, bud/leaf greens,
  purple haze, pistil orange-gold, green-tinted glass, trichome sparkle
  in the smoke and around the orb, leaf-green gradients. No blue.
- Haptic ticks on tab/vibe switches, message entrance animation.
  Backend unchanged; installs over 1.8.0.

## 1.8.0 — Android: concept UI rebuild (versionCode 16)
- Native UI rebuilt to match Juan's concept / SeshBud Web look: drifting
  smoke background behind every screen, big glowing Bud orb hero on chat
  (breathing, expanding rings, faster pulse while thinking/listening,
  tap to talk, shrinks as the conversation grows), gradient logo,
  sesh clock pill + toolkit + theme toggle in the header, glass vibe
  pills with gradient selected state and animated hue shift, glass
  panels/bubbles/composer, floating glass bottom nav, orb hero on the
  age gate and sign-in screens. Palette green/purple/gold, no blue.
  All 1.7.0 functionality kept; backend unchanged.

## 1.7.0 — Android: SeshBud Web, native (versionCode 15)
- Ported the SeshBud Web experience into the native app: vibe picker
  (Chill/Creative/Munchies/Sleepy/Social) with hue-shift accent theming,
  persisted on-device, mapping to persona and PATCHed to /v1/me; tap the
  mascot (voice orb) to talk.
- Toolkit screen: edible wait timer (custom minutes, progress, notification
  when done), munchie roulette deluxe (editable favorites, spin, DoorDash/
  Uber Eats/Maps order links), box breathing (animated, cycles), vibe
  playlists (per-vibe URL slots + mood suggestion), shareable sesh card PNG
  (save/share), strain battle from the journal with chat verdict, daily
  themed art (vibe + strain, auto-saved to vault), sleepy wind-down
  (progressive dim overlay + breathing + lights-out countdown).
- Stash tracker screen (/v1/stash CRUD, ±0.5g controls, edit/delete) and
  dose-log stash deduction (−0.5g) on the Sesh screen.
- Sesh screen gains onset curve (estimate, same windows as web), tolerance
  meter, and T-break planner (PATCH /v1/me tbreak fields).
- Nav: Chat / Create / Gallery / Sesh / Stash / Toolkit / Journal / Memory /
  History / Profile. Palette green/purple/gold, no blue. Backend unchanged
  (already 1.7.0).

## 1.7.0 — SeshBud Web (backend) + web app
- SeshBud Web: Juan's concept UI (vibes + hue-shift theming, smoke, Bud orb,
  toolkit) rebuilt as a real single-page app at https://seshbud-web.vercel.app
  (`web/index.html`, self-contained, no CDNs). Age gate, login/register with
  the same account as Android, streaming chat (vibe -> persona), sesh/dose/
  check-in sync, Create + cloud vault gallery.
- Session bundle: stash tracker (table + /v1/stash CRUD, chat suggests from
  stash + journal, dose log can deduct grams), onset curve estimate,
  tolerance meter, T-break planner (users.tbreak_target_days/started_at via
  PATCH /v1/me), sleepy wind-down, voice orb (Web Speech API + spoken replies).
- Social bundle: shareable sesh card PNG, munchie roulette deluxe with
  favorites + order links, per-vibe playlist slots, strain battle from the
  journal, daily themed art.
- Backend CORS allowlist for the web origin (+ localhost dev; APP_ORIGIN env
  adds more). Android unaffected. Schema: stash_items + tbreak columns —
  run db:init before deploying the backend.

## 1.6.0 — Vault + Sesh
- Vault: generated/edited images auto-save to the cloud gallery server-side
  when S3/R2 storage is configured (best-effort; `galleryId` in the
  response). Gallery shows cloud thumbnails with Save-to-phone / Share /
  Set-wallpaper actions; Create gets the same actions.
- Image editing via Cloudflare Workers AI FLUX.2 [klein] 4B
  (`CLOUDFLARE_EDIT_MODEL` to override; app downscales inputs under
  512x512). OpenAI still preferred when `OPENAI_API_KEY` is set.
- Sesh companion: start/end sesh sessions with a live timer, dose log
  (method, amount, optional mg, strain), streak/T-break card, and daily
  mood/sleep/pain check-ins. Active sesh, today's doses, T-break days, and
  check-in averages feed chat context. "Feeling it yet?" onset prompt after
  20 minutes with quick-reply chat messages.
- Schema: sesh_sessions, dose_logs, checkins tables. Run db:init before
  deploying the backend.

## 1.5.0 — Brain + Face
- Auto-memory: SeshBud learns durable preferences from chat (Profile switch
  to turn off; review/delete in Memory), with a "Remembered" note in chat.
- Strain journal: log strains, ratings, effects, notes; recent entries feed
  chat recommendations.
- Streaming replies (SSE) with live token rendering and non-stream fallback.
- Deep answers toggle: bigger Groq model with automatic fallback.
- Animated mascot header, bold/bullet chat rendering, typing indicator,
  copy/share reply actions, message timestamps.
- Accent themes: Mint, Purple Haze, Sunset (persisted on-device).
- New maximalist mascot icon/logo.
- Schema: users.auto_memory, users.deep_answers, strain_logs table.
  Run db:init before deploying the backend.

## 1.4.0 — tests and release polish
- Backend unit tests (rate limiter, image validation) and integration tests
  (auth lifecycle, session revocation, validation, ownership, deletion)
  running in CI against a real PostgreSQL service container.
- Android JVM unit tests run in CI before the APK build.
- 21+ age gate on first launch; privacy summary in Profile; PRIVACY.md and
  TERMS.md drafts added for counsel review.
- Adaptive launcher icon; speech/TTS package-visibility queries; release
  build shrinking (R8) configured.
- GitHub Actions pinned to commit SHAs.
- `db:init` no longer requires psql. Schema adds the preferred-persona
  check constraint to older databases that lacked it.

## 1.3.0 — abuse and robustness hardening
- Per-account rate limits; timing-safe login; server-authoritative chat
  history; side-effect-free cached `/ready`; deletion-queue leases,
  backoff, and dead-lettering; gallery delete via durable outbox;
  magic-byte image validation; Android Keystore token storage.

## 1.2.2 — session revocation
- JWT token-version revocation (password change / account deletion kill
  existing tokens); masked password fields.

## 1.2.1 — CI fixes
- Workflow moved to repo root; committed package-lock.json; Gradle wrapper
  pinned with checksum; API URL from repository variable.

## 1.2.0 — CI build pipeline
- GitHub Actions backend build + debug APK artifact; speech recognizer
  cleanup on dispose.

## 1.1.0 — readiness and cloud cleanup
- `/ready` capability check; durable S3 deletion outbox.
