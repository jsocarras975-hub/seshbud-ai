// SeshBudAI 2.8.0 Stage B backend tests: ephemeral sesh rooms pure
// logic (codes, TTL/caps, text validation, join/kick/block/report
// decisions, polling cursor, privacy allowlist shaping) plus the
// contracts/room-*.json golden fixtures parsed by the exact zod
// schemas the routes use.
import assert from 'node:assert/strict';
import test from 'node:test';
import { readFileSync } from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import {
  roomActionResponseSchema, roomCreateSchema, roomDetailSchema,
  roomErrorSchema, roomJoinSchema, roomListSchema,
  roomMessageCreateSchema, roomMessageResponseSchema,
  roomReportResponseSchema, roomReportSchema, roomTargetSchema
} from '../src/contracts.js';
import {
  decideBlock, decideJoin, decideKick, decideReport,
  filterVisibleMessages, generateRoomCode, isRoomGone, isValidRoomCode,
  messagesAfter, nextCursor, normalizeRoomCode, parsePollCursor,
  resolveMaxMembers, resolveTtlHours, roomExpiresAt, roomMsRemaining,
  sanitizeDisplayName, sanitizeReportReason, sanitizeRoomTitle,
  shapeMember, shapeMessage, shapeRoom, validateRoomMessage,
  ROOM_CODE_ALPHABET, ROOM_CODE_LENGTH, ROOM_MESSAGE_MAX, ROOM_POLL_AFTER_MS
} from '../src/rooms.js';

const contractsDir = path.join(
  path.dirname(fileURLToPath(import.meta.url)), '..', '..', 'contracts');
const fixture = (name: string) =>
  JSON.parse(readFileSync(path.join(contractsDir, name), 'utf8'));

const HOST = '3f8a2c1e-7b4d-4e6f-9c1a-2b3d4e5f6a7b';
const MEMBER = '4a9b3d2f-8c5e-4f7a-8d2b-3c4e5f6a7b8c';
const NOW = Date.parse('2026-12-31T15:00:00.000Z');

// --- room codes -----------------------------------------------------------------

test('room code alphabet is unambiguous: no 0/O/1/I/L, no duplicates', () => {
  for (const ch of '01OIL') assert.equal(ROOM_CODE_ALPHABET.includes(ch), false, ch);
  assert.equal(new Set(ROOM_CODE_ALPHABET).size, ROOM_CODE_ALPHABET.length);
  assert.equal(ROOM_CODE_LENGTH, 6);
});

test('generateRoomCode: format holds, injectable picker is deterministic', () => {
  for (let i = 0; i < 200; i++) assert.equal(isValidRoomCode(generateRoomCode()), true);
  let n = 0;
  const code = generateRoomCode(() => n++);
  assert.equal(code, ROOM_CODE_ALPHABET.slice(0, 6));
  assert.equal(generateRoomCode(() => ROOM_CODE_ALPHABET.length - 1),
    ROOM_CODE_ALPHABET.at(-1)!.repeat(6));
});

test('normalizeRoomCode: case/spaces/hyphens forgiven, lookalikes rejected', () => {
  assert.equal(normalizeRoomCode('K7M2PX'), 'K7M2PX');
  assert.equal(normalizeRoomCode('k7m-2px'), 'K7M2PX');
  assert.equal(normalizeRoomCode(' k7m 2px '), 'K7M2PX');
  assert.equal(normalizeRoomCode('K7M2P'), null); // too short
  assert.equal(normalizeRoomCode('K7M2PXX'), null); // too long
  assert.equal(normalizeRoomCode('K7M2P0'), null); // zero not in alphabet
  assert.equal(normalizeRoomCode('K7M2PO'), null); // letter O not in alphabet
  assert.equal(normalizeRoomCode(''), null);
  assert.equal(normalizeRoomCode(123456), null);
  assert.equal(normalizeRoomCode(null), null);
});

// --- TTL / caps / expiry ----------------------------------------------------------

test('resolveTtlHours: default 6, bounded 1-24, junk rejected', () => {
  assert.equal(resolveTtlHours(undefined), 6);
  assert.equal(resolveTtlHours(null), 6);
  assert.equal(resolveTtlHours(1), 1);
  assert.equal(resolveTtlHours(24), 24);
  assert.equal(resolveTtlHours(0), null);
  assert.equal(resolveTtlHours(25), null);
  assert.equal(resolveTtlHours(2.5), null);
  assert.equal(resolveTtlHours('6'), null);
});

test('resolveMaxMembers: default 12, bounded 2-50, junk rejected', () => {
  assert.equal(resolveMaxMembers(undefined), 12);
  assert.equal(resolveMaxMembers(2), 2);
  assert.equal(resolveMaxMembers(50), 50);
  assert.equal(resolveMaxMembers(1), null);
  assert.equal(resolveMaxMembers(51), null);
  assert.equal(resolveMaxMembers(3.5), null);
});

test('roomExpiresAt / isRoomGone / roomMsRemaining: expiry is a hard wall', () => {
  const expires = roomExpiresAt(NOW, 6);
  assert.equal(expires.toISOString(), '2026-12-31T21:00:00.000Z');
  const room = { expires_at: expires, closed_at: null };
  assert.equal(isRoomGone(room, NOW), false);
  assert.equal(isRoomGone(room, expires.getTime() - 1), false);
  assert.equal(isRoomGone(room, expires.getTime()), true);
  assert.equal(isRoomGone({ ...room, closed_at: new Date(NOW) }, NOW), true);
  assert.equal(isRoomGone({ expires_at: 'not-a-date' }, NOW), true);
  assert.equal(roomMsRemaining(room, NOW), 6 * 3_600_000);
  assert.equal(roomMsRemaining(room, expires.getTime() + 1000), 0);
});

// --- text validation ---------------------------------------------------------------

test('sanitizeDisplayName: trims/collapses, caps, rejects email-shaped names', () => {
  assert.deepEqual(sanitizeDisplayName('  Kar7oon  '), { ok: true, value: 'Kar7oon' });
  assert.deepEqual(sanitizeDisplayName('Bud   Fan'), { ok: true, value: 'Bud Fan' });
  assert.deepEqual(sanitizeDisplayName('<b>Bud</b>'), { ok: true, value: 'bBud/b' });
  assert.equal(sanitizeDisplayName('').ok, false);
  assert.equal(sanitizeDisplayName('   ').ok, false);
  assert.equal(sanitizeDisplayName('x'.repeat(33)).ok, false);
  assert.equal(sanitizeDisplayName('x'.repeat(32)).ok, true);
  assert.equal(sanitizeDisplayName('bud@example.com').ok, false);
  assert.equal(sanitizeDisplayName(42).ok, false);
  // Invisible characters cannot hide a lookalike name.
  assert.deepEqual(sanitizeDisplayName('K\u200Bar7oon'), { ok: true, value: 'Kar7oon' });
});

test('sanitizeRoomTitle: optional with default, capped at 80', () => {
  assert.deepEqual(sanitizeRoomTitle(undefined), { ok: true, value: 'Sesh room' });
  assert.deepEqual(sanitizeRoomTitle('  '), { ok: true, value: 'Sesh room' });
  assert.deepEqual(sanitizeRoomTitle(' Friday  wind-down '),
    { ok: true, value: 'Friday wind-down' });
  assert.equal(sanitizeRoomTitle('x'.repeat(81)).ok, false);
  assert.equal(sanitizeRoomTitle('x'.repeat(80)).ok, true);
});

test('validateRoomMessage: trim, non-empty, 500 cap, blank-line squeeze', () => {
  assert.deepEqual(validateRoomMessage('  hello room  '), { ok: true, value: 'hello room' });
  assert.equal(validateRoomMessage('').ok, false);
  assert.equal(validateRoomMessage('   \n  ').ok, false);
  assert.equal(validateRoomMessage('x'.repeat(ROOM_MESSAGE_MAX)).ok, true);
  assert.equal(validateRoomMessage('x'.repeat(ROOM_MESSAGE_MAX + 1)).ok, false);
  assert.deepEqual(validateRoomMessage('a\r\n\r\n\r\n\r\nb'), { ok: true, value: 'a\n\nb' });
  assert.equal(validateRoomMessage(null).ok, false);
});

test('sanitizeReportReason: optional, default label, capped', () => {
  assert.deepEqual(sanitizeReportReason(undefined), { ok: true, value: 'Reported from room' });
  assert.deepEqual(sanitizeReportReason('  Spam   links '), { ok: true, value: 'Spam links' });
  assert.equal(sanitizeReportReason('x'.repeat(501)).ok, false);
});

// --- join / abuse decisions ---------------------------------------------------------

const joinBase = {
  gone: false, existing: null, blockedByHost: false,
  memberCount: 2, maxMembers: 12
};

test('decideJoin: open room joins, gone room is a plain 404', () => {
  assert.equal(decideJoin(joinBase).ok, true);
  const gone = decideJoin({ ...joinBase, gone: true });
  assert.deepEqual([gone.ok, gone.status, gone.code], [false, 404, 'room_not_found']);
});

test('decideJoin: kicked cannot rejoin, blocked-by-host gets a vague refusal', () => {
  const kicked = decideJoin({
    ...joinBase, existing: { role: 'member', kicked: true }
  });
  assert.deepEqual([kicked.ok, kicked.status, kicked.code], [false, 403, 'room_kicked']);
  const blocked = decideJoin({ ...joinBase, blockedByHost: true });
  assert.deepEqual([blocked.ok, blocked.status, blocked.code],
    [false, 403, 'room_unavailable']);
  assert.equal(/block/i.test(blocked.error), false); // never reveals the block
});

test('decideJoin: cap enforced for newcomers, existing members re-join at cap', () => {
  const full = decideJoin({ ...joinBase, memberCount: 12, maxMembers: 12 });
  assert.deepEqual([full.ok, full.status, full.code], [false, 409, 'room_full']);
  const again = decideJoin({
    ...joinBase, memberCount: 12, maxMembers: 12,
    existing: { role: 'member', kicked: false }
  });
  assert.equal(again.ok, true);
  assert.equal(again.alreadyMember, true);
});

test('decideKick: host only, no self/host kick, target must be present', () => {
  const base = {
    actorId: HOST, actorRole: 'host' as const,
    targetId: MEMBER, targetRole: 'member' as const, targetKicked: false
  };
  assert.equal(decideKick(base).ok, true);
  assert.equal(decideKick({ ...base, actorRole: 'member' }).code, 'host_only');
  assert.equal(decideKick({ ...base, actorRole: null }).code, 'not_member');
  assert.equal(decideKick({ ...base, targetId: HOST }).code, 'cannot_kick_self');
  assert.equal(decideKick({ ...base, targetRole: 'host' }).code, 'cannot_kick_host');
  assert.equal(decideKick({ ...base, targetRole: null }).code, 'member_not_found');
  assert.equal(decideKick({ ...base, targetKicked: true }).code, 'member_not_found');
});

test('decideBlock / decideReport: members only, never yourself', () => {
  assert.equal(decideBlock({ actorId: HOST, actorRole: 'member', targetId: MEMBER }).ok, true);
  assert.equal(decideBlock({ actorId: HOST, actorRole: null, targetId: MEMBER }).code, 'not_member');
  assert.equal(decideBlock({ actorId: HOST, actorRole: 'host', targetId: HOST }).code,
    'cannot_block_self');
  assert.equal(decideReport({ actorId: HOST, actorRole: 'member', targetId: null }).ok, true);
  assert.equal(decideReport({ actorId: HOST, actorRole: 'member', targetId: MEMBER }).ok, true);
  assert.equal(decideReport({ actorId: HOST, actorRole: 'member', targetId: HOST }).code,
    'cannot_report_self');
  assert.equal(decideReport({ actorId: HOST, actorRole: null, targetId: null }).code, 'not_member');
});

test('filterVisibleMessages: blocked authors hidden, own messages always show', () => {
  const messages = [
    { id: '1', userId: HOST }, { id: '2', userId: MEMBER }, { id: '3', userId: HOST }
  ];
  const visible = filterVisibleMessages(messages, new Set([MEMBER]), HOST);
  assert.deepEqual(visible.map(m => m.id), ['1', '3']);
  // Even if a stale block row pointed at the viewer, their own posts show.
  const own = filterVisibleMessages(messages, new Set([HOST]), HOST);
  assert.deepEqual(own.map(m => m.id), ['1', '2', '3']);
});

// --- polling cursor ------------------------------------------------------------------

const page = [
  { id: '6c9a3d2f-8b5e-4f7a-8d2b-3c4e5f6a7b8c', createdAt: '2026-12-31T15:02:00.000Z' },
  { id: '7d8f2a1c-4b3e-4a9d-8c6f-1e2b3c4d5e6f', createdAt: '2026-12-31T15:06:00.000Z' },
  { id: '8e9a4c3d-9c6f-4a8b-9e3c-4d5f6a7b8c9d', createdAt: '2026-12-31T15:07:00.000Z' }
];

test('parsePollCursor: none, message id, ISO time, junk is invalid', () => {
  assert.deepEqual(parsePollCursor(undefined), { kind: 'none' });
  assert.deepEqual(parsePollCursor(''), { kind: 'none' });
  assert.deepEqual(parsePollCursor(page[0].id.toUpperCase()),
    { kind: 'id', id: page[0].id });
  assert.deepEqual(parsePollCursor('2026-12-31T15:05:00.000Z'),
    { kind: 'time', atMs: Date.parse('2026-12-31T15:05:00.000Z') });
  assert.equal(parsePollCursor('yesterday').kind, 'invalid');
  assert.equal(parsePollCursor('12345').kind, 'invalid');
});

test('messagesAfter: id cursor, time cursor, unknown id resyncs to full page', () => {
  assert.deepEqual(
    messagesAfter(page, { kind: 'id', id: page[0].id }).map(m => m.id),
    [page[1].id, page[2].id]);
  assert.deepEqual(messagesAfter(page, { kind: 'id', id: page[2].id }), []);
  assert.deepEqual(
    messagesAfter(page, { kind: 'time', atMs: Date.parse('2026-12-31T15:05:00Z') })
      .map(m => m.id),
    [page[1].id, page[2].id]);
  assert.equal(messagesAfter(page, { kind: 'none' }).length, 3);
  assert.equal(messagesAfter(page,
    { kind: 'id', id: '00000000-0000-4000-8000-000000000000' }).length, 3);
});

test('nextCursor: newest message id wins, empty page keeps previous', () => {
  assert.equal(nextCursor(page, null), page[2].id);
  assert.equal(nextCursor([], page[0].id), page[0].id);
  assert.equal(nextCursor([], null), null);
  assert.equal(ROOM_POLL_AFTER_MS, 5000);
});

// --- privacy allowlist shaping ---------------------------------------------------------
// Rows deliberately carry every sensitive field a careless join might
// add; the shaped payload must contain none of them, by key or value.

const SENSITIVE_KEYS = [
  'email', 'password', 'password_hash', 'dose', 'mg', 'method', 'strain',
  'strain_name', 'stash', 'grams', 'journal', 'mood', 'sleep', 'pain',
  'checkin', 'health', 'thc', 'cbd', 'settings', 'token'
];
function assertNoSensitive(payload: unknown, label: string) {
  const json = JSON.stringify(payload);
  for (const key of SENSITIVE_KEYS) {
    assert.equal(new RegExp(`"${key}"\\s*:`, 'i').test(json), false,
      `${label} must not contain ${key}`);
  }
  assert.equal(json.includes('bud@example.com'), false, `${label} leaks email value`);
  assert.equal(json.includes('secret-strain'), false, `${label} leaks strain value`);
}

test('shapeRoom/shapeMember/shapeMessage: allowlist only, sensitive row fields dropped', () => {
  const room = shapeRoom({
    id: '5b8f2c1e-7a4d-4e6f-9c1a-2b3d4e5f6a7b', code: 'K7M2PX',
    title: 'Friday wind-down', host_user_id: HOST, max_members: 12,
    created_at: new Date(NOW), expires_at: new Date(NOW + 6 * 3_600_000),
    email: 'bud@example.com', strain_name: 'secret-strain', mg: 10,
    settings: { customInstructions: 'private' }, password_hash: 'x'
  }, 'host', 2);
  assert.deepEqual(Object.keys(room).sort(), [
    'code', 'createdAt', 'expiresAt', 'hostUserId', 'id', 'maxMembers',
    'memberCount', 'pollAfterMs', 'role', 'title'
  ]);
  assertNoSensitive(room, 'room');

  const member = shapeMember({
    user_id: MEMBER, display_name: 'BudFan', role: 'member',
    joined_at: new Date(NOW), last_seen_at: null, kicked_at: null,
    email: 'bud@example.com', mood: 4, grams: 3.5
  }, HOST);
  assert.deepEqual(Object.keys(member).sort(), [
    'displayName', 'isSelf', 'joinedAt', 'lastSeenAt', 'role', 'userId'
  ]);
  assert.equal(member.isSelf, false);
  assertNoSensitive(member, 'member');

  const message = shapeMessage({
    id: page[1].id, user_id: MEMBER, display_name: 'BudFan',
    body: 'hello room', created_at: new Date(NOW),
    email: 'bud@example.com', dose: { mg: 10 }, strain_name: 'secret-strain'
  }, MEMBER);
  assert.deepEqual(Object.keys(message).sort(), [
    'body', 'createdAt', 'displayName', 'id', 'isSelf', 'userId'
  ]);
  assert.equal(message.isSelf, true);
  assertNoSensitive(message, 'message');
});

// --- request schemas ---------------------------------------------------------------------

test('room request schemas: bounds enforced, unknown keys rejected', () => {
  assert.equal(roomCreateSchema.safeParse({ displayName: 'Kar7oon' }).success, true);
  assert.equal(roomCreateSchema.safeParse(
    { displayName: 'Kar7oon', ttlHours: 25 }).success, false);
  assert.equal(roomCreateSchema.safeParse(
    { displayName: 'Kar7oon', maxMembers: 51 }).success, false);
  assert.equal(roomCreateSchema.safeParse(
    { displayName: 'Kar7oon', email: 'bud@example.com' }).success, false);
  assert.equal(roomJoinSchema.safeParse(
    { code: 'K7M2PX', displayName: 'BudFan' }).success, true);
  assert.equal(roomJoinSchema.safeParse({ code: 'K7M2PX' }).success, false);
  assert.equal(roomMessageCreateSchema.safeParse({ body: 'hi' }).success, true);
  assert.equal(roomMessageCreateSchema.safeParse(
    { body: 'hi', mg: 10 }).success, false);
  assert.equal(roomTargetSchema.safeParse({ userId: MEMBER }).success, true);
  assert.equal(roomTargetSchema.safeParse({ userId: 'not-a-uuid' }).success, false);
  assert.equal(roomReportSchema.safeParse({}).success, true);
  assert.equal(roomReportSchema.safeParse(
    { userId: MEMBER, reason: 'Spam links' }).success, true);
});

// --- contract fixtures ---------------------------------------------------------------------

test('contracts/room-create.json matches create schemas, no sensitive keys', () => {
  const f = fixture('room-create.json');
  assert.equal(roomCreateSchema.safeParse(f.request).success, true);
  assert.equal(roomDetailSchema.safeParse(f.response).success, true);
  assert.equal(f.response.room.role, 'host');
  assert.equal(f.response.nextCursor, null);
  assertNoSensitive(f.response, 'room-create response');
});

test('contracts/room-join.json matches join/list/error schemas', () => {
  const f = fixture('room-join.json');
  assert.equal(roomJoinSchema.safeParse(f.request).success, true);
  assert.equal(normalizeRoomCode(f.request.code), f.response.room.code);
  assert.equal(roomDetailSchema.safeParse(f.response).success, true);
  assert.equal(roomListSchema.safeParse(f.myRooms).success, true);
  for (const err of Object.values(f.errors)) {
    assert.equal(roomErrorSchema.safeParse(err).success, true);
  }
  assert.equal(f.response.members.filter((m: any) => m.isSelf).length, 1);
  assertNoSensitive(f.response, 'room-join response');
  assertNoSensitive(f.myRooms, 'room list');
});

test('contracts/room-message.json matches message/poll/action schemas', () => {
  const f = fixture('room-message.json');
  assert.equal(roomMessageCreateSchema.safeParse(f.request).success, true);
  assert.equal(validateRoomMessage(f.request.body).ok, true);
  assert.equal(roomMessageResponseSchema.safeParse(f.response).success, true);
  assert.equal(roomDetailSchema.safeParse(f.poll).success, true);
  assert.equal(f.poll.nextCursor, f.response.nextCursor);
  assert.equal(roomActionResponseSchema.safeParse(f.actions.leave).success, true);
  assert.equal(roomActionResponseSchema.safeParse(f.actions.close).success, true);
  assert.equal(roomActionResponseSchema.safeParse(f.actions.kick).success, true);
  assert.equal(roomActionResponseSchema.safeParse(f.actions.block).success, true);
  assert.equal(roomReportResponseSchema.safeParse(f.actions.report).success, true);
  assertNoSensitive(f.response, 'room-message response');
  assertNoSensitive(f.poll, 'room poll');
});
