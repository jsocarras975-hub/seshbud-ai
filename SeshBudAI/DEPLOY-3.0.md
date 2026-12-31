# SeshBudAI 3.0.0 — Deploy checklist (DO NOT RUN without Juan's approval)

Live today: backend + web **2.1.0**. Source: **3.0.0** (Waves 1–3 +
Stages A–D, nothing pushed/deployed since 2.1.0). This file is the
exact ordered runbook for when Juan approves. Nothing here has been
executed for 3.0.0.

## 0. Before anything

- [ ] Juan explicitly approves push + deploy (separate decisions:
      GitHub push, backend deploy, web deploy).
- [ ] Confirm targets: GitHub `jsocarras975-hub/seshbud-ai`
      (currently public — flip private first if Juan chooses),
      Vercel backend project `seshbud-api`
      (https://seshbud-api.vercel.app), web project `seshbud-web`
      (https://seshbud-web.vercel.app), Neon DB `seshbud-db`.
- [ ] Back up the production database (Neon branch/snapshot) and
      note the current live deployment IDs for rollback.
- [ ] Confirm the dedicated signing keystore has an off-VM backup
      (losing it blocks install-over updates forever).

## 1. Environment variables (backend project)

Already live from 2.1.0 (verify, don't re-enter blindly):
`DATABASE_URL`, `DATABASE_SSL=true`, `JWT_SECRET`, `GROQ_API_KEY`,
`CRON_SECRET`, `S3_BUCKET`, `S3_REGION`, `S3_ENDPOINT`,
`S3_ACCESS_KEY_ID`, `S3_SECRET_ACCESS_KEY`, plus optional
`GROQ_MODEL`, `GROQ_VISION_MODEL`, `OPENAI_API_KEY`,
`OPENAI_IMAGE_MODEL`, `CLOUDFLARE_ACCOUNT_ID`,
`CLOUDFLARE_API_TOKEN`, `CLOUDFLARE_IMAGE_MODEL`,
`CLOUDFLARE_EDIT_MODEL`, `APP_ORIGIN`, `PORT` (long-running host
only), `NODE_ENV=production`.

New/optional for 2.4.1→3.0.0 (purpose in `backend/.env.example`):

- [ ] `RESEND_API_KEY` + `MAIL_FROM` — password-reset AND
      email-verification mail. Without them both honestly return
      503 (`reset_unavailable` / `verification_unavailable`);
      nobody is locked out.
- [ ] `PASSWORD_RESET_URL_BASE=https://seshbud-web.vercel.app`
      (reset link = `<base>/?reset=<token>`).
- [ ] `EMAIL_VERIFICATION_URL_BASE=https://seshbud-web.vercel.app`
      (optional; falls back to `PASSWORD_RESET_URL_BASE`).
- [ ] `WEBAUTHN_RP_ID` — registrable domain passkeys bind to
      (e.g. `seshbud-web.vercel.app` or a custom domain).
- [ ] `WEBAUTHN_ORIGINS` — comma-separated exact origins: the web
      origin plus `android:apk-key-hash:<base64url cert hash>` for
      Android Credential Manager. Without both WebAuthn vars,
      production passkey endpoints return plain 503
      `passkeys_unavailable`; password sign-in is unaffected.
- [ ] `WEBAUTHN_RP_NAME=SeshBudAI` (optional display name).
- [ ] Optional tuning: `GALLERY_MAX_IMAGES` (default 1000),
      `GALLERY_MAX_BYTES` (default 2147483648), `GROQ_DEEP_MODEL`,
      `GROQ_MEMORY_MODEL`, `PG_POOL_MAX` (default 5, clamped 1–20),
      `TRUST_PROXY=false` only if NOT behind Vercel's proxy
      (default trusts the first hop).

## 2. Database first — additive only, idempotent

- [ ] Run `npm run db:init` against production `DATABASE_URL`
      **before** deploying the backend. Safe to re-run; CI runs it
      twice. It adds, in wave order:
  - 2.5.0: `gallery_images.thumb_object_key`,
    `thumb_byte_size`; `memories.source`; `password_reset_tokens`.
  - 2.6.0: `cure_logs`; `stash_items.cure_started_at`,
    `cure_target_low`, `cure_target_high`.
  - 2.7.0: `dose_logs.idempotency_key` + partial unique index;
    `webauthn_credentials`; `webauthn_challenges`.
  - 2.8.0: `sesh_rooms`, `room_members`, `room_messages`,
    `room_blocks`, `room_reports`.
  - 2.9.0: `users.email_verified_at`;
    `email_verification_tokens`.
  - (2.4.1 needs no migration — timezone lives in settings JSONB.)
- [ ] Verify: re-run `db:init` (no errors), spot-check the new
      tables exist. Old 2.1.0 backend keeps working on the new
      schema (all additive), so this step is safe before deploy
      and safe to leave in place on rollback.

## 3. Passkey domain verification (only if enabling passkeys)

- [ ] Publish `https://<RP domain>/.well-known/assetlinks.json`
      with the Android package `com.seshbud.ai` and the release
      signing-cert SHA-256 fingerprint
      `47:13:DF:B2:83:A3:92:EB:CF:1D:ED:88:36:46:52:A8:B3:48:91:F2:C4:56:9C:97:A0:00:2B:DA:81:1F:D8:F0`
      (relation `delegate_permission/common.get_login_creds`).
- [ ] Derive the `android:apk-key-hash:` origin from that cert
      hash (base64url of the raw SHA-256 bytes) and put it in
      `WEBAUTHN_ORIGINS` alongside the exact web origin.
- [ ] Until this is live, clients plainly say passkeys activate
      after server update + domain verification. No fake success.

## 4. Deploy backend, then web

- [ ] Push source to GitHub (if approved) and confirm CI green:
      backend unit + integration (Postgres 16), web checks +
      `web/test-stagec.mjs` (incl. all contract fixtures),
      Android phone+wear unit tests, lint + lintVitalRelease,
      signed release builds, signer verification for both APKs.
- [ ] Deploy backend (`SeshBudAI/backend`) to `seshbud-api`.
- [ ] Verify `GET /health` reports version `3.0.0` and
      `GET /ready` is all-green (database, Groq, imageGeneration,
      cloudGallery).
- [ ] Deploy web (`SeshBudAI/web`) to `seshbud-web`; verify the
      served page shows Web 3.0.0, CSP has no `unsafe-inline` for
      script/style, and the service worker cache name rolled.
- [ ] Play Console (only if publishing): add the Wear OS form
      factor and upload the wear artifact beside the phone one;
      same applicationId/signer. Sideloading needs none of this.

## 5. Smoke tests (throwaway account, then delete it)

- [ ] Register → sign in (Android + Web); wrong password plain error.
- [ ] Chat: send, stream, stop, regenerate (no duplicate user msg).
- [ ] Dose: log online; airplane-mode log → reconnect → syncs
      once (idempotency: retry shows "already logged", no double).
- [ ] Settings sync: change theme/depth/timezone on Android,
      confirm on Web; no silent failure message left hanging.
- [ ] Gallery: upload (thumb appears), open full, quota usage
      shown, delete.
- [ ] Password reset: request → email arrives (if mailer set) →
      link resets → other sessions signed out. Without mailer:
      plain 503 message in clients.
- [ ] Email verification: status shown, resend throttled, link
      verifies, unverified account never locked out.
- [ ] Passkeys: if env+assetlinks done — create + sign in on
      Android and Web, revoke works. If not done — plain
      "activates after…" gating, password login unchanged.
- [ ] Rooms: create on one account, join by code on another,
      post, host kick/close, TTL expiry deletes; confirm no
      dose/health/journal/stash data in room payloads.
- [ ] COA: paste link (confirm destination) + PDF; QR photo scan
      on Android; failures degrade to manual entry plainly.
- [ ] Cure log, Ground Me, onset simulator, fingerprint/menu,
      soundscapes on Android + Web.
- [ ] Decoy PIN (Android): both PINs behave, decoy shows notes
      only, widgets/notifications generic while decoy active.
- [ ] Widgets/tiles/Wear: Quick Log widget, sesh tile, watch
      quick-log queues offline and syncs on phone ack.
- [ ] Export JSON + CSV; delete throwaway account; confirm its
      cloud images queue for deletion.

## 6. Rollback

- Backend/web: redeploy the previous (2.1.0) deployment IDs noted
  in step 0. Schema additions are additive — leave them; the old
  backend ignores them. Clients degrade plainly against 2.1.0
  (safe-subset settings retry, gated passkeys/rooms/verification).
- Android: 3.0.0 installs over 2.9.0 (same signer). Downgrading
  the app reads only frozen legacy local payloads — 2.7.0+ Room
  changes won't appear and an already-synced legacy queued dose
  could re-send once (idempotency key prevents a double-log once
  the new backend is live).
- Env vars added in step 1 are inert for the old backend; remove
  only if abandoning the upgrade.
