# SeshBud AI Privacy Policy

> **Draft — have counsel review before public release. The effective
> date below is a placeholder for counsel to set.**

Effective date: _[COUNSEL: set effective date]_ · Operator: N3xUs
Konc3ptz (brand name) · Contact: j.socarras@n3xuskonc3ptz.com

SeshBud AI is for adults **21 and older**.

## What we store

- **Account:** your email address and a bcrypt-hashed password (never the
  password itself), plus profile preferences (display name, preferred
  persona, spoken-reply setting).
- **Conversations:** messages you exchange with SeshBud, stored so you can
  reopen and search your history.
- **Memories:** facts you explicitly save, plus — unless you switch
  auto-memory off in Profile — durable preferences SeshBud extracts from
  your chat messages. Auto-learned memories are labeled as such, and
  recently learned ones (last 7 days) are surfaced for review with an
  Undo option. Every saved memory is visible and deletable in the
  Memory screen.
- **Strain journal, sesh sessions, dose logs, daily check-ins, stash, and
  T-break plans:** strain names, ratings, effects, session times/methods,
  dose amounts (including optional mg), mood/sleep/pain scores (1–5) with
  optional notes, stash entries (strain, grams, type, notes), and T-break
  target/start that you choose to log. These are used to personalize chat
  context (for example, an active sesh, today's doses, your current stash,
  T-break day count, and recent check-in averages).
- **Cure logs:** burp/humidity check-ins per stash item.
- **Passkeys (optional):** if you create one, we store its public key,
  a name you choose, and last-used time — never your fingerprint, face,
  or device PIN, which never leave your device. Revocable anytime.
- **Email verification:** whether your email is verified, plus hashed
  single-use verification/reset tokens (the raw token is only in the
  email we send). Being unverified never locks you out.
- **Sesh rooms:** ephemeral group rooms store only the display name
  you choose for that room and messages you explicitly post, plus
  membership/host bookkeeping. Your doses, health data, journal,
  stash, and email are never shared into a room. Rooms expire within
  1–24 hours and are then deleted; blocks/reports you file are kept
  for abuse handling.
- **On-device only:** decoy-PIN notes (separate local store), your
  Ground Me trusted-contact phone number, app-lock/decoy PIN hashes,
  and the redacted diagnostics log (shared only if you tap Share)
  never leave your device. The Wear OS companion holds no account
  token; dose taps sync through your phone.
- **Clients:** applies to the SeshBud AI Android app, its Wear OS
  companion, and SeshBud Web (including its optional offline
  static-shell cache and local browser cache).
- **Images & label scans:** photos you attach to a chat or submit for
  dispensary label scanning are sent to our server for AI analysis and are not
  stored permanently by the scan endpoint. Images you generate or edit are saved
  in the app's private storage on your device and, when the cloud gallery is
  configured, auto-saved to private object storage tied to your account (the
  app tells you when this happens). A small thumbnail may be stored
  alongside each cloud image so your gallery loads quickly; gallery
  images are served through short-lived signed links after checking
  your account owns them. A per-account storage quota applies — the
  app shows your usage and tells you plainly if an upload would exceed
  it. You can delete cloud images at any time.
- **Voice:** speech recognition and text-to-speech run through your
  device's Android services or browser speech APIs. We do not store audio
  recordings.

## How it is used

Your data is used to operate the service: authentication, conversation
history, saved memories, and generating AI replies. Chat and image requests
are processed by third-party AI providers (currently Groq for chat/vision,
Cloudflare Workers AI and/or OpenAI for image generation/editing) through our
server; provider API keys are never shipped in the app. Password-reset
and email-verification mail is sent through Resend when configured.
If you paste a COA link, our server fetches that lab page to extract
its contents; QR photos and COA PDFs you pick are parsed on your
device. Rate-limit records (IP address / account id / hashed email
with counters) are kept briefly to prevent abuse. We do not sell your
personal data.

## Your controls

- Export a JSON copy of your account data (`GET /v1/me/export`, including
  cure logs; room messages and passkey credentials are not part of the
  export) or CSV copies of your doses, check-ins, journal, and stash
  (`GET /v1/me/export/csv`) at any time from Profile/Settings.
- Rename or delete conversations, and edit or delete individual memories, all
  memories, individual dose logs, or cloud gallery images at any time.
- Delete your entire account from Profile. This permanently removes your
  account, conversations, memories, strain journal, sesh sessions, dose
  logs, check-ins, stash, cure logs, passkeys, and room memberships/
  messages, and queues cloud images for permanent deletion. Deletion
  cannot be undone. Decoy notes on the device are removed by clearing
  app data or uninstalling.
- Changing your password immediately signs out all other sessions.
- If you forget your password, you can request a reset link by email
  (when reset email is configured on the server); the link is
  single-use and time-limited. You can also sign out all other
  devices from Profile while staying signed in on the current one.

## Security

Passwords are hashed with bcrypt. Optional app-lock PINs are hashed on-device
with PBKDF2-HMAC-SHA256 (100,000 iterations). On Android, session tokens are
encrypted on-device with an Android Keystore AES-256-GCM key, and optional
biometric login stores a separate Keystore-bound encrypted token that you can
disable anytime (and that is automatically wiped on password change or account
deletion). On the web, the session token is kept in browser local
storage, so use a browser profile you trust. Sessions can be revoked
server-side. Production traffic uses HTTPS.
No system is perfectly secure; use a unique password.

## Changes

Material changes to this policy will be announced in the app or by email
before they take effect.
