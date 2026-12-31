// Chat-turn persistence planning + stream finalization (2.4.1), kept pure
// so ordering and regenerate dedupe are unit-testable without a database
// or a live model. app.ts supplies the real persist/extract functions.

export interface StoredTurn { role: string; content: string }

/**
 * Regenerate: stored history (newest first) already ends with the same
 * user message the client just re-sent, usually followed by the assistant
 * reply being replaced. Drop that trailing pair so the model sees the
 * user message once and never sees the reply it is replacing. History
 * that does not end with a matching user message is returned untouched —
 * a regenerate flag on a fresh message must not eat real history.
 */
export function trimRegeneratedHistory<T extends StoredTurn>(
  historyNewestFirst: T[],
  latestUserContent: string
): T[] {
  const [newest, second] = historyNewestFirst;
  if (newest?.role === 'assistant' && second?.role === 'user'
      && second.content === latestUserContent) {
    return historyNewestFirst.slice(2);
  }
  if (newest?.role === 'user' && newest.content === latestUserContent) {
    return historyNewestFirst.slice(1);
  }
  return historyNewestFirst;
}

export interface PersistPlan {
  /** Insert the user message (false = deduped regenerate). */
  insertUser: boolean;
  /** Delete this stored assistant message before inserting the new one. */
  replaceAssistantId: string | null;
}

/**
 * Decide how to persist a turn given the conversation's latest stored
 * messages (newest first, with ids). Only a regenerate request whose
 * user content matches the latest stored user message dedupes; anything
 * else inserts both messages exactly as before 2.4.1.
 */
export function planPersist(
  latestNewestFirst: Array<StoredTurn & { id: string }>,
  userContent: string,
  regenerate: boolean
): PersistPlan {
  if (!regenerate) return { insertUser: true, replaceAssistantId: null };
  const [newest, second] = latestNewestFirst;
  if (newest?.role === 'assistant' && second?.role === 'user'
      && second.content === userContent) {
    return { insertUser: false, replaceAssistantId: newest.id };
  }
  if (newest?.role === 'user' && newest.content === userContent) {
    return { insertUser: false, replaceAssistantId: null };
  }
  return { insertUser: true, replaceAssistantId: null };
}

export interface StreamFinalizeDeps {
  persist: () => Promise<{ dedupedUser?: boolean } | void>;
  /** Auto-memory extraction; may be slow. Runs AFTER done is sent. */
  extract: (() => Promise<string[]>) | null;
  send: (payload: Record<string, unknown>) => void;
  actions: unknown;
  logError: (error: unknown, message: string) => void;
  /** Register background work so serverless hosts can drain it after the
   *  response finishes instead of freezing it mid-extraction. */
  trackBackground?: (task: Promise<unknown>) => void;
}

/**
 * Finalize a streamed reply (2.4.1): persist first (the turn must be
 * durable before the client is told it is done), then emit `done`
 * immediately — auto-memory extraction continues in the background and
 * its failures are logged, never silently swallowed and never allowed
 * to delay or fail the reply. `learned` stays in the done payload for
 * backward compatibility; it is empty here because extraction has not
 * run yet, and `memoryExtraction: 'pending'` says so honestly.
 */
export async function finalizeStreamedTurn(deps: StreamFinalizeDeps): Promise<void> {
  let dedupedUser = false;
  let persistFailed = false;
  try {
    const result = await deps.persist();
    dedupedUser = Boolean(result && result.dedupedUser);
  } catch (error) {
    persistFailed = true;
    deps.logError(error, 'Failed to persist streamed chat turn');
  }
  deps.send({
    done: true,
    learned: [],
    actions: deps.actions,
    ...(deps.extract ? { memoryExtraction: 'pending' } : {}),
    ...(dedupedUser ? { dedupedUser: true } : {}),
    ...(persistFailed ? { persistFailed: true } : {})
  });
  if (deps.extract) {
    // Learned facts land in the DB and surface via memories/context on
    // later turns; no client is listening for them on this stream.
    const task = deps.extract()
      .catch(error => deps.logError(error, 'Auto-memory extraction failed after streamed reply'));
    deps.trackBackground?.(task);
  }
}
