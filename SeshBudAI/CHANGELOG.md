# Changelog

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
