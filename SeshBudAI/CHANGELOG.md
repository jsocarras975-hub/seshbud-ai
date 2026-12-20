# Changelog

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
