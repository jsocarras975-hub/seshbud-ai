// SeshBudAI 2.8.0 Stage B: ephemeral sesh rooms — pure logic only
// (unit-tested in test/rooms.test.ts). No I/O here; app.ts owns DB,
// auth, and rate-limit wiring.
//
// Privacy by design: a room payload carries ONLY what a member
// explicitly posts in the room — the display name they chose for this
// room and their message text — plus room bookkeeping (code, title,
// expiry, member count). Dose, health, journal, stash, check-in, and
// email data never enter these shapes: the shape* functions below are
// explicit allowlists, so extra fields on a DB row (or a future join)
// cannot leak through by accident. Rooms are ephemeral: every room
// has a bounded TTL and is treated as gone once it expires or closes.
import { randomInt } from 'node:crypto';

// --- Constants (mirrored by schema.sql CHECKs and contracts.ts) --------------
export const ROOM_CODE_LENGTH = 6;
// Unambiguous alphabet: no 0/O, 1/I/L — codes get read aloud and typed
// from another phone, so lookalike characters are excluded entirely.
export const ROOM_CODE_ALPHABET = 'ABCDEFGHJKMNPQRSTUVWXYZ23456789';
export const ROOM_TTL_MIN_HOURS = 1;
export const ROOM_TTL_MAX_HOURS = 24;
export const ROOM_TTL_DEFAULT_HOURS = 6;
export const ROOM_MAX_MEMBERS_MIN = 2;
export const ROOM_MAX_MEMBERS_MAX = 50;
export const ROOM_MAX_MEMBERS_DEFAULT = 12;
export const ROOM_TITLE_MAX = 80;
export const ROOM_TITLE_DEFAULT = 'Sesh room';
export const ROOM_DISPLAY_NAME_MAX = 32;
export const ROOM_MESSAGE_MAX = 500;
export const ROOM_REPORT_REASON_MAX = 500;
/** Clients poll GET /v1/rooms/:id?since=… at this cadence. */
export const ROOM_POLL_AFTER_MS = 5_000;
/** Messages returned per detail/poll response (newest page, ascending). */
export const ROOM_MESSAGE_PAGE = 100;

// --- Room codes ---------------------------------------------------------------
/**
 * Fresh room code. `pick(maxExclusive)` is injectable for tests; the
 * default is crypto.randomInt so codes are not guessable in sequence
 * (the join rate limit is the second line of defense).
 */
export function generateRoomCode(
  pick: (maxExclusive: number) => number = max => randomInt(max)
): string {
  let code = '';
  for (let i = 0; i < ROOM_CODE_LENGTH; i++) {
    code += ROOM_CODE_ALPHABET[pick(ROOM_CODE_ALPHABET.length)];
  }
  return code;
}

/**
 * Normalize user-typed code input: case-insensitive, spaces and
 * hyphens ignored ("abc-def" / "ABC DEF" both mean ABCDEF). Returns
 * the canonical code, or null when it cannot be a room code.
 */
export function normalizeRoomCode(input: unknown): string | null {
  if (typeof input !== 'string') return null;
  const cleaned = input.toUpperCase().replace(/[\s-]+/g, '');
  return isValidRoomCode(cleaned) ? cleaned : null;
}

export function isValidRoomCode(code: unknown): code is string {
  return typeof code === 'string'
    && code.length === ROOM_CODE_LENGTH
    && [...code].every(ch => ROOM_CODE_ALPHABET.includes(ch));
}

// --- TTL / expiry ---------------------------------------------------------------
/** Bounded TTL choice: undefined -> default, out-of-range -> null. */
export function resolveTtlHours(input: unknown): number | null {
  if (input === undefined || input === null) return ROOM_TTL_DEFAULT_HOURS;
  if (typeof input !== 'number' || !Number.isInteger(input)) return null;
  return input >= ROOM_TTL_MIN_HOURS && input <= ROOM_TTL_MAX_HOURS ? input : null;
}

export function roomExpiresAt(nowMs: number, ttlHours: number): Date {
  return new Date(nowMs + ttlHours * 3_600_000);
}

/** Bounded member cap: undefined -> default, out-of-range -> null. */
export function resolveMaxMembers(input: unknown): number | null {
  if (input === undefined || input === null) return ROOM_MAX_MEMBERS_DEFAULT;
  if (typeof input !== 'number' || !Number.isInteger(input)) return null;
  return input >= ROOM_MAX_MEMBERS_MIN && input <= ROOM_MAX_MEMBERS_MAX ? input : null;
}

const toMs = (v: string | Date | null | undefined): number =>
  v instanceof Date ? v.getTime() : v ? Date.parse(v) : NaN;

/**
 * A room is gone when closed or past expiry — callers answer a plain
 * 404 either way, so probing cannot distinguish "expired" from
 * "never existed".
 */
export function isRoomGone(
  room: { expires_at?: string | Date; expiresAt?: string | Date;
          closed_at?: string | Date | null; closedAt?: string | Date | null },
  nowMs: number = Date.now()
): boolean {
  if (room.closed_at || room.closedAt) return true;
  const expires = toMs(room.expires_at ?? room.expiresAt);
  return !Number.isFinite(expires) || expires <= nowMs;
}

export function roomMsRemaining(
  room: { expires_at?: string | Date; expiresAt?: string | Date },
  nowMs: number = Date.now()
): number {
  const expires = toMs(room.expires_at ?? room.expiresAt);
  return Number.isFinite(expires) ? Math.max(0, expires - nowMs) : 0;
}

// --- Text validation ------------------------------------------------------------
// Control + invisible characters never belong in room text: they break
// rendering on other clients and can hide lookalike-name tricks.
const INVISIBLE_CHARS = /[\u200B-\u200D\u2060\uFEFF\u00AD\u180E]/g;
const CONTROL_CHARS = /[\u0000-\u0008\u000B\u000C\u000E-\u001F\u007F]/g;

export type TextResult =
  | { ok: true; value: string }
  | { ok: false; error: string };

/**
 * Display name the member chose FOR THIS ROOM (never the account
 * email/name unless they type it). Single line, capped, angle
 * brackets stripped, and email-shaped names rejected so nobody posts
 * their address by autocomplete accident.
 */
export function sanitizeDisplayName(input: unknown): TextResult {
  if (typeof input !== 'string') {
    return { ok: false, error: 'Pick a display name for this room' };
  }
  const value = input
    .replace(INVISIBLE_CHARS, '').replace(CONTROL_CHARS, '')
    .replace(/[<>]/g, '')
    .replace(/\s+/g, ' ')
    .trim();
  if (!value) return { ok: false, error: 'Pick a display name for this room' };
  if (value.length > ROOM_DISPLAY_NAME_MAX) {
    return { ok: false, error: `Display name must be ${ROOM_DISPLAY_NAME_MAX} characters or less` };
  }
  if (value.includes('@')) {
    return { ok: false, error: 'Use a display name, not an email address' };
  }
  return { ok: true, value };
}

/** Room title: optional, single line, capped; empty -> default. */
export function sanitizeRoomTitle(input: unknown): TextResult {
  if (input === undefined || input === null) return { ok: true, value: ROOM_TITLE_DEFAULT };
  if (typeof input !== 'string') return { ok: false, error: 'Room title must be text' };
  const value = input
    .replace(INVISIBLE_CHARS, '').replace(CONTROL_CHARS, '')
    .replace(/[<>]/g, '')
    .replace(/\s+/g, ' ')
    .trim();
  if (!value) return { ok: true, value: ROOM_TITLE_DEFAULT };
  if (value.length > ROOM_TITLE_MAX) {
    return { ok: false, error: `Room title must be ${ROOM_TITLE_MAX} characters or less` };
  }
  return { ok: true, value };
}

/** Message body: trimmed, non-empty, capped; newlines kept (max 2 in a row). */
export function validateRoomMessage(input: unknown): TextResult {
  if (typeof input !== 'string') return { ok: false, error: 'Write a message first' };
  const value = input
    .replace(INVISIBLE_CHARS, '').replace(CONTROL_CHARS, '')
    .replace(/\r\n?/g, '\n')
    .replace(/\n{3,}/g, '\n\n')
    .trim();
  if (!value) return { ok: false, error: 'Write a message first' };
  if (value.length > ROOM_MESSAGE_MAX) {
    return { ok: false, error: `Messages are capped at ${ROOM_MESSAGE_MAX} characters` };
  }
  return { ok: true, value };
}

/** Report reason: optional free text, capped; empty -> generic label. */
export function sanitizeReportReason(input: unknown): TextResult {
  if (input === undefined || input === null) return { ok: true, value: 'Reported from room' };
  if (typeof input !== 'string') return { ok: false, error: 'Report reason must be text' };
  const value = input
    .replace(INVISIBLE_CHARS, '').replace(CONTROL_CHARS, '')
    .replace(/\s+/g, ' ')
    .trim();
  if (value.length > ROOM_REPORT_REASON_MAX) {
    return { ok: false, error: `Report reason must be ${ROOM_REPORT_REASON_MAX} characters or less` };
  }
  return { ok: true, value: value || 'Reported from room' };
}

// --- Join / abuse decisions -------------------------------------------------------
export type RoomRole = 'host' | 'member';

export interface JoinDecision {
  ok: boolean;
  /** True when the caller is already an active member (idempotent re-join). */
  alreadyMember: boolean;
  status: number;
  code: string;
  error: string;
}

const joinFail = (status: number, code: string, error: string): JoinDecision =>
  ({ ok: false, alreadyMember: false, status, code, error });

/**
 * Who may join. Order matters for privacy: a kicked member and a
 * member the host has blocked both get a plain refusal that reveals
 * nothing about the room beyond what the code already told them.
 * Existing active members re-join idempotently (app restart, second
 * device) even when the room is at cap.
 */
export function decideJoin(input: {
  gone: boolean;
  existing: { role: RoomRole; kicked: boolean } | null;
  blockedByHost: boolean;
  memberCount: number;
  maxMembers: number;
}): JoinDecision {
  if (input.gone) return joinFail(404, 'room_not_found', 'Room not found — it may have expired');
  if (input.existing?.kicked) {
    return joinFail(403, 'room_kicked', 'You were removed from this room and cannot rejoin it');
  }
  if (input.existing) {
    return { ok: true, alreadyMember: true, status: 200, code: 'already_member', error: '' };
  }
  if (input.blockedByHost) {
    return joinFail(403, 'room_unavailable', 'You cannot join this room');
  }
  if (input.memberCount >= input.maxMembers) {
    return joinFail(409, 'room_full', 'This room is full');
  }
  return { ok: true, alreadyMember: false, status: 200, code: 'join', error: '' };
}

export interface AbuseDecision { ok: boolean; status: number; code: string; error: string }
const abuseOk: AbuseDecision = { ok: true, status: 200, code: 'ok', error: '' };
const abuseFail = (status: number, code: string, error: string): AbuseDecision =>
  ({ ok: false, status, code, error });

/** Kick: host only, never the host, never yourself, target must be a member. */
export function decideKick(input: {
  actorId: string; actorRole: RoomRole | null;
  targetId: string; targetRole: RoomRole | null; targetKicked: boolean;
}): AbuseDecision {
  if (!input.actorRole) return abuseFail(403, 'not_member', 'Join this room first');
  if (input.actorRole !== 'host') return abuseFail(403, 'host_only', 'Only the host can remove members');
  if (input.targetId === input.actorId) return abuseFail(400, 'cannot_kick_self', 'You cannot remove yourself — close the room instead');
  if (!input.targetRole || input.targetKicked) return abuseFail(404, 'member_not_found', 'That member is not in this room');
  if (input.targetRole === 'host') return abuseFail(400, 'cannot_kick_host', 'The host cannot be removed');
  return abuseOk;
}

/** Block: any member, never yourself; target need not still be present. */
export function decideBlock(input: {
  actorId: string; actorRole: RoomRole | null; targetId: string;
}): AbuseDecision {
  if (!input.actorRole) return abuseFail(403, 'not_member', 'Join this room first');
  if (input.targetId === input.actorId) return abuseFail(400, 'cannot_block_self', 'You cannot block yourself');
  return abuseOk;
}

/** Report: any member; reporting a specific person must not be yourself. */
export function decideReport(input: {
  actorId: string; actorRole: RoomRole | null; targetId: string | null;
}): AbuseDecision {
  if (!input.actorRole) return abuseFail(403, 'not_member', 'Join this room first');
  if (input.targetId && input.targetId === input.actorId) {
    return abuseFail(400, 'cannot_report_self', 'You cannot report yourself');
  }
  return abuseOk;
}

/**
 * Messages the viewer may see: anything from a user they blocked is
 * hidden (their own messages always show). Blocking is one-way and
 * silent — the blocked person is never told.
 */
export function filterVisibleMessages<T extends { userId?: string; user_id?: string }>(
  messages: T[], blockedUserIds: ReadonlySet<string>, viewerId: string
): T[] {
  return messages.filter(m => {
    const author = m.userId ?? m.user_id;
    return author === viewerId || !author || !blockedUserIds.has(author);
  });
}

// --- Polling cursor ---------------------------------------------------------------
export type PollCursor =
  | { kind: 'none' }
  | { kind: 'id'; id: string }
  | { kind: 'time'; atMs: number }
  | { kind: 'invalid'; error: string };

const UUID_RE = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

/**
 * `?since=` accepts the last message id the client saw (preferred —
 * exact, no clock skew) or an ISO timestamp. Anything else is a plain
 * 400 rather than a silently-wrong page.
 */
export function parsePollCursor(since: unknown): PollCursor {
  if (since === undefined || since === null || since === '') return { kind: 'none' };
  if (typeof since !== 'string') return { kind: 'invalid', error: 'Invalid since cursor' };
  const value = since.trim();
  if (!value) return { kind: 'none' };
  if (UUID_RE.test(value)) return { kind: 'id', id: value.toLowerCase() };
  const atMs = Date.parse(value);
  if (Number.isFinite(atMs) && /^\d{4}-\d{2}-\d{2}T/.test(value)) return { kind: 'time', atMs };
  return { kind: 'invalid', error: 'Invalid since cursor — pass the last message id or an ISO timestamp' };
}

/**
 * Pure mirror of the SQL page logic, for tests: messages strictly
 * after the cursor, ascending. An id cursor that is not in the list
 * (message pruned, or a cursor from another room) falls back to the
 * whole list so the client resyncs instead of missing messages.
 */
export function messagesAfter<T extends { id: string; createdAt?: string; created_at?: string }>(
  messages: T[], cursor: PollCursor
): T[] {
  if (cursor.kind === 'none' || cursor.kind === 'invalid') return [...messages];
  if (cursor.kind === 'time') {
    return messages.filter(m => toMs(m.createdAt ?? m.created_at) > cursor.atMs);
  }
  const idx = messages.findIndex(m => m.id.toLowerCase() === cursor.id);
  return idx === -1 ? [...messages] : messages.slice(idx + 1);
}

/** Cursor the client should send next poll: newest message id seen. */
export function nextCursor(
  messages: Array<{ id: string }>, previous: string | null
): string | null {
  return messages.length ? messages[messages.length - 1].id : previous;
}

// --- Payload shaping (privacy allowlists) -----------------------------------------
const iso = (v: string | Date | null | undefined): string | null => {
  if (!v) return null;
  return v instanceof Date ? v.toISOString() : String(v);
};

export interface RoomSummary {
  id: string; code: string; title: string; hostUserId: string;
  role: RoomRole; maxMembers: number; memberCount: number;
  createdAt: string | null; expiresAt: string | null; pollAfterMs: number;
}

/** Allowlist shape for a room row — nothing else on the row can leak. */
export function shapeRoom(
  row: Record<string, unknown>, viewerRole: RoomRole, memberCount: number
): RoomSummary {
  return {
    id: String(row.id),
    code: String(row.code),
    title: String(row.title ?? ROOM_TITLE_DEFAULT),
    hostUserId: String(row.host_user_id ?? row.hostUserId),
    role: viewerRole,
    maxMembers: Number(row.max_members ?? row.maxMembers),
    memberCount,
    createdAt: iso(row.created_at as string | Date),
    expiresAt: iso(row.expires_at as string | Date),
    pollAfterMs: ROOM_POLL_AFTER_MS
  };
}

export interface RoomMember {
  userId: string; displayName: string; role: RoomRole;
  joinedAt: string | null; lastSeenAt: string | null; isSelf: boolean;
}

/** Allowlist shape for a member row (display name they chose + role). */
export function shapeMember(row: Record<string, unknown>, viewerId: string): RoomMember {
  const userId = String(row.user_id ?? row.userId);
  return {
    userId,
    displayName: String(row.display_name ?? row.displayName ?? ''),
    role: (row.role === 'host' ? 'host' : 'member') as RoomRole,
    joinedAt: iso(row.joined_at as string | Date),
    lastSeenAt: iso(row.last_seen_at as string | Date),
    isSelf: userId === viewerId
  };
}

export interface RoomMessage {
  id: string; userId: string; displayName: string; body: string;
  createdAt: string | null; isSelf: boolean;
}

/** Allowlist shape for a message row (author snapshot + posted text). */
export function shapeMessage(row: Record<string, unknown>, viewerId: string): RoomMessage {
  const userId = String(row.user_id ?? row.userId);
  return {
    id: String(row.id),
    userId,
    displayName: String(row.display_name ?? row.displayName ?? ''),
    body: String(row.body ?? ''),
    createdAt: iso(row.created_at as string | Date),
    isSelf: userId === viewerId
  };
}
