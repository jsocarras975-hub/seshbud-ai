// Shared request/response contracts (2.4.1). Schemas live here — not inline
// in app.ts — so unit tests can validate the golden fixtures in
// ../../contracts/ against the exact parsers the routes use, without
// booting Fastify or a database. app.ts imports these; behavior is the
// same as when they were inline, plus the 2.4.1 additions noted below.
import { z } from 'zod';
import { canonicalTimeZone, isValidTimeZone } from './timezone.js';
import {
  ROOM_DISPLAY_NAME_MAX, ROOM_MAX_MEMBERS_MAX, ROOM_MAX_MEMBERS_MIN,
  ROOM_MESSAGE_MAX, ROOM_POLL_AFTER_MS, ROOM_REPORT_REASON_MAX,
  ROOM_TITLE_MAX, ROOM_TTL_MAX_HOURS, ROOM_TTL_MIN_HOURS
} from './rooms.js';

// Potency / terpene / price fields shared by stash items and strain logs.
// Nullable so clients can clear a value with an explicit null; PATCH
// handlers distinguish "absent" (leave alone) from null (clear).
export const percentField = z.number().min(0).max(100).nullable().optional();
export const priceField = z.number().min(0).max(100000).nullable().optional();
// Terpene array stays strict (strings only, 1-60 chars, max 20, deduped
// lowercase). 2.4.1: explicit null is accepted and means "clear the list"
// (stored as [] — the column is NOT NULL), same as thc/cbd/price clearing.
export const terpenesField = z.array(z.string().trim().min(1).max(60)).max(20)
  .nullable().optional()
  .transform(v => v === undefined ? undefined
    : v === null ? null
    : [...new Set(v.map(t => t.toLowerCase()))]);

/** Validated IANA timezone, stored canonicalized (Etc/UTC -> UTC). */
export const timezoneField = z.string().max(64)
  .refine(isValidTimeZone, { message: 'Timezone must be an IANA name like America/Chicago' })
  .transform(v => canonicalTimeZone(v) as string);

// Per-user settings, stored as one JSONB blob on users.settings. Every
// field is optional so clients PATCH only what changed; the API merges
// into the stored blob (deep-merging contextSources and voice). Unknown
// keys are rejected (.strict) so typos fail loudly instead of being
// silently stored forever. Bounds mirror what the clients can render/use.
const voiceSettingsSchema = z.object({
  autoSend: z.boolean().optional(),
  silenceSec: z.number().int().min(1).max(10).optional(),
  // Alias spellings (2.4.1): web sends silenceSec/autoListen nested,
  // Android sends voiceSilenceSeconds/autoListenAfterTts top-level.
  // Both spellings are accepted in both places and mirrored below so
  // either client reads back the value the other one set.
  silenceSeconds: z.number().int().min(1).max(10).optional(),
  autoListen: z.boolean().optional(),
  autoListenAfterTts: z.boolean().optional()
}).strict();

export const settingsSchema = z.object({
  customInstructions: z.string().max(1000).optional(),
  responseLength: z.enum(['brief','balanced','detailed']).optional(),
  contextSources: z.object({
    stash: z.boolean().optional(),
    journal: z.boolean().optional(),
    sesh: z.boolean().optional(),
    checkins: z.boolean().optional(),
    memories: z.boolean().optional()
  }).strict().optional(),
  // Showcase themes; legacy dark/light still accepted (clients migrate).
  colorMode: z.enum(['dark','oled','light','system','midnight','daylight','lounge','study']).optional(),
  accentMode: z.enum(['followVibe','fixed']).optional(),
  fixedAccent: z.string().max(32).optional(),
  smokeMode: z.enum(['full','subtle','off']).optional(),
  textScale: z.number().min(0.85).max(1.3).optional(),
  voiceName: z.string().max(120).optional(),
  voiceSpeed: z.number().min(0.5).max(2).optional(),
  voicePitch: z.number().min(0.5).max(2).optional(),
  cleanMarkdownTts: z.boolean().optional(),
  handsFree: z.boolean().optional(),
  voice: voiceSettingsSchema.optional(),
  defaultMethod: z.enum(['flower','vape','edible','dab','other']).optional(),
  doseIncrementGrams: z.number().positive().max(1000).optional(),
  doseIncrementMg: z.number().positive().max(10000).optional(),
  autoDeductStash: z.boolean().optional(),
  edibleTimerMinutes: z.number().int().min(5).max(360).optional(),
  checkinPromptHour: z.number().int().min(0).max(23).optional(),
  hydrationReminders: z.boolean().optional(),
  windDownReminders: z.boolean().optional(),
  discreetMode: z.boolean().optional(),
  // Voice keys, top-level spelling (Android). Mirrored with the nested
  // web spelling in the transform below.
  voiceSilenceSeconds: z.number().int().min(1).max(10).optional(),
  voiceAutoSend: z.boolean().optional(),
  autoListenAfterTts: z.boolean().optional(),
  appLockEnabled: z.boolean().optional(),
  checkinReminders: z.boolean().optional(),
  windDownHour: z.number().int().min(0).max(23).optional(),
  weeklyBudget: z.number().min(0).max(10000).optional(),
  seshCardTemplate: z.string().max(32).optional(),
  hideMgOnCard: z.boolean().optional(),
  hideStrainOnCard: z.boolean().optional(),
  budPersona: z.enum(['', 'chillBud', 'hypeBud', 'sageBud']).optional(),
  // 2.3.0/2.4.0 3D depth (2.4.1: accepted server-side so full settings
  // sync no longer needs the safe-subset fallback for these keys).
  depthIntensity: z.enum(['off','subtle','full','ultra']).optional(),
  depthUltraMigrated: z.boolean().optional(),
  // 2.4.1: IANA zone driving check-in day / dosesToday / Sweet Spot
  // buckets / day rollover. Clients send it in the settings payload.
  timezone: timezoneField.optional(),
  // 2.6.0 Wave 3. Bounds mirror the shared client spec. NOTE:
  // groundMeContactPhone is deliberately NOT here — it is local-only
  // on the device and never synced, so the strict schema rejecting it
  // is correct behavior, not a bug.
  autoLockTimeoutMinutes: z.number().int().min(0).max(120).optional(),
  pauseAutoMemory: z.boolean().optional(),
  excludeJournalFromContext: z.boolean().optional(),
  excludeStashFromContext: z.boolean().optional(),
  unitsSystem: z.enum(['metric', 'imperial']).optional(),
  currencyCode: z.string().regex(/^[A-Za-z]{3}$/)
    .transform(v => v.toUpperCase()).optional(),
  dailySoftCapMg: z.number().min(0).max(10000).optional(),
  redoseBufferMinutes: z.number().int().min(0).max(720).optional(),
  shaderBudget: z.enum(['auto', 'performance', 'quality']).optional(),
  groundMeContactName: z.string().trim().max(80).optional()
}).strict().transform(v => {
  // Mirror voice spellings: fill only missing keys, never overwrite an
  // explicitly sent value. An empty settings object stays empty so the
  // PATCH handler can still reject it.
  const voice: Record<string, unknown> = { ...(v.voice ?? {}) };
  const silence = v.voiceSilenceSeconds ?? voice.silenceSec ?? voice.silenceSeconds;
  if (silence !== undefined) {
    voice.silenceSec ??= silence;
    voice.silenceSeconds ??= silence;
  }
  const autoListen = v.autoListenAfterTts ?? voice.autoListen ?? voice.autoListenAfterTts;
  if (autoListen !== undefined) {
    voice.autoListen ??= autoListen;
    voice.autoListenAfterTts ??= autoListen;
  }
  const autoSend = v.voiceAutoSend ?? voice.autoSend;
  if (autoSend !== undefined) voice.autoSend ??= autoSend;
  const out: Record<string, unknown> = { ...v };
  if (Object.keys(voice).length) out.voice = voice;
  if (silence !== undefined) out.voiceSilenceSeconds ??= silence;
  if (autoListen !== undefined) out.autoListenAfterTts ??= autoListen;
  if (autoSend !== undefined) out.voiceAutoSend ??= autoSend;
  return out as typeof v & {
    voice?: z.infer<typeof voiceSettingsSchema>;
  };
});
export type UserSettings = z.infer<typeof settingsSchema>;

export const chatSchema = z.object({
  messages: z.array(z.object({ role: z.enum(['user', 'assistant']), content: z.string().min(1).max(8000) })).min(1).max(20),
  persona: z.enum(['classic', 'comedian', 'chill', 'coach']).default('classic'),
  conversationId: z.string().uuid().optional(),
  imageData: z.string().max(7_000_000).optional(),
  imageMime: z.enum(['image/jpeg','image/png','image/webp']).optional(),
  // 2.4.1 regenerate dedupe: when the client regenerates the last reply
  // it re-sends the same user message; these flags tell persistence to
  // replace the previous assistant turn instead of inserting a duplicate
  // user message. All optional — old clients simply omit them.
  regenerate: z.boolean().optional(),
  replace: z.boolean().optional(),
  dedupeKey: z.string().trim().min(1).max(128).optional()
}).refine(v => !v.imageData || !!v.imageMime, { message: 'Image MIME type is required when an image is attached' })
  .refine(v => v.messages[v.messages.length - 1]?.role === 'user', { message: 'The last message must be from the user' })
  .refine(v => v.messages.reduce((sum, m) => sum + m.content.length, 0) <= 32_000, { message: 'Conversation payload is too large' });
export type ChatRequest = z.infer<typeof chatSchema>;

/** True when this chat turn replaces the previous assistant reply. */
export const isRegenerateRequest = (v: Pick<ChatRequest, 'regenerate' | 'replace' | 'dedupeKey'>): boolean =>
  v.regenerate === true || v.replace === true || v.dedupeKey !== undefined;

export const methodSchema = z.enum(['flower','vape','edible','dab','other']);

export const strainSchema = z.object({
  strain: z.string().trim().min(1).max(120),
  effects: z.string().trim().max(500).default(''),
  rating: z.number().int().min(1).max(5),
  notes: z.string().trim().max(1000).default(''),
  thcPercent: percentField,
  cbdPercent: percentField,
  terpenes: terpenesField,
  pricePerGram: priceField
});
// Explicit partial (no defaults) so an omitted field stays untouched
// instead of being reset to '' by strainSchema's defaults. Explicit null
// clears thc/cbd/terpenes/price.
export const strainPatchSchema = z.object({
  strain: z.string().trim().min(1).max(120).optional(),
  effects: z.string().trim().max(500).optional(),
  rating: z.number().int().min(1).max(5).optional(),
  notes: z.string().trim().max(1000).optional(),
  thcPercent: percentField,
  cbdPercent: percentField,
  terpenes: terpenesField,
  pricePerGram: priceField
}).strict().refine(v => Object.keys(v).length > 0);

export const stashSchema = z.object({
  strainName: z.string().trim().min(1).max(120),
  grams: z.number().min(0).max(100000).default(0),
  type: methodSchema.default('flower'),
  notes: z.string().trim().max(1000).default(''),
  thcPercent: percentField,
  cbdPercent: percentField,
  terpenes: terpenesField,
  pricePerGram: priceField
});
// Explicit partial (no defaults) so omitted fields stay untouched; the
// nullable potency/terpene/price fields clear with an explicit null.
export const stashPatchSchema = z.object({
  strainName: z.string().trim().min(1).max(120).optional(),
  grams: z.number().min(0).max(100000).optional(),
  type: methodSchema.optional(),
  notes: z.string().trim().max(1000).optional(),
  thcPercent: percentField,
  cbdPercent: percentField,
  terpenes: terpenesField,
  pricePerGram: priceField
}).strict().refine(v => Object.keys(v).length > 0);

// Natural-language action execute payloads, re-validated server-side.
export const actionPayloadSchemas = {
  log_dose: z.object({
    sessionId: z.string().uuid().optional(),
    method: methodSchema.default('flower'),
    amountLabel: z.string().trim().max(60).default(''),
    mg: z.number().positive().max(10000).optional(),
    strainName: z.string().trim().max(120).default(''),
    timerMinutes: z.number().int().min(5).max(240).optional(),
    // 2.7.0: retry-safe dose logging (see doseCreateSchema below).
    idempotencyKey: z.string().uuid().optional()
  }),
  start_sesh: z.object({
    method: methodSchema.default('flower'),
    strainName: z.string().trim().max(120).default(''),
    notes: z.string().trim().max(1000).default('')
  }),
  end_sesh: z.object({ sessionId: z.string().uuid().optional() }),
  adjust_stash: z.object({
    stashItemId: z.string().uuid().optional(),
    strainName: z.string().trim().max(120).default(''),
    deltaGrams: z.number().min(-100000).max(100000).refine(v => v !== 0)
  }).refine(v => Boolean(v.stashItemId || v.strainName),
    { message: 'Name the stash item to adjust' }),
  checkin: z.object({
    mood: z.number().int().min(1).max(5),
    sleep: z.number().int().min(1).max(5).optional(),
    pain: z.number().int().min(1).max(5).optional(),
    note: z.string().trim().max(500).default('')
  }),
  add_journal: z.object({
    strain: z.string().trim().min(1).max(120),
    rating: z.number().int().min(1).max(5).default(3),
    effects: z.string().trim().max(500).default(''),
    notes: z.string().trim().max(1000).default(''),
    thcPercent: percentField,
    cbdPercent: percentField,
    terpenes: terpenesField,
    pricePerGram: priceField
  }),
  add_memory: z.object({
    content: z.string().trim().min(1).max(2000),
    category: z.enum(['preference','profile','goal','other']).default('preference')
  })
} as const;
export type ActionTypeName = keyof typeof actionPayloadSchemas;

// Response envelopes pinned by contracts/ golden fixtures. Non-strict so
// additive fields never break older clients parsing the same shape.
export const labelExtractionSchema = z.object({
  strain: z.string().nullable(),
  thcPercent: z.number().nullable(),
  cbdPercent: z.number().nullable(),
  terpenes: z.array(z.string()),
  weightGrams: z.number().nullable(),
  confidence: z.number().nullable()
});
export const scannerEnvelopeSchema = z.object({
  extraction: labelExtractionSchema,
  manualEntry: z.boolean()
});

export const galleryUsageSchema = z.object({
  count: z.number().int().nonnegative(),
  bytes: z.number().int().nonnegative(),
  maxCount: z.number().int().positive(),
  maxBytes: z.number().int().positive()
});

// 2.5.0: each image carries signed thumb/full binary URLs (5-min HMAC
// tokens, usable from <img> without an Authorization header) and the
// list carries quota usage. hasThumb=false means /thumb serves the full
// binary (legacy images uploaded before thumbnails existed).
export const galleryListSchema = z.object({
  images: z.array(z.object({
    id: z.string().uuid(),
    file_name: z.string(),
    mime_type: z.enum(['image/jpeg','image/png','image/webp']),
    byte_size: z.number().int().nonnegative(),
    created_at: z.string(),
    favorite: z.boolean(),
    tags: z.array(z.string()),
    hasThumb: z.boolean(),
    thumbUrl: z.string(),
    fullUrl: z.string()
  })),
  usage: galleryUsageSchema
});

// 2.5.0: POST /v1/gallery over quota -> 413 with this shape.
export const galleryQuotaErrorSchema = z.object({
  error: z.string(),
  code: z.literal('gallery_quota_exceeded'),
  usage: galleryUsageSchema
});

// 2.5.0 password reset shapes. Request always answers generically (no
// account enumeration); unavailable means no mailer is configured.
export const passwordResetRequestOkSchema = z.object({
  ok: z.literal(true),
  message: z.string()
});
export const passwordResetUnavailableSchema = z.object({
  error: z.string(),
  code: z.literal('reset_unavailable')
});
export const passwordResetConfirmOkSchema = z.object({
  token: z.string().min(1),
  user: z.object({ id: z.string().uuid(), email: z.string().email() })
});

export const proposedActionSchema = z.object({
  id: z.string().uuid(),
  type: z.enum(['log_dose','start_sesh','end_sesh','adjust_stash','checkin','add_journal','add_memory']),
  label: z.string().min(1),
  payload: z.record(z.string(), z.unknown()),
  requiresConfirmation: z.literal(true)
});

// --- 2.6.0 Wave 3: chat context gating ------------------------------------
// One pure helper decides which context sources a chat turn may read and
// whether auto-memory extraction may run, so app.ts and the unit tests
// share the exact logic. Either switch disabling a source wins: the
// 1.9.0 contextSources toggles and the 2.6.0 exclude* keys are ORed.
// pauseAutoMemory stops NEW extraction only; already-saved memories are
// still injected unless contextSources.memories is off. The legacy
// users.auto_memory column remains a master switch for extraction.
export interface ContextGates {
  useMemories: boolean;
  useJournal: boolean;
  useStash: boolean;
  useSesh: boolean;
  useCheckins: boolean;
  extractMemories: boolean;
}
export function resolveContextGates(
  settings: UserSettings | null | undefined,
  autoMemoryColumn: boolean
): ContextGates {
  const s: UserSettings = settings ?? {};
  const sources = s.contextSources ?? {};
  return {
    useMemories: sources.memories !== false,
    useJournal: sources.journal !== false && s.excludeJournalFromContext !== true,
    useStash: sources.stash !== false && s.excludeStashFromContext !== true,
    useSesh: sources.sesh !== false,
    useCheckins: sources.checkins !== false,
    extractMemories: autoMemoryColumn !== false && s.pauseAutoMemory !== true
  };
}

// --- 2.6.0 Wave 3: cure log -------------------------------------------------
// stashItemId is plain text (not a FK): clients may log cure entries for
// a stash item that only exists locally so far. Ownership is enforced by
// user_id on every query in app.ts.
export const cureCreateSchema = z.object({
  stashItemId: z.string().trim().min(1).max(128),
  humidityPercent: z.number().min(0).max(100).nullable().optional(),
  note: z.string().trim().max(1000).default(''),
  burped: z.boolean().default(false)
}).strict();
export type CureCreate = z.infer<typeof cureCreateSchema>;

export const cureEntrySchema = z.object({
  id: z.string().uuid(),
  stashItemId: z.string().min(1),
  humidityPercent: z.number().nullable(),
  note: z.string(),
  burped: z.boolean(),
  createdAt: z.string()
});
export const cureListSchema = z.object({ entries: z.array(cureEntrySchema) });

// --- 2.6.0 Wave 3: COA fetch -------------------------------------------------
// Response envelope for POST /v1/coa/fetch. manualEntry:true (with a
// plain message and an all-null extraction) is the failure shape — the
// route never leaks a 500 for an unreachable or unreadable COA page.
export const coaExtractionSchema = z.object({
  strain: z.string().nullable(),
  thcPercent: z.number().nullable(),
  cbdPercent: z.number().nullable(),
  terpenes: z.array(z.string()),
  batch: z.string().nullable(),
  labName: z.string().nullable(),
  testDate: z.string().nullable(),
  confidence: z.number().nullable()
});
export type CoaExtraction = z.infer<typeof coaExtractionSchema>;
export const coaResponseSchema = z.object({
  extraction: coaExtractionSchema,
  sourceUrl: z.string(),
  manualEntry: z.boolean(),
  message: z.string().optional(),
  // 2.9.0 Stage C additive fields: what was actually read and how.
  // sourceKind 'pdf' with code 'coa_pdf_no_text' is the scanned /
  // image-only PDF shape (manualEntry:true, extractedText:'').
  // Old clients ignore all three.
  extractedText: z.string().optional(),
  sourceKind: z.enum(['pdf', 'html', 'text']).optional(),
  code: z.string().optional()
});

// --- 2.7.0 Stage A: idempotent doses, passkeys, session manager ------------
// Dose creation is retry-safe when the client sends a UUID
// idempotencyKey (body) and/or Idempotency-Key header: the first
// request creates the dose (201, deduped:false); a retry with the same
// key for the same user returns the original dose (200, deduped:true)
// and applies no side effects again. No key = legacy behavior exactly.
export const idempotencyKeySchema = z.string().uuid();

export const doseCreateSchema = z.object({
  sessionId: z.string().uuid().optional(),
  method: methodSchema.default('flower'),
  amountLabel: z.string().trim().max(60).default(''),
  mg: z.number().positive().max(10000).optional(),
  strainName: z.string().trim().max(120).default(''),
  idempotencyKey: idempotencyKeySchema.optional()
});
export type DoseCreate = z.infer<typeof doseCreateSchema>;

/**
 * Merge body + header idempotency keys. Both present must agree —
 * silently picking one could dedupe against the wrong dose.
 */
export function resolveIdempotencyKey(
  bodyKey: string | undefined,
  headerKey: string | string[] | undefined
): { ok: true; key: string | null } | { ok: false; error: string } {
  const header = Array.isArray(headerKey) ? headerKey[0] : headerKey;
  const trimmed = typeof header === 'string' ? header.trim() : undefined;
  if (trimmed !== undefined && trimmed !== '' &&
      !idempotencyKeySchema.safeParse(trimmed).success) {
    return { ok: false, error: 'Idempotency-Key header must be a UUID' };
  }
  const fromHeader = trimmed ? trimmed.toLowerCase() : undefined;
  const fromBody = bodyKey?.toLowerCase();
  if (fromHeader && fromBody && fromHeader !== fromBody) {
    return { ok: false, error: 'Idempotency key in body and header do not match' };
  }
  return { ok: true, key: fromBody ?? fromHeader ?? null };
}

/** Pure dedupe decision shared by app.ts and the unit tests. */
export function doseInsertOutcome(insertedRow: unknown, existingRow: unknown):
  { dose: unknown; deduped: boolean; status: 200 | 201 } | null {
  if (insertedRow) return { dose: insertedRow, deduped: false, status: 201 };
  if (existingRow) return { dose: existingRow, deduped: true, status: 200 };
  return null;
}

export const doseObjectSchema = z.object({
  id: z.string().uuid(),
  session_id: z.string().uuid().nullable(),
  method: methodSchema,
  amount_label: z.string(),
  mg: z.number().nullable(),
  strain_name: z.string(),
  logged_at: z.string(),
  onset_feeling_at: z.string().nullable(),
  onset_peak_at: z.string().nullable()
});
export const doseCreateResponseSchema = z.object({
  dose: doseObjectSchema,
  deduped: z.boolean()
});

// Passkey options envelopes. Binary fields (challenge, user.id,
// credential ids) are base64url strings; clients convert to
// ArrayBuffers before calling navigator.credentials / Credential
// Manager. `publicKey` mirrors the WebAuthn options object shape.
const b64urlString = z.string().regex(/^[A-Za-z0-9_-]+$/);
export const passkeyRegisterOptionsSchema = z.object({
  publicKey: z.object({
    challenge: b64urlString,
    rp: z.object({ id: z.string().min(1), name: z.string().min(1) }),
    user: z.object({ id: b64urlString, name: z.string(), displayName: z.string() }),
    pubKeyCredParams: z.array(z.object({
      type: z.literal('public-key'), alg: z.number().int()
    })).min(1),
    timeout: z.number().int().positive(),
    attestation: z.literal('none'),
    authenticatorSelection: z.object({
      residentKey: z.enum(['discouraged', 'preferred', 'required']),
      userVerification: z.enum(['discouraged', 'preferred', 'required'])
    }),
    excludeCredentials: z.array(z.object({
      type: z.literal('public-key'), id: b64urlString,
      transports: z.array(z.string()).optional()
    }))
  })
});
export const passkeyAuthOptionsSchema = z.object({
  publicKey: z.object({
    challenge: b64urlString,
    rpId: z.string().min(1),
    timeout: z.number().int().positive(),
    userVerification: z.enum(['discouraged', 'preferred', 'required']),
    allowCredentials: z.array(z.object({
      type: z.literal('public-key'), id: b64urlString,
      transports: z.array(z.string()).optional()
    }))
  })
});
export const passkeysUnavailableSchema = z.object({
  error: z.string(),
  code: z.literal('passkeys_unavailable')
});
export const passkeyCredentialSchema = z.object({
  id: z.string().uuid(),
  credentialId: b64urlString,
  name: z.string(),
  transports: z.array(z.string()),
  createdAt: z.string(),
  lastUsedAt: z.string().nullable()
});
export const passkeyListSchema = z.object({
  passkeys: z.array(passkeyCredentialSchema)
});

// Session manager. Auth is a stateless JWT, so there is no per-device
// session table to list: the honest shape is one "current" entry for
// the caller's token generation plus the tokenVersion that revoking
// other sessions bumps. `kind` says so out loud for clients.
export const sessionListSchema = z.object({
  sessions: z.array(z.object({
    id: z.string(),
    kind: z.literal('token-generation'),
    current: z.literal(true),
    tokenVersion: z.number().int().nonnegative(),
    userId: z.string().uuid(),
    email: z.string().email(),
    issuedAt: z.string().nullable(),
    expiresAt: z.string().nullable()
  })),
  tokenVersion: z.number().int().nonnegative(),
  note: z.string()
});
export const revokeOthersResponseSchema = z.object({
  token: z.string().min(1),
  user: z.object({ id: z.string().uuid(), email: z.string().email() }),
  message: z.string()
});

// --- 2.8.0 Stage B: ephemeral sesh rooms ------------------------------------
// Rooms carry ONLY what a member explicitly posts (chosen display name
// + message text). Response schemas are the privacy allowlist in zod
// form: there is deliberately no email/dose/health/journal/stash field
// anywhere below, and the golden fixtures pin that. Pure validation /
// shaping logic lives in rooms.ts; bounds are imported from there so
// schema, logic, and schema.sql CHECKs cannot drift apart.

export const roomCreateSchema = z.object({
  title: z.string().max(ROOM_TITLE_MAX + 40).optional(),
  displayName: z.string().trim().min(1).max(ROOM_DISPLAY_NAME_MAX + 32),
  ttlHours: z.number().int().min(ROOM_TTL_MIN_HOURS).max(ROOM_TTL_MAX_HOURS).optional(),
  maxMembers: z.number().int().min(ROOM_MAX_MEMBERS_MIN).max(ROOM_MAX_MEMBERS_MAX).optional()
}).strict();
export type RoomCreate = z.infer<typeof roomCreateSchema>;

export const roomJoinSchema = z.object({
  // Loose bound here; normalizeRoomCode in rooms.ts canonicalizes
  // case/spaces/hyphens and rejects lookalike characters plainly.
  code: z.string().trim().min(1).max(24),
  displayName: z.string().trim().min(1).max(ROOM_DISPLAY_NAME_MAX + 32)
}).strict();
export type RoomJoin = z.infer<typeof roomJoinSchema>;

export const roomMessageCreateSchema = z.object({
  // Generous transport bound; validateRoomMessage enforces the real
  // 500-char cap with a plain, specific error.
  body: z.string().max(5000)
}).strict();
export type RoomMessageCreate = z.infer<typeof roomMessageCreateSchema>;

export const roomTargetSchema = z.object({
  userId: z.string().uuid()
}).strict();

export const roomReportSchema = z.object({
  userId: z.string().uuid().nullable().optional(),
  reason: z.string().max(ROOM_REPORT_REASON_MAX + 500).optional()
}).strict();

export const roomSummarySchema = z.object({
  id: z.string().uuid(),
  code: z.string().length(6),
  title: z.string().min(1).max(ROOM_TITLE_MAX),
  hostUserId: z.string().uuid(),
  role: z.enum(['host', 'member']),
  maxMembers: z.number().int().min(ROOM_MAX_MEMBERS_MIN).max(ROOM_MAX_MEMBERS_MAX),
  memberCount: z.number().int().nonnegative(),
  createdAt: z.string(),
  expiresAt: z.string(),
  pollAfterMs: z.literal(ROOM_POLL_AFTER_MS)
});
export const roomMemberSchema = z.object({
  userId: z.string().uuid(),
  displayName: z.string().min(1).max(ROOM_DISPLAY_NAME_MAX),
  role: z.enum(['host', 'member']),
  joinedAt: z.string(),
  lastSeenAt: z.string().nullable(),
  isSelf: z.boolean()
});
export const roomMessageSchema = z.object({
  id: z.string().uuid(),
  userId: z.string().uuid(),
  displayName: z.string().min(1).max(ROOM_DISPLAY_NAME_MAX),
  body: z.string().min(1).max(ROOM_MESSAGE_MAX),
  createdAt: z.string(),
  isSelf: z.boolean()
});
/** Create / join / poll-detail response. nextCursor feeds ?since=. */
export const roomDetailSchema = z.object({
  room: roomSummarySchema,
  members: z.array(roomMemberSchema),
  messages: z.array(roomMessageSchema),
  nextCursor: z.string().uuid().nullable(),
  pollAfterMs: z.literal(ROOM_POLL_AFTER_MS)
});
export const roomListSchema = z.object({
  rooms: z.array(roomSummarySchema),
  pollAfterMs: z.literal(ROOM_POLL_AFTER_MS)
});
export const roomMessageResponseSchema = z.object({
  message: roomMessageSchema,
  nextCursor: z.string().uuid(),
  pollAfterMs: z.literal(ROOM_POLL_AFTER_MS)
});
/** Leave / close / kick / block acknowledgement. */
export const roomActionResponseSchema = z.object({
  ok: z.literal(true),
  message: z.string(),
  userId: z.string().uuid().optional(),
  closed: z.boolean().optional()
});
export const roomReportResponseSchema = z.object({
  ok: z.literal(true),
  message: z.string(),
  report: z.object({
    id: z.string().uuid(),
    roomId: z.string().uuid(),
    reportedUserId: z.string().uuid().nullable(),
    reason: z.string().max(ROOM_REPORT_REASON_MAX),
    createdAt: z.string()
  })
});
export const roomErrorSchema = z.object({
  error: z.string(),
  code: z.string()
});

// --- 2.9.0 Stage C: email verification, COA PDF, menu ranking ---------------
// Email verification is additive and never a lockout: unverified
// accounts keep full access; emailVerified is a status flag in /me
// and session payloads. Request requires auth (the account's own
// email is the destination — no enumeration surface); confirm takes
// only the emailed token. Pure token/throttle logic lives in
// emailVerification.ts; PDF extraction in pdfText.ts; fingerprint /
// menu scoring in fingerprint.ts. Fixtures: contracts/
// email-verification.json, coa-pdf.json, menu-ranking.json.
export const emailVerificationRequestOkSchema = z.object({
  ok: z.literal(true),
  emailVerified: z.boolean(),
  message: z.string()
});
export const emailVerificationUnavailableSchema = z.object({
  error: z.string(),
  code: z.literal('verification_unavailable')
});
export const emailVerificationThrottledSchema = z.object({
  error: z.string(),
  code: z.literal('verification_throttled'),
  retryAfterSeconds: z.number().int().positive()
});
export const emailVerificationConfirmSchema = z.object({
  token: z.string().min(20).max(200)
}).strict();
export const emailVerificationConfirmOkSchema = z.object({
  ok: z.literal(true),
  emailVerified: z.literal(true),
  message: z.string()
});
export const emailVerificationConfirmInvalidSchema = z.object({
  error: z.string(),
  code: z.literal('verification_invalid')
});
export const emailVerificationStatusSchema = z.object({
  emailVerified: z.boolean(),
  emailVerifiedAt: z.string().nullable(),
  verificationAvailable: z.boolean()
});
/** Session user payload with the additive verified flag. */
export const sessionUserSchema = z.object({
  id: z.string().uuid(),
  email: z.string().email(),
  emailVerified: z.boolean()
});

// COA PDF shapes (2.9.0): same envelope as coaResponseSchema, pinned
// separately in contracts/coa-pdf.json so the PDF success and the
// scanned/no-text manual-entry shapes cannot drift.
export const coaPdfOkSchema = coaResponseSchema.extend({
  manualEntry: z.literal(false),
  sourceKind: z.literal('pdf'),
  extractedText: z.string().min(1)
});
export const coaPdfNoTextSchema = coaResponseSchema.extend({
  manualEntry: z.literal(true),
  sourceKind: z.literal('pdf'),
  extractedText: z.literal(''),
  code: z.literal('coa_pdf_no_text'),
  message: z.string().min(1)
});

// Terpene fingerprint + menu ranking (2.9.0). Clients compute locally;
// this schema + fixture pin the shared semantics (score/explain/label
// fields, null = unknown, anecdotal sample-size label, no effect or
// medical claims in explain strings).
const terpeneWeightSchema = z.object({
  name: z.string().min(1),
  weight: z.number().min(-1).max(1)
});
export const fingerprintSchema = z.object({
  weights: z.record(z.string(), z.number().min(-1).max(1)),
  sampleSize: z.number().int().nonnegative(),
  totalRated: z.number().int().nonnegative(),
  confidence: z.enum(['none', 'low', 'moderate', 'higher']),
  label: z.string().min(1),
  topTerpenes: z.array(terpeneWeightSchema).max(5),
  avoidTerpenes: z.array(terpeneWeightSchema).max(5)
});
export const rankedMenuItemSchema = z.object({
  id: z.string().nullable(),
  name: z.string().min(1),
  score: z.number().min(0).max(100).nullable(),
  matchScore: z.number().min(0).max(100).nullable(),
  valueScore: z.number().min(0).max(100).nullable(),
  similarity: z.number().min(-1).max(1).nullable(),
  pricePerGram: z.number().positive().nullable(),
  matchedTerpenes: z.array(z.string()),
  cautionTerpenes: z.array(z.string()),
  explain: z.array(z.string().min(1)).min(1),
  label: z.string().min(1)
});
export const menuRankingSchema = z.object({
  fingerprint: fingerprintSchema,
  items: z.array(rankedMenuItemSchema)
});
