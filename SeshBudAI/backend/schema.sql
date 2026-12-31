CREATE EXTENSION IF NOT EXISTS pgcrypto;
CREATE TABLE IF NOT EXISTS users (
  id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  email TEXT NOT NULL UNIQUE,
  password_hash TEXT NOT NULL,
  display_name TEXT NOT NULL DEFAULT '',
  preferred_persona TEXT NOT NULL DEFAULT 'classic' CHECK (preferred_persona IN ('classic','comedian','chill','coach')),
  voice_replies BOOLEAN NOT NULL DEFAULT true,
  auto_memory BOOLEAN NOT NULL DEFAULT true,
  deep_answers BOOLEAN NOT NULL DEFAULT false,
  settings JSONB NOT NULL DEFAULT '{}'::jsonb,
  token_version INTEGER NOT NULL DEFAULT 0,
  created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE TABLE IF NOT EXISTS memories (
  id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  content TEXT NOT NULL CHECK (char_length(content) BETWEEN 1 AND 2000),
  category TEXT NOT NULL CHECK (category IN ('preference','profile','goal','other')),
  created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS memories_user_created_idx ON memories(user_id, created_at DESC);

CREATE TABLE IF NOT EXISTS conversations (
  id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  title TEXT NOT NULL DEFAULT 'New conversation' CHECK (char_length(title) <= 120),
  created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE TABLE IF NOT EXISTS conversation_messages (
  id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  conversation_id UUID NOT NULL REFERENCES conversations(id) ON DELETE CASCADE,
  user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  role TEXT NOT NULL CHECK (role IN ('user','assistant')),
  content TEXT NOT NULL CHECK (char_length(content) BETWEEN 1 AND 8000),
  created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS conversations_user_updated_idx ON conversations(user_id, updated_at DESC);
CREATE INDEX IF NOT EXISTS messages_conversation_created_idx ON conversation_messages(conversation_id, created_at);

ALTER TABLE users ADD COLUMN IF NOT EXISTS display_name TEXT NOT NULL DEFAULT '';
ALTER TABLE users ADD COLUMN IF NOT EXISTS preferred_persona TEXT NOT NULL DEFAULT 'classic';
ALTER TABLE users ADD COLUMN IF NOT EXISTS voice_replies BOOLEAN NOT NULL DEFAULT true;
-- Session revocation: password changes bump token_version, invalidating all
-- previously issued JWTs. Run db:init before deploying a backend that checks it.
ALTER TABLE users ADD COLUMN IF NOT EXISTS token_version INTEGER NOT NULL DEFAULT 0;


CREATE TABLE IF NOT EXISTS gallery_images (
  id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  object_key TEXT NOT NULL UNIQUE,
  file_name TEXT NOT NULL,
  mime_type TEXT NOT NULL CHECK (mime_type IN ('image/jpeg','image/png','image/webp')),
  byte_size INTEGER NOT NULL CHECK (byte_size BETWEEN 1 AND 12000000),
  created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS gallery_images_user_created_idx ON gallery_images(user_id, created_at DESC);


-- Durable outbox for cloud objects belonging to deleted accounts.
-- This table intentionally has no user foreign key so cleanup survives account deletion.
CREATE TABLE IF NOT EXISTS object_deletion_queue (
  id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  object_key TEXT NOT NULL UNIQUE,
  attempts INTEGER NOT NULL DEFAULT 0,
  last_error TEXT,
  next_attempt_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
  created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
  updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);
CREATE INDEX IF NOT EXISTS object_deletion_queue_created_idx
  ON object_deletion_queue(created_at);

-- Backoff/lease scheduling for the deletion queue (1.3.0). Run db:init before
-- deploying a backend that claims jobs with next_attempt_at.
ALTER TABLE object_deletion_queue ADD COLUMN IF NOT EXISTS next_attempt_at TIMESTAMPTZ NOT NULL DEFAULT NOW();
CREATE INDEX IF NOT EXISTS object_deletion_queue_next_attempt_idx
  ON object_deletion_queue(next_attempt_at);

-- Databases created before preferred_persona existed got the column via ALTER
-- without its CHECK constraint. Add it if missing (1.4.0).
DO $$
BEGIN
  IF NOT EXISTS (
    SELECT 1 FROM pg_constraint WHERE conname = 'users_preferred_persona_check'
  ) THEN
    ALTER TABLE users ADD CONSTRAINT users_preferred_persona_check
      CHECK (preferred_persona IN ('classic','comedian','chill','coach'));
  END IF;
END $$;

-- Brain (1.5.0): auto-memory opt-out + deep-answers model toggle.
-- Run db:init before deploying a backend that reads these columns.
ALTER TABLE users ADD COLUMN IF NOT EXISTS auto_memory BOOLEAN NOT NULL DEFAULT true;
ALTER TABLE users ADD COLUMN IF NOT EXISTS deep_answers BOOLEAN NOT NULL DEFAULT false;

-- Strain journal (1.5.0): the user's own logged experiences, injected into
-- chat context so recommendations use his history.
CREATE TABLE IF NOT EXISTS strain_logs (
  id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  strain TEXT NOT NULL CHECK (char_length(strain) BETWEEN 1 AND 120),
  effects TEXT NOT NULL DEFAULT '' CHECK (char_length(effects) <= 500),
  rating INTEGER NOT NULL CHECK (rating BETWEEN 1 AND 5),
  notes TEXT NOT NULL DEFAULT '' CHECK (char_length(notes) <= 1000),
  created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS strain_logs_user_created_idx ON strain_logs(user_id, created_at DESC);

-- Vault + Sesh (1.6.0): sesh sessions, dose log, daily check-ins.
-- Run db:init before deploying a backend that reads these tables.
CREATE TABLE IF NOT EXISTS sesh_sessions (
  id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  started_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  ended_at TIMESTAMPTZ,
  method TEXT NOT NULL DEFAULT 'flower' CHECK (method IN ('flower','vape','edible','dab','other')),
  strain_name TEXT NOT NULL DEFAULT '' CHECK (char_length(strain_name) <= 120),
  notes TEXT NOT NULL DEFAULT '' CHECK (char_length(notes) <= 1000)
);
CREATE INDEX IF NOT EXISTS sesh_sessions_user_started_idx ON sesh_sessions(user_id, started_at DESC);
CREATE TABLE IF NOT EXISTS dose_logs (
  id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  session_id UUID REFERENCES sesh_sessions(id) ON DELETE SET NULL,
  method TEXT NOT NULL DEFAULT 'flower' CHECK (method IN ('flower','vape','edible','dab','other')),
  amount_label TEXT NOT NULL DEFAULT '' CHECK (char_length(amount_label) <= 60),
  mg NUMERIC(8,2) CHECK (mg IS NULL OR (mg > 0 AND mg <= 10000)),
  strain_name TEXT NOT NULL DEFAULT '' CHECK (char_length(strain_name) <= 120),
  logged_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS dose_logs_user_logged_idx ON dose_logs(user_id, logged_at DESC);
CREATE TABLE IF NOT EXISTS checkins (
  id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  day DATE NOT NULL DEFAULT CURRENT_DATE,
  mood INTEGER NOT NULL CHECK (mood BETWEEN 1 AND 5),
  sleep INTEGER NOT NULL CHECK (sleep BETWEEN 1 AND 5),
  pain INTEGER NOT NULL CHECK (pain BETWEEN 1 AND 5),
  note TEXT NOT NULL DEFAULT '' CHECK (char_length(note) <= 500),
  created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  UNIQUE(user_id, day)
);
CREATE INDEX IF NOT EXISTS checkins_user_day_idx ON checkins(user_id, day DESC);

-- SeshBud Web Session bundle (1.7.0): stash tracker + T-break planner.
-- Run db:init before deploying a backend that reads these.
CREATE TABLE IF NOT EXISTS stash_items (
  id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  strain_name TEXT NOT NULL CHECK (char_length(strain_name) BETWEEN 1 AND 120),
  grams NUMERIC(8,2) NOT NULL DEFAULT 0 CHECK (grams >= 0 AND grams <= 100000),
  type TEXT NOT NULL DEFAULT 'flower' CHECK (type IN ('flower','vape','edible','dab','other')),
  notes TEXT NOT NULL DEFAULT '' CHECK (char_length(notes) <= 1000),
  created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS stash_items_user_idx ON stash_items(user_id, updated_at DESC);
ALTER TABLE users ADD COLUMN IF NOT EXISTS tbreak_target_days INTEGER CHECK (tbreak_target_days IS NULL OR (tbreak_target_days BETWEEN 1 AND 365));
ALTER TABLE users ADD COLUMN IF NOT EXISTS tbreak_started_at TIMESTAMPTZ;

-- Settings + profile (1.9.0): per-user JSONB settings blob (custom
-- instructions, response length, context-source toggles, appearance,
-- voice, sesh defaults, reminders). Validated in the API layer; the DB
-- only guarantees an object-shaped default. Run db:init before deploying
-- a backend that reads this column.
ALTER TABLE users ADD COLUMN IF NOT EXISTS settings JSONB NOT NULL DEFAULT '{}'::jsonb;

-- SeshBudAI 2.0.0: potency/terpene/price fields, edible onset tracking,
-- gallery favorites/tags, and DB-backed rate limiting. All idempotent;
-- run db:init before deploying a backend that reads these.
ALTER TABLE stash_items ADD COLUMN IF NOT EXISTS thc_percent NUMERIC(5,2) CHECK (thc_percent IS NULL OR (thc_percent >= 0 AND thc_percent <= 100));
ALTER TABLE stash_items ADD COLUMN IF NOT EXISTS cbd_percent NUMERIC(5,2) CHECK (cbd_percent IS NULL OR (cbd_percent >= 0 AND cbd_percent <= 100));
ALTER TABLE stash_items ADD COLUMN IF NOT EXISTS terpenes TEXT[] NOT NULL DEFAULT '{}';
ALTER TABLE stash_items ADD COLUMN IF NOT EXISTS price_per_gram NUMERIC(10,2) CHECK (price_per_gram IS NULL OR (price_per_gram >= 0 AND price_per_gram <= 100000));
ALTER TABLE strain_logs ADD COLUMN IF NOT EXISTS thc_percent NUMERIC(5,2) CHECK (thc_percent IS NULL OR (thc_percent >= 0 AND thc_percent <= 100));
ALTER TABLE strain_logs ADD COLUMN IF NOT EXISTS cbd_percent NUMERIC(5,2) CHECK (cbd_percent IS NULL OR (cbd_percent >= 0 AND cbd_percent <= 100));
ALTER TABLE strain_logs ADD COLUMN IF NOT EXISTS terpenes TEXT[] NOT NULL DEFAULT '{}';
ALTER TABLE strain_logs ADD COLUMN IF NOT EXISTS price_per_gram NUMERIC(10,2) CHECK (price_per_gram IS NULL OR (price_per_gram >= 0 AND price_per_gram <= 100000));
ALTER TABLE dose_logs ADD COLUMN IF NOT EXISTS onset_feeling_at TIMESTAMPTZ;
ALTER TABLE dose_logs ADD COLUMN IF NOT EXISTS onset_peak_at TIMESTAMPTZ;

CREATE TABLE IF NOT EXISTS gallery_meta (
  user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  image_id UUID NOT NULL REFERENCES gallery_images(id) ON DELETE CASCADE,
  favorite BOOLEAN NOT NULL DEFAULT false,
  tags TEXT[] NOT NULL DEFAULT '{}',
  created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  PRIMARY KEY (user_id, image_id)
);
CREATE INDEX IF NOT EXISTS gallery_meta_user_favorite_idx ON gallery_meta(user_id, favorite);

-- Fixed-window rate-limit buckets shared across API instances (2.0.0).
-- Rows are tiny and self-expiring via window_start; the cleanup timer
-- prunes stale buckets. No user FK: keys include IPs/emails for auth routes.
CREATE TABLE IF NOT EXISTS rate_limit_buckets (
  bucket_key TEXT PRIMARY KEY,
  count INTEGER NOT NULL DEFAULT 0,
  window_start TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS rate_limit_buckets_window_idx ON rate_limit_buckets(window_start);

-- Performance & FK-cascade indexes (audit wave 1).
CREATE INDEX IF NOT EXISTS conversation_messages_user_created_idx
  ON conversation_messages(user_id, created_at DESC);
CREATE INDEX IF NOT EXISTS gallery_meta_image_idx
  ON gallery_meta(image_id);
CREATE INDEX IF NOT EXISTS dose_logs_session_idx
  ON dose_logs(session_id);
CREATE INDEX IF NOT EXISTS stash_items_user_strain_lower_idx
  ON stash_items(user_id, lower(strain_name), updated_at DESC);

-- SeshBudAI 2.5.0 Wave 2 (hardening/privacy/performance). All additive and
-- idempotent; run db:init before deploying a backend that reads these.
-- Gallery thumbnails: optional JPEG thumb stored as its own object.
-- byte_size CHECK (1..12000000) is the same aligned 12 MB ceiling as the
-- API decode cap (GALLERY_IMAGE_MAX_BYTES); thumb cap is 256 KB.
ALTER TABLE gallery_images ADD COLUMN IF NOT EXISTS thumb_object_key TEXT;
ALTER TABLE gallery_images ADD COLUMN IF NOT EXISTS thumb_byte_size INTEGER
  CHECK (thumb_byte_size IS NULL OR (thumb_byte_size BETWEEN 1 AND 262144));
-- Memory provenance: 'manual' = user-typed / chat action, 'auto' =
-- auto-extracted after a chat reply. Existing rows default to 'manual'.
ALTER TABLE memories ADD COLUMN IF NOT EXISTS source TEXT NOT NULL DEFAULT 'manual'
  CHECK (source IN ('manual','auto'));
-- Password reset: only the SHA-256 hash of the emailed token is stored.
-- 30-minute expiry, single-use (used_at), cascade with the account.
CREATE TABLE IF NOT EXISTS password_reset_tokens (
  id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  token_hash TEXT NOT NULL UNIQUE,
  expires_at TIMESTAMPTZ NOT NULL,
  used_at TIMESTAMPTZ,
  created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS password_reset_tokens_user_idx
  ON password_reset_tokens(user_id, created_at DESC);
CREATE INDEX IF NOT EXISTS password_reset_tokens_expires_idx
  ON password_reset_tokens(expires_at);

-- SeshBudAI 2.6.0 Wave 3 (cure log). All additive and idempotent;
-- run db:init before deploying a backend that reads these.
-- Cure tracking per stash item: burp/humidity check-ins over time.
-- stash_item_id is TEXT with no FK on purpose: clients may log cure
-- entries for a stash item that only exists locally so far; ownership
-- is enforced by user_id in the API. Account deletion cascades via
-- user_id like every other user table.
CREATE TABLE IF NOT EXISTS cure_logs (
  id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  stash_item_id TEXT NOT NULL CHECK (char_length(stash_item_id) BETWEEN 1 AND 128),
  humidity_percent NUMERIC(5,2) CHECK (humidity_percent IS NULL OR (humidity_percent >= 0 AND humidity_percent <= 100)),
  note TEXT NOT NULL DEFAULT '' CHECK (char_length(note) <= 1000),
  burped BOOLEAN NOT NULL DEFAULT false,
  created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS cure_logs_user_item_created_idx
  ON cure_logs(user_id, stash_item_id, created_at DESC);
-- Optional cure window/targets on the stash item itself.
ALTER TABLE stash_items ADD COLUMN IF NOT EXISTS cure_started_at TIMESTAMPTZ;
ALTER TABLE stash_items ADD COLUMN IF NOT EXISTS cure_target_low NUMERIC(5,2)
  CHECK (cure_target_low IS NULL OR (cure_target_low >= 0 AND cure_target_low <= 100));
ALTER TABLE stash_items ADD COLUMN IF NOT EXISTS cure_target_high NUMERIC(5,2)
  CHECK (cure_target_high IS NULL OR (cure_target_high >= 0 AND cure_target_high <= 100));

-- SeshBudAI 2.7.0 Stage A (idempotent doses, passkeys, session manager).
-- All additive and idempotent; run db:init before deploying a backend
-- that reads these. Old clients that never send an idempotency key or
-- touch passkeys are unaffected.
-- Dose idempotency: clients retrying a dose POST (offline queue sync,
-- dropped connection) send the same UUID key; the partial unique index
-- makes the retry return the original row instead of double-logging.
ALTER TABLE dose_logs ADD COLUMN IF NOT EXISTS idempotency_key UUID;
CREATE UNIQUE INDEX IF NOT EXISTS dose_logs_user_idempotency_idx
  ON dose_logs(user_id, idempotency_key)
  WHERE idempotency_key IS NOT NULL;

-- WebAuthn passkeys (2.7.0). credential_id is the base64url credential
-- id from the authenticator; public_key is the base64url COSE public
-- key bytes (ES256 -7 or RS256 -257). Revocation is soft (revoked_at)
-- so a revoked credential stays auditable and can never re-register
-- under a different account. Account deletion cascades.
CREATE TABLE IF NOT EXISTS webauthn_credentials (
  id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  credential_id TEXT NOT NULL UNIQUE CHECK (char_length(credential_id) BETWEEN 1 AND 512),
  public_key TEXT NOT NULL CHECK (char_length(public_key) BETWEEN 1 AND 4096),
  sign_count BIGINT NOT NULL DEFAULT 0 CHECK (sign_count >= 0),
  transports TEXT[] NOT NULL DEFAULT '{}',
  name TEXT NOT NULL DEFAULT '' CHECK (char_length(name) <= 80),
  created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  last_used_at TIMESTAMPTZ,
  revoked_at TIMESTAMPTZ
);
CREATE INDEX IF NOT EXISTS webauthn_credentials_user_idx
  ON webauthn_credentials(user_id, created_at DESC);

-- WebAuthn challenges: only the SHA-256 hash is stored, 5-minute
-- expiry, single-use (used_at claimed atomically). user_id is NULL for
-- discoverable/usernameless sign-in challenges issued before we know
-- who is signing in.
CREATE TABLE IF NOT EXISTS webauthn_challenges (
  id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  challenge_hash TEXT NOT NULL UNIQUE,
  user_id UUID REFERENCES users(id) ON DELETE CASCADE,
  purpose TEXT NOT NULL CHECK (purpose IN ('register','auth')),
  expires_at TIMESTAMPTZ NOT NULL,
  used_at TIMESTAMPTZ,
  created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS webauthn_challenges_expires_idx
  ON webauthn_challenges(expires_at);
CREATE INDEX IF NOT EXISTS webauthn_challenges_user_idx
  ON webauthn_challenges(user_id, created_at DESC);

-- SeshBudAI 2.8.0 Stage B (ephemeral sesh rooms). All additive and
-- idempotent; run db:init before deploying a backend that reads these.
-- Privacy by design: these tables store ONLY what a member explicitly
-- posts in a room (chosen display name + message text) plus room
-- bookkeeping. No dose/health/journal/stash/email columns exist here
-- on purpose. Rooms are ephemeral: expires_at is bounded 1-24h at
-- creation, expired/closed rooms are deleted opportunistically on
-- access and by the cleanup cron, and every child row cascades.
-- Room codes are 6 chars from the unambiguous alphabet in
-- backend/src/rooms.ts (no 0/O/1/I/L).
CREATE TABLE IF NOT EXISTS sesh_rooms (
  id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  code TEXT NOT NULL UNIQUE CHECK (code ~ '^[ABCDEFGHJKMNPQRSTUVWXYZ23456789]{6}$'),
  host_user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  title TEXT NOT NULL DEFAULT 'Sesh room' CHECK (char_length(title) BETWEEN 1 AND 80),
  created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  expires_at TIMESTAMPTZ NOT NULL,
  max_members INTEGER NOT NULL DEFAULT 12 CHECK (max_members BETWEEN 2 AND 50),
  closed_at TIMESTAMPTZ,
  CHECK (expires_at > created_at)
);
CREATE INDEX IF NOT EXISTS sesh_rooms_expires_idx ON sesh_rooms(expires_at);
CREATE INDEX IF NOT EXISTS sesh_rooms_host_idx ON sesh_rooms(host_user_id, created_at DESC);

-- One row per (room, user). kicked_at keeps a removed member from
-- rejoining the same room; leaving deletes the row. display_name is
-- the name chosen for THIS room, never copied from the account.
CREATE TABLE IF NOT EXISTS room_members (
  room_id UUID NOT NULL REFERENCES sesh_rooms(id) ON DELETE CASCADE,
  user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  display_name TEXT NOT NULL CHECK (char_length(display_name) BETWEEN 1 AND 32),
  role TEXT NOT NULL DEFAULT 'member' CHECK (role IN ('host','member')),
  joined_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  last_seen_at TIMESTAMPTZ,
  kicked_at TIMESTAMPTZ,
  PRIMARY KEY (room_id, user_id)
);
CREATE INDEX IF NOT EXISTS room_members_user_idx ON room_members(user_id, joined_at DESC);

-- display_name is a snapshot at post time, so history reads correctly
-- even after the author leaves. Body cap mirrors ROOM_MESSAGE_MAX.
CREATE TABLE IF NOT EXISTS room_messages (
  id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  room_id UUID NOT NULL REFERENCES sesh_rooms(id) ON DELETE CASCADE,
  user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  display_name TEXT NOT NULL CHECK (char_length(display_name) BETWEEN 1 AND 32),
  body TEXT NOT NULL CHECK (char_length(body) BETWEEN 1 AND 500),
  created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS room_messages_room_created_idx
  ON room_messages(room_id, created_at, id);
CREATE INDEX IF NOT EXISTS room_messages_user_idx ON room_messages(user_id);

-- One-way, silent blocks (not room-scoped): a blocked user cannot join
-- rooms the blocker hosts, and their messages are hidden for the
-- blocker everywhere. No unblock route in Stage B.
CREATE TABLE IF NOT EXISTS room_blocks (
  blocker_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  blocked_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  PRIMARY KEY (blocker_id, blocked_id),
  CHECK (blocker_id <> blocked_id)
);
CREATE INDEX IF NOT EXISTS room_blocks_blocked_idx ON room_blocks(blocked_id);

-- Abuse reports for manual review. reported_user_id is nullable
-- (report the room itself) and SET NULL so a report survives the
-- reported account being deleted; the room cascade still removes
-- reports when the ephemeral room is pruned.
CREATE TABLE IF NOT EXISTS room_reports (
  id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  room_id UUID NOT NULL REFERENCES sesh_rooms(id) ON DELETE CASCADE,
  reporter_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  reported_user_id UUID REFERENCES users(id) ON DELETE SET NULL,
  reason TEXT NOT NULL DEFAULT 'Reported from room'
    CHECK (char_length(reason) BETWEEN 1 AND 500),
  created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS room_reports_room_idx ON room_reports(room_id, created_at DESC);
CREATE INDEX IF NOT EXISTS room_reports_reported_idx ON room_reports(reported_user_id);

-- SeshBudAI 2.9.0 Stage C (email verification). All additive and
-- idempotent; run db:init before deploying a backend that reads these.
-- Verification is a status flag, never a lockout: existing rows get
-- email_verified_at NULL (unverified) and keep full access. Tokens
-- mirror password_reset_tokens: only the SHA-256 hash is stored,
-- 24-hour expiry, single-use (used_at), cascade with the account.
-- created_at also drives the per-account resend cooldown/daily cap.
ALTER TABLE users ADD COLUMN IF NOT EXISTS email_verified_at TIMESTAMPTZ;
CREATE TABLE IF NOT EXISTS email_verification_tokens (
  id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  token_hash TEXT NOT NULL UNIQUE,
  expires_at TIMESTAMPTZ NOT NULL,
  used_at TIMESTAMPTZ,
  created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS email_verification_tokens_user_idx
  ON email_verification_tokens(user_id, created_at DESC);
CREATE INDEX IF NOT EXISTS email_verification_tokens_expires_idx
  ON email_verification_tokens(expires_at);
