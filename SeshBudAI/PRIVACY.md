# SeshBud AI Privacy Policy

> **Draft — have counsel review before public release, and fill in the
> operator name, contact email, and effective date.**

Effective date: _TBD_ · Operator: _TBD_ · Contact: _TBD_

SeshBud AI is for adults **21 and older**.

## What we store

- **Account:** your email address and a bcrypt-hashed password (never the
  password itself), plus profile preferences (display name, preferred
  persona, spoken-reply setting).
- **Conversations:** messages you exchange with SeshBud, stored so you can
  reopen and search your history.
- **Memories:** facts you explicitly save, plus — unless you switch
  auto-memory off in Profile — durable preferences SeshBud extracts from
  your chat messages. Every saved memory is visible and deletable in the
  Memory screen.
- **Strain journal, sesh sessions, dose logs, daily check-ins, stash, and
  T-break plans:** strain names, ratings, effects, session times/methods,
  dose amounts (including optional mg), mood/sleep/pain scores (1–5) with
  optional notes, stash entries (strain, grams, type, notes), and T-break
  target/start that you choose to log. These are used to personalize chat
  context (for example, an active sesh, today's doses, your current stash,
  T-break day count, and recent check-in averages).
- **Clients:** applies to both the SeshBud AI Android app and SeshBud Web
  (including its optional offline static-shell cache and local browser cache).
- **Images & label scans:** photos you attach to a chat or submit for
  dispensary label scanning are sent to our server for AI analysis and are not
  stored permanently by the scan endpoint. Images you generate or edit are saved
  in the app's private storage on your device and, when the cloud gallery is
  configured, auto-saved to private object storage tied to your account (the
  app tells you when this happens). You can delete cloud images at any time.
- **Voice:** speech recognition and text-to-speech run through your
  device's Android services or browser speech APIs. We do not store audio
  recordings.

## How it is used

Your data is used to operate the service: authentication, conversation
history, saved memories, and generating AI replies. Chat and image requests
are processed by third-party AI providers (currently Groq for chat/vision,
Cloudflare Workers AI and/or OpenAI for image generation/editing) through our
server; provider API keys are never shipped in the app. We do not sell your
personal data.

## Your controls

- Export a JSON copy of your account data (`GET /v1/me/export`) or CSV copies
  of your doses, check-ins, journal, and stash (`GET /v1/me/export/csv`) at
  any time from Profile/Settings.
- Rename or delete conversations, and edit or delete individual memories, all
  memories, individual dose logs, or cloud gallery images at any time.
- Delete your entire account from Profile. This permanently removes your
  account, conversations, memories, strain journal, sesh sessions, dose
  logs, check-ins, and stash, and queues cloud images for permanent
  deletion. Deletion cannot be undone.
- Changing your password immediately signs out all other sessions.

## Security

Passwords are hashed with bcrypt. Optional app-lock PINs are hashed on-device
with PBKDF2-HMAC-SHA256 (100,000 iterations). On Android, session tokens are
encrypted on-device with an Android Keystore AES-256-GCM key, and optional
biometric login stores a separate Keystore-bound encrypted token that you can
disable anytime (and that is automatically wiped on password change or account
deletion). Sessions can be revoked server-side. Production traffic uses HTTPS.
No system is perfectly secure; use a unique password.

## Changes

Material changes to this policy will be announced in the app or by email
before they take effect.
