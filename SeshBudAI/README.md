# SeshBud AI 3.0.1 — Android, Web & Backend

A native Android-first AI companion with a matching web client (`web/`) and Fastify/PostgreSQL backend (`backend/`). No application code, UI components, backend code, or brand assets are inherited from Stoner Bud-E.

## What's in this build

- Native Kotlin + Jetpack Compose Android client.
- Email registration and login against the API.
- JWT sessions encrypted with an Android Keystore AES-256-GCM key (no plaintext token storage).
- Four AI personas: Classic, Comedian, Chill, and Coach.
- Android speech-to-text input and spoken AI replies.
- Attach a photo from the device gallery and ask questions about it using Groq vision.
- Generate original images in the built-in Image Studio using the OpenAI Images API.
- Groq chat inference through the server only. The Groq key is never shipped in the APK.
- User-controlled memory: list, add, and delete saved memories;
  auto-learned memories are labeled by source with a 7-day
  "Recently learned" review (Undo/Keep) on web.
- Persistent conversation history: search by title or message content, reopen, and delete conversations.
- Editable profile preferences: display name, default persona, and spoken-reply preference.
- Change-password flow requiring the current password, email password
  reset (needs `RESEND_API_KEY` + `MAIL_FROM`), and sign-out-all-other-
  devices that keeps the current session.
- Permanent account deletion requiring password confirmation. User-owned conversations and memories are removed through database foreign-key cascades.
- Durable S3 deletion outbox: account deletion commits safely even if object storage is offline; failed object deletions remain queued for retry.
- Public `/ready` capability check reports database, Groq, image-generation, and cloud-gallery readiness without exposing secrets.
- Debounced live history search.
- Chat turns are stored transactionally after a successful Groq response.
- Fastify request validation, rate limiting, and bcrypt password hashing.
- 3.0 feature set (Waves 1-3 + Stages A-C): 15-tool Toolkit
  (Ground Me, onset simulator, cure log, COA link/QR/PDF,
  terpene fingerprint + menu ranking, soundscapes, vape/dab),
  Room local-first store + dose idempotency, passkeys + session
  manager, ephemeral sesh rooms, decoy PIN, Glance widgets,
  Quick Settings tiles, Wear OS companion (`android/wear`),
  email verification, full Web parity. Server-backed pieces
  activate after the deploy in `DEPLOY-3.0.md`; clients degrade
  plainly against the live 2.1.0 backend until then.

## Backend setup

Requires Node.js 20+, PostgreSQL, and a Groq API key.

```bash
cd backend
cp .env.example .env
# Set DATABASE_URL, JWT_SECRET (32+ random characters), GROQ_API_KEY, and OPENAI_API_KEY for image generation.
npm install
npm run db:init
npm run dev
```

`GET /health` and `/ready` are public. `/ready` returns capability flags and an HTTP 503 until database and Groq are configured. Registration and login are public. All other `/v1` routes require a bearer token.

## Android setup

Open the project root in Android Studio with JDK 17 support. Set the API URL in the **root** `gradle.properties` file:

```properties
SESHBUD_API_BASE_URL=https://your-api-host.example
```

The Android Gradle build reads this property into `BuildConfig.SESHBUD_API_BASE_URL`. For local emulator testing, use `http://10.0.2.2:8787` and temporarily enable cleartext traffic only in a debug manifest. Physical Android devices need a reachable LAN address and a development network configuration. Production must use HTTPS.

Then sync Gradle and run the Android app configuration.

## API contract

- `POST /v1/auth/register` and `POST /v1/auth/login`
- `GET /v1/me` and `PATCH /v1/me`
- `PATCH /v1/me/password` with `{ "currentPassword": "...", "newPassword": "10+ characters" }` — revokes all previously issued tokens and returns a fresh `token` for the current session
- `DELETE /v1/me` with `{ "password": "..." }` to permanently delete the account
- `GET /v1/conversations?q=search-term`
- `POST /v1/conversations`
- `PATCH /v1/conversations/:id` with `{ "title": "..." }` — rename a conversation
- `GET /v1/conversations/:id/messages`
- `DELETE /v1/conversations/:id`
- `GET /v1/memories`, `POST /v1/memories`
- `DELETE /v1/memories/:id` and `DELETE /v1/memories`
- `POST /v1/sesh/start`, `POST /v1/sesh/:id/end`, `GET /v1/sesh` — sesh sessions plus today's doses, check-ins, and streak/T-break stats.
- `POST /v1/doses`, `GET /v1/doses?days=`, `DELETE /v1/doses/:id` — dose log.
- `POST /v1/checkins` (upserts today), `GET /v1/checkins?days=30` — daily mood/sleep/pain check-ins.
- `POST /v1/images/generate` accepts a prompt and optional size; requires `OPENAI_API_KEY`, or `CLOUDFLARE_ACCOUNT_ID` + `CLOUDFLARE_API_TOKEN` for Cloudflare Workers AI (FLUX.1 Schnell, free tier). OpenAI is preferred when both are configured.
- `POST /v1/images/edit` accepts a base64 source image and an edit prompt; requires `OPENAI_API_KEY`.
- `POST /v1/chat` supports optional `imageData` and `imageMime` fields for vision input; `POST /v1/chat/stream` streams text-only SSE replies (`{"delta":"..."}` then `{"done":true}`).
- `POST /v1/actions/propose` and `POST /v1/actions/execute` — natural-language action proposals and execution.
- `POST /v1/scan/label` — dispensary label OCR/extraction.
- `GET /v1/stash`, `POST /v1/stash`, `PATCH /v1/stash/:id`, `DELETE /v1/stash/:id` — stash inventory.
- `GET /v1/strains`, `POST /v1/strains`, `PATCH /v1/strains/:id`, `DELETE /v1/strains/:id` — strain journal.
- `PATCH /v1/doses/:id/onset` and `GET /v1/insights/sweet-spot` — personalized onset tracking and sweet-spot insights (including 30-day `wellnessAverages` and `stashRunway`).
- `GET /v1/gallery`, `POST /v1/gallery`, `GET /v1/gallery/:id`, `PATCH /v1/gallery/:id/meta`, `DELETE /v1/gallery/:id` — private cloud vault gallery. List items carry signed short-lived `thumbUrl`/`fullUrl` paths (relative to the API origin) plus `usage` quota totals; uploads accept an optional `thumbBase64` JPEG (≤256 KB); over-quota uploads return 413 `gallery_quota_exceeded`.
- `POST /v1/auth/password-reset/request` `{ email }` and `POST /v1/auth/password-reset/confirm` `{ token, newPassword }` — reset links land on web as `/?reset=<token>`; 503 `reset_unavailable` when no mailer is configured.
- `POST /v1/auth/sign-out-all` — revokes every other session, returns a fresh `token` for the current one.
- `GET /v1/cure?stashItemId=`, `POST /v1/cure` `{ stashItemId, humidityPercent?, note?, burped? }`, `DELETE /v1/cure/:id` — cure/burp log per stash item (2.6.0; own-only; `stashItemId` is plain text, no FK, so locally-only items can be logged).
- `POST /v1/coa/fetch` `{ url }` — fetch a lab COA page and extract strain/THC/CBD/terpenes/batch/lab/test date (2.6.0). SSRF-guarded (https only, DNS answers checked for private/reserved ranges, manual redirects revalidated, 5s/512KB caps, HTML/text/JSON only). Failures return 200 `{ extraction, sourceUrl, manualEntry: true, message }`; unstated fields are null, never guessed.
- `POST /v1/doses` accepts an optional UUID `idempotencyKey` body field and/or `Idempotency-Key` header (2.7.0); retries return the original dose with `deduped:true` and must not re-apply client-side stash deduction.
- Passkeys (2.7.0, needs deploy + `WEBAUTHN_RP_ID`/`WEBAUTHN_ORIGINS` env + domain/assetlinks verification): `POST /v1/auth/passkey/register/options|verify` (auth), `POST /v1/auth/passkey/auth/options|verify`, `GET /v1/me/passkeys`, `DELETE /v1/me/passkeys/:id`. Unconfigured production returns plain 503 `passkeys_unavailable`.
- `GET /v1/me/sessions` and `POST /v1/me/sessions/revoke-others` (2.7.0) — stateless-JWT token-generation session view, labeled honestly.
- Rooms (2.8.0, needs deploy + `db:init`): `POST /v1/rooms`, `POST /v1/rooms/join`, `GET /v1/rooms`, `GET /v1/rooms/:id?since=`, `POST /v1/rooms/:id/messages|leave|kick|block|report`, `DELETE /v1/rooms/:id` (host). Ephemeral TTL rooms; payloads carry only chosen display name + posted messages, never dose/health/journal/stash data. Clients poll every `pollAfterMs` (5s).
- Settings (`PATCH /v1/me` `settings`) accept the Wave 3 keys `autoLockTimeoutMinutes`, `pauseAutoMemory`, `excludeJournalFromContext`, `excludeStashFromContext`, `unitsSystem`, `currencyCode`, `dailySoftCapMg`, `redoseBufferMinutes`, `shaderBudget`, `groundMeContactName`. `groundMeContactPhone` is local-only and rejected by the strict schema. Context switches are enforced in chat assembly: exclude* OR with `contextSources` (either disabling wins); `pauseAutoMemory` stops new auto-memory extraction.
- `GET /v1/me/export` — JSON export of user data (includes `cureLogs`).
- `GET /v1/me/export/csv?type=doses|checkins|strains|stash` — RFC 4180 CSV export with formula-injection neutralization.

## SeshBud Web

An installable PWA companion web client lives in `web/` (`index.html`, `app.js`, `app.css`, `stagec.js`, `manifest.webmanifest`, `sw.js`, `icon.svg`; CSP without unsafe-inline for script/style) with security headers and CSP configured in `web/vercel.json`. It targets the deployed HTTPS API (`https://seshbud-api.vercel.app`) and supports streaming chat with Stop/Copy controls, quick-start prompt chips, history search & rename, keyboard shortcuts (`Escape`, `Ctrl/Cmd+K`), stash, journal, Sweet Spot metric cards (dose, timing, stash runway, 30-day wellness averages), JSON/CSV data exports, gallery (lazy signed thumbnails, browser upload with thumbnail, quota
usage, full image on open; graceful scroll-loaded fallback against the
2.1.0 backend), image studio, label scan, offline dose queueing, password
reset, sign-out-all-other-devices, recently-learned memory review,
Ground Me (breathing pacer, hydration/snack/rest prompts, emergency
guidance, trusted-contact share/SMS on tap), an onset simulator
(typical-range bands for a planned dose, labeled estimates), Wave 3
privacy/pacing settings, and account management. Ground Me and the
simulator are client-side and work against the live 2.1.0 backend;
cure log, COA fetch, context-switch enforcement and Wave 3 settings
sync need the updated backend deployed (`npm run db:init` first).

## 3.0 staged roadmap

Juan chose "3.0 all of it staged" and expanded it with "add all
features too". Stages land signed + source before the next starts;
push/deploy remains a separate approval.

- **Stage A 2.7.0:** ViewModel/StateFlow extraction
  (Session/Settings/Toolkit), Room local-first store with verified
  migration, dose idempotency, passkeys + session manager,
  diagnostics share, sync status.
- **Stage B 2.8.0:** ephemeral group sesh rooms
  (backend/Android/Web, TTL auto-delete, only explicitly posted
  content shared), decoy PIN + notes with separate store, Glance
  widgets (Quick Log/Sesh/Ground Me/Stash & cure), Quick Settings
  tiles (Sesh, Ground Me), Wear OS companion in `android/wear`
  (quick-log presets, Ground Me pacer, sesh timer, complication;
  Data Layer sync into the phone offline queue with UUID
  idempotency, no token on the watch). Rooms need the updated
  backend deployed; decoy/widgets/tiles/wear work on-device now.
- **Stage C 2.9.0:** terpene fingerprint + menu ranking
  (Android/Web, anecdotal, sample-size honest), procedural
  soundscapes (synthesized, foreground service on Android, WebAudio
  on Web), QR COA scan (snap-or-pick photo, on-device decode, confirm
  before fetch) + PDF COA text extraction (on-device and backend,
  scanned PDFs degrade plainly), email verification (hashed
  single-use tokens, Resend mailer env, no lockout), full Web parity
  (showcase themes, Vibe Dial, 2.5D drag-orbit lounge, all 12 tools,
  cure/COA UI) with externalized JS/CSS and CSP without
  unsafe-inline, hand-written Baseline Profile rules. Toolkit is 15
  tools on Android. Email verification + backend PDF extraction need
  the updated backend deployed (`db:init` first, mailer env set);
  fingerprint/menu, soundscapes, QR decode and on-device PDF parsing
  work against the live 2.1.0 backend today.
- **Stage D 3.0.0 (this build):** final consolidation — full
  regression sweep, all 19 contract fixtures parsed by backend/
  Android/Web, version/consistency/a11y fixes, PRIVACY/TERMS
  completed for rooms/decoy/passkeys/email-verify/wear, CI
  coverage for web tests + wear lint/signer, and `DEPLOY-3.0.md`
  runbook. Nothing pushed/deployed; live backend/web remain
  2.1.0 and the deploy decision is Juan's.

## Privacy and release checklist

- Auto-memory extraction is enabled by default (opt-out) and can be disabled via Profile/Settings (`auto_memory`).
- Users can edit or delete individual memories, delete all memories, export their data, or delete their entire account.
- Account deletion removes the user row; PostgreSQL cascades remove that user's memories, conversations, and conversation messages.
- Password changes verify the current password before updating the bcrypt hash.
- Use managed PostgreSQL, HTTPS, a strong random JWT secret, and deployment secret management.
- Configure `DATABASE_SSL=true` when the database provider requires TLS.
- Before public release, add audit logging, counsel-reviewed privacy policy/terms, and device testing. (Password recovery, per-account abuse limits, automated tests, and image upload quota controls landed in 1.3.0–3.0.0.)
- Never commit `.env`, API keys, JWT secrets, or production database credentials.

## Build status

This is an actively developed source project, not a certified or release APK. The backend TypeScript build was verified locally (`npm ci` from the committed lockfile + `npm run build` + `npm run test:unit`). Android compilation, unit tests, lint, and release R8 builds are exercised by CI; integration tests against a configured PostgreSQL database and Groq key, and physical-device testing, should also be run before release.

## Image provider configuration

Vision requests use `GROQ_VISION_MODEL` (default `qwen/qwen3.8-27b`), a Groq model documented for image input. Text-only requests continue using `GROQ_MODEL`. Image generation is a separate provider integration: OpenAI (`OPENAI_API_KEY`, model via `OPENAI_IMAGE_MODEL`) is preferred when configured; otherwise Cloudflare Workers AI (`CLOUDFLARE_ACCOUNT_ID` + `CLOUDFLARE_API_TOKEN`, FLUX.1 Schnell) is used. Image editing uses OpenAI when configured, otherwise Cloudflare Workers AI FLUX.2 [klein] 4B (multipart `input_image_0`, inputs under 512x512; model via `CLOUDFLARE_EDIT_MODEL`). Generated/edited images auto-save to the cloud gallery when S3/R2 storage is configured. Image generation/editing is rate-limited per account (20/hour combined) on top of a per-IP limit. Provider usage may incur charges.

## Image gallery and editing

Generated and edited images are always saved in the app's private internal storage on the device. When S3/R2 cloud gallery storage is configured on the backend, generated and edited images also auto-upload to the user's private cloud vault (and device images can be synced from the Gallery screen). Local copies are removed if the app's data is cleared or the app is uninstalled. Image generation and editing are rate-limited per account and per client IP. Keep the API behind HTTPS and configure provider spending limits.

## Cloud gallery setup

Configure an S3-compatible bucket (AWS S3 or Cloudflare R2) in the backend environment:

```env
S3_BUCKET=your-private-bucket
S3_REGION=auto
S3_ENDPOINT=https://your-account.r2.cloudflarestorage.com
S3_ACCESS_KEY_ID=...
S3_SECRET_ACCESS_KEY=...
```

For AWS S3, omit `S3_ENDPOINT` and use the bucket's region. Keep the bucket private; the API streams images only after checking the authenticated user's ownership. Apply lifecycle rules and storage budgets to control costs. Run `npm run db:init` after updating the schema. The app's Gallery screen has a manual **Sync device images to cloud** action. Existing device images are retained locally; cloud copies appear in the same gallery and can be downloaded or deleted.

## Voice conversation mode

Tap the microphone button once to start continuous dictation. SeshBud reopens Android speech recognition after each captured phrase. Tap the button again to stop. This is hands-free speech capture, not a full-duplex live audio stream: the user still taps Send to submit a turn, and SeshBud's spoken response is played through Android text-to-speech.


## 1.1 operational hardening

Run `npm run db:init` to create the `object_deletion_queue` table. Account deletion now records cloud-object cleanup jobs in the same PostgreSQL transaction as the account deletion. S3 cleanup is attempted immediately after commit and retried by a background timer (see 1.3.0). If object storage is unavailable, the account deletion still completes and the queued objects remain pending rather than leaving a half-deleted account. Monitor `object_deletion_queue` for repeated failures; error messages are truncated and never returned to clients.

`GET /ready` returns only boolean capability flags (`database`, `groq`, `imageGeneration`, `cloudGallery`) and a readiness status. It never returns secret values or provider configuration.


## 1.2 build validation pipeline

The repository root includes `.github/workflows/ci.yml` (GitHub only discovers workflows at the repo root; the app sources live in `SeshBudAI/`). GitHub Actions runs three jobs:
1. **Backend:** Node 22, `npm ci` from the committed `backend/package-lock.json`, TypeScript build, unit tests, idempotent `npm run db:init` (run twice), and integration tests against PostgreSQL 16.
2. **Web:** validates `SeshBudAI/web/vercel.json` and `SeshBudAI/web/manifest.webmanifest` with `jq`, checks `SeshBudAI/web/sw.js` with `node --check`, and syntax-checks all inline `<script>` blocks in `SeshBudAI/web/index.html` using Node.
3. **Android:** Java 17 / Android SDK 35, runs `./gradlew :android:app:testDebugUnitTest :android:app:lintDebug :android:app:assembleRelease --no-daemon` using the committed Gradle wrapper. Signing keystore secrets are decoded only on `push` events and deleted in an `if: always()` step. A successful Android job publishes the release APK as the `seshbud-ai-release-apk` workflow artifact (kept 14 days).

Set a repository variable `SESHBUD_API_BASE_URL` to your deployed HTTPS API URL so CI-built APKs can actually sign in and chat; without it, CI warns and builds with the placeholder URL from `gradle.properties`.

The Android app now also cancels and destroys any active speech recognizer when its Compose screen is disposed, preventing a microphone listener from lingering after the app UI exits. Voice input remains continuous dictation with spoken replies, not a full-duplex live voice call.


## 1.2.2 security fixes

- **Session revocation.** JWTs now carry a `tv` (token version) claim checked against
  `users.token_version` on every authenticated request. Changing your password bumps the
  version and signs out every other session immediately; deleting your account removes the
  row, so its tokens stop working at once instead of lasting up to 30 days. Tokens issued
  before this release have no `tv` claim and are rejected — everyone signs in once more.
  **Deploy order:** run `npm run db:init` first (it adds `token_version` idempotently),
  then deploy the backend, then ship the app.
- **Password fields are masked.** Login, change-password, and delete-account fields use
  `PasswordVisualTransformation` with a password keyboard; the email field uses an email keyboard.


## 1.3.0 abuse and robustness hardening

- **Per-account rate limits** on top of the global per-IP limit: chat 30/minute and
  300/day per account; image generation/editing 20/hour per account; gallery uploads
  60/hour per account; login 10/15min per IP+email (30/15min per IP); registration
  5/hour per IP. Limits are in-memory per instance — move them to Redis or the
  database before running multiple API instances.
- **Login timing** no longer reveals whether an email is registered (a dummy bcrypt
  comparison runs for unknown emails).
- **Chat history is server-authoritative.** With a conversation ID, history is loaded
  from the database and client-supplied assistant turns are ignored; without one, only
  user messages are forwarded. History is capped at 20 messages / 32k characters.
- **`/ready` has no side effects** and caches its database probe for 5 seconds.
  Deletion-queue cleanup runs on a 5-minute timer (plus immediately after deletions),
  claims jobs with a lease (`SKIP LOCKED`), backs off exponentially on failure, and
  dead-letters after 10 attempts. Gallery deletion now uses the same durable outbox
  as account deletion instead of deleting from S3 inside the database transaction.
  **Deploy order:** `npm run db:init` first (adds `next_attempt_at`), then the backend.
- **Uploaded images are verified** by strict base64 decoding plus JPEG/PNG/WebP
  magic bytes; the declared MIME type is no longer trusted, and gallery object keys
  use the correct file extension.
- **Token storage** moved from the deprecated `androidx.security` alpha to a small
  Android Keystore AES-256-GCM store. Existing installs sign in once after upgrading.


## 1.4.0 tests and release polish

- **Tests in CI.** Backend: unit tests (`npm run test:unit`, rate limiter and
  image validation) plus integration tests (`npm run test:integration`)
  against a real PostgreSQL 16 service container — auth lifecycle, session
  revocation, validation boundaries, conversation/memory ownership, and
  account deletion. Android: JVM unit tests (`testDebugUnitTest`) run before
  the APK build. To run integration tests locally, start PostgreSQL,
  `npm run db:init`, start the API, then `npm run test:integration`.
- **Age gate and legal drafts.** First launch requires confirming 21+;
  Profile includes a privacy summary, and `PRIVACY.md` / `TERMS.md` drafts
  are in the repo for counsel review before public release.
- **Release polish.** Adaptive launcher icon, speech/TTS `<queries>`
  declarations, R8 shrinking configured for release builds, GitHub Actions
  pinned to commit SHAs, and `db:init` no longer needs `psql` installed.


## Deploying the backend on Vercel

The backend runs as a Vercel serverless function (`backend/api/handler.ts`
wraps the same Fastify app as the long-running `src/server.ts`):

1. Create a Vercel project from this repo with **Root Directory**
   `SeshBudAI/backend`.
2. Add a Neon Postgres database (Vercel Marketplace) and connect it so
   `DATABASE_URL` is injected. Set `DATABASE_SSL=true`.
3. Set `JWT_SECRET` (32+ random characters) and `CRON_SECRET` (random) in
   project env vars. Set `GROQ_API_KEY` for chat/vision and optionally
   `OPENAI_API_KEY` for image generation/editing, plus the `S3_*` vars for
   the cloud gallery. For password-reset email set `RESEND_API_KEY` and
   `MAIL_FROM` (and `APP_ORIGIN` to the web origin reset links land on);
   without them reset requests return 503 `reset_unavailable` and the
   clients say so plainly. Gallery quota defaults to 1000 images / 2 GiB
   per account; override with `GALLERY_MAX_IMAGES` / `GALLERY_MAX_BYTES`.
4. Run `npm run db:init` against the production `DATABASE_URL` once (and
   after schema changes) before deploying new backend code. Schema
   changes are additive/idempotent — safe to re-run, no data migration.
5. Deploy. `vercel.json` rewrites all routes to the function and registers
   a daily cron that drains the cloud-object deletion queue via
   `/internal/cleanup`.

Serverless notes: rate limits are per instance, and image generation can
approach the 60-second function limit on Hobby plans. For heavy use, run
`src/server.ts` on a long-running host instead — no code changes needed.
