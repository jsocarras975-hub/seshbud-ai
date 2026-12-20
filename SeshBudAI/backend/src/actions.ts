// Natural-language action proposals (2.0.0).
//
// Deterministic, dependency-free parser: it ONLY proposes actions. Nothing
// here touches the database or executes anything — the client shows the
// proposal and the user confirms, then POST /v1/actions/execute re-validates
// and performs it. Keeping the parser pure makes it unit-testable and means
// a misparse can never mutate data on its own.
import { randomUUID } from 'node:crypto';

export type ActionType =
  | 'log_dose' | 'start_sesh' | 'end_sesh' | 'adjust_stash'
  | 'checkin' | 'add_journal' | 'add_memory';

export interface ProposedAction {
  id: string;
  type: ActionType;
  label: string;
  payload: Record<string, unknown>;
  requiresConfirmation: true;
}

const METHODS = ['flower', 'vape', 'edible', 'dab', 'other'] as const;
type Method = (typeof METHODS)[number];

const MOOD_WORDS: Record<string, number> = {
  awful: 1, terrible: 1, bad: 2, low: 2, meh: 2, okay: 3, ok: 3, fine: 3,
  decent: 3, good: 4, great: 5, amazing: 5, excellent: 5, fantastic: 5
};

function cleanName(raw: string | undefined): string {
  if (!raw) return '';
  return raw
    .replace(/\b(to|from|in|into|on|for|with|please|thanks|thank you)\b.*$/i, '')
    .replace(/[.!?,;:]+$/g, '')
    .replace(/\s+/g, ' ')
    .trim()
    .slice(0, 120);
}

function titleCaseName(raw: string): string {
  // Keep the user's casing if they used any capitals; otherwise title-case
  // so "blue dream" reads as a strain name in labels.
  if (/[A-Z]/.test(raw)) return raw;
  return raw.replace(/\b\w/g, c => c.toUpperCase());
}

function methodFrom(text: string): Method {
  if (/\b(edible|gummy|gummies|brownie|cookie|chocolate|tincture|capsule)\b/.test(text)) return 'edible';
  if (/\b(vape|vaped|vaping|cart|cartridge|pen)\b/.test(text)) return 'vape';
  if (/\b(dab|dabbed|wax|shatter|rosin|concentrate)\b/.test(text)) return 'dab';
  return 'flower';
}

function propose(type: ActionType, label: string, payload: Record<string, unknown>): ProposedAction {
  return { id: randomUUID(), type, label, payload, requiresConfirmation: true };
}

/** Parse one clause; returns at most one action (first matching intent). */
function parseClause(rawClause: string): ProposedAction | null {
  const clause = rawClause.trim();
  if (!clause) return null;
  const text = clause.toLowerCase();

  // Safety rails: questions and negations never become proposals.
  if (/\?$/.test(clause)) return null;
  if (/^(should|can|could|would|what|when|where|why|how|is|are|do|does|did)\b/.test(text)) return null;
  if (/\b(don'?t|do not|didn'?t|did not|haven'?t|won'?t|never|stop logging|no need to)\b/.test(text)) return null;

  // --- remember / add_memory -------------------------------------------
  const memory = clause.match(/^(?:please\s+)?remember(?:\s+that)?\s+(.+)$/i)
    ?? clause.match(/^(?:please\s+)?(?:save|note)\s+(?:a\s+)?memory[:\s]+(.+)$/i);
  if (memory) {
    const content = memory[1].replace(/[.!]+$/, '').trim().slice(0, 2000);
    if (content.length >= 3) {
      return propose('add_memory', `Remember: “${content.slice(0, 80)}”`,
        { content, category: 'preference' });
    }
    return null;
  }

  // --- end sesh ---------------------------------------------------------
  if (/\b(end|finish|stop|close)\b[^.]*\b(sesh|session)\b/.test(text)
      || /^(?:i'?m\s+)?(?:done|finished)\s+(?:with\s+)?(?:my\s+)?(?:sesh|session)\b/.test(text)) {
    return propose('end_sesh', 'End your current sesh', {});
  }

  // --- start sesh -------------------------------------------------------
  if (/\b(start|begin|kick off)\b[^.]*\b(sesh|session)\b/.test(text)) {
    const strain = cleanName(clause.match(/\bwith\s+(.+)$/i)?.[1]);
    const method = methodFrom(text);
    return propose('start_sesh',
      `Start a ${method} sesh${strain ? ` with ${titleCaseName(strain)}` : ''}`,
      { method, strainName: strain ? titleCaseName(strain) : '' });
  }

  // --- adjust stash -----------------------------------------------------
  const stashMatch = clause.match(
    /\b(add|added|put|subtract|remove|removed|deduct|take|took|use|used)\b\s+(\d+(?:\.\d+)?)\s*(?:g|grams?)\b(?:\s+of\s+(.+?))?(?:\s+(?:to|from)\s+(?:(.+?)\s+)?(?:my\s+)?stash)?\s*$/i);
  const mentionsStash = /\bstash\b/.test(text);
  if (stashMatch && (mentionsStash || /^(add|subtract|remove|deduct)\b/.test(text))) {
    const verb = stashMatch[1].toLowerCase();
    const amount = Number(stashMatch[2]);
    if (Number.isFinite(amount) && amount > 0 && amount <= 100000) {
      const negative = ['subtract', 'remove', 'removed', 'deduct', 'take', 'took', 'use', 'used'].includes(verb);
      const rawStrain = (stashMatch[3] ?? stashMatch[4])?.replace(/\s+(?:to|from)\s+(?:my\s+)?stash.*$/i, '');
      const strain = cleanName(rawStrain).replace(/^(?:my|the|your)$/i, '').trim();
      if (!strain) return null; // executor requires strainName or stashItemId
      const deltaGrams = negative ? -amount : amount;
      return propose('adjust_stash',
        `${negative ? 'Subtract' : 'Add'} ${amount}g ${negative ? 'from' : 'to'} ${titleCaseName(strain)}`,
        { deltaGrams, strainName: titleCaseName(strain) });
    }
  }

  // --- check-in ---------------------------------------------------------
  const moodNumber = text.match(/\bmood(?:\s+is|\s*:)?\s*([1-5])\b/)
    ?? text.match(/\bcheck(?:\s|-)?in\b[^.]*\b([1-5])\s*(?:\/\s*5)?\b/);
  const moodWord = text.match(/\b(?:feeling|feel|mood is)\s+(awful|terrible|bad|low|meh|okay|ok|fine|decent|good|great|amazing|excellent|fantastic)\b/);
  if (/\bcheck(?:\s|-)?in\b/.test(text) || moodNumber || moodWord) {
    const mood = moodNumber ? Number(moodNumber[1]) : moodWord ? MOOD_WORDS[moodWord[1]] : null;
    if (mood) {
      const sleep = text.match(/\bsleep(?:\s+was|\s+is|\s*:)?\s*([1-5])\b/);
      const pain = text.match(/\bpain(?:\s+was|\s+is|\s*:)?\s*([1-5])\b/);
      const payload: Record<string, unknown> = { mood };
      if (sleep) payload.sleep = Number(sleep[1]);
      if (pain) payload.pain = Number(pain[1]);
      return propose('checkin', `Check in with mood ${mood}/5`, payload);
    }
  }

  // --- journal ----------------------------------------------------------
  const journal = clause.match(/^(?:please\s+)?(?:add\s+to\s+(?:my\s+)?journal|journal|log\s+strain)[:\s]+(.+)$/i);
  if (journal) {
    const body = journal[1].trim();
    const ratingMatch = body.match(/\b([1-5])\s*(?:stars?|\/\s*5)\b/i);
    const rating = ratingMatch ? Number(ratingMatch[1]) : 3;
    // Strain is the text before the first comma / dash / "was|made|felt|gave".
    const sepMatch = body.match(/\s*(?:,|—|–|-|\bwas\b|\bmade\b|\bfelt\b|\bgave\b)\s*/i);
    const rawStrain = sepMatch && sepMatch.index !== undefined ? body.slice(0, sepMatch.index) : body;
    const rawRest = sepMatch && sepMatch.index !== undefined
      ? body.slice(sepMatch.index + sepMatch[0].length)
      : '';
    const strainPart = cleanName(rawStrain);
    const rest = rawRest.replace(/^[\s,—–-]+/, '')
      .replace(/\b[1-5]\s*(?:stars?|\/\s*5)\b/i, '').trim();
    if (strainPart) {
      return propose('add_journal',
        `Add ${titleCaseName(strainPart)} to your strain journal (${rating}/5)`,
        { strain: titleCaseName(strainPart), rating, effects: rest.slice(0, 500), notes: '' });
    }
    return null;
  }

  // --- log dose (incl. edible + timer) ----------------------------------
  const doseVerb = /\b(log|took|take|ate|eat|smoked|smoke|vaped|dabbed|had|dose|dosed)\b/.test(text);
  const mgMatch = text.match(/\b(\d+(?:\.\d+)?)\s*mg\b/);
  const gramMatch = text.match(/\b(\d+(?:\.\d+)?)\s*(?:g|grams?)\b/);
  if (doseVerb && (mgMatch || gramMatch || /\b(edible|gummy|bowl|joint|blunt|hit|dab)\b/.test(text))) {
    const parsedMg = mgMatch ? Number(mgMatch[1]) : null;
    if (parsedMg !== null && !(Number.isFinite(parsedMg) && parsedMg > 0 && parsedMg <= 10000)) {
      return null;
    }
    const method = methodFrom(text);
    const timerMatch = text.match(/\btimer\s+(?:for\s+)?(\d{1,3})\s*(?:min|minutes?)\b/)
      ?? text.match(/\bremind me in\s+(\d{1,3})\s*(?:min|minutes?)\b/);
    const parsedTimer = timerMatch ? Number(timerMatch[1]) : null;
    const validTimer = parsedTimer !== null && parsedTimer >= 5 && parsedTimer <= 240 ? parsedTimer : null;
    const strain = cleanName(clause.match(/\bof\s+([A-Za-z][A-Za-z0-9' -]{1,60})$/i)?.[1]);
    const payload: Record<string, unknown> = {
      method,
      amountLabel: mgMatch ? `${mgMatch[1]}mg`
        : gramMatch ? `${gramMatch[1]}g`
        : (text.match(/\b(1\s+)?(gummy|bowl|joint|blunt|hit|dab|edible)\b/)?.[0] ?? ''),
      strainName: strain ? titleCaseName(strain) : ''
    };
    if (parsedMg !== null) payload.mg = parsedMg;
    // Edibles get an onset timer by default (90 min) unless one was named.
    if (method === 'edible') payload.timerMinutes = validTimer ?? 90;
    else if (validTimer !== null) payload.timerMinutes = validTimer;
    const labelBits = [payload.amountLabel, method, payload.strainName].filter(Boolean).join(' ');
    return propose('log_dose',
      `Log dose: ${labelBits}${payload.timerMinutes ? ` + ${payload.timerMinutes} min timer` : ''}`,
      payload);
  }

  return null;
}

/**
 * Parse a chat message into zero or more proposed actions. Clauses split on
 * "and then" / "then" / ";" / " and " so "log a 10mg gummy and start a sesh"
 * proposes both. Pure: no I/O, no execution.
 */
export function parseActions(message: string): ProposedAction[] {
  if (typeof message !== 'string') return [];
  const trimmed = message.trim().slice(0, 2000);
  if (!trimmed) return [];
  // Keep explicit "remember ..." statements intact so internal "then" isn't split.
  if (/^(?:please\s+)?remember(?:\s+that)?\s+/i.test(trimmed) ||
      /^(?:please\s+)?(?:save|note)\s+(?:a\s+)?memory[:\s]+/i.test(trimmed)) {
    const single = parseClause(trimmed);
    return single ? [single] : [];
  }
  const clauses = trimmed
    .split(/\s*(?:;|\band\s+then\b|\bthen\b)\s*/i)
    .flatMap(part => part.split(/\s+and\s+(?=(?:log|start|end|add|subtract|remove|remember|check|journal|take|took)\b)/i));
  const actions: ProposedAction[] = [];
  for (const clause of clauses) {
    const action = parseClause(clause);
    if (action) actions.push(action);
    if (actions.length >= 5) break;
  }
  return actions;
}

export { METHODS as ACTION_METHODS };
