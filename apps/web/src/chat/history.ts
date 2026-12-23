import type { ChatMessage } from '../api';

/** Same limits as the gateway model + Java AskAssistant (6.2 design). Keep them in sync. */
export const MAX_MESSAGES = 20;
export const MAX_MESSAGE_CHARS = 2000;
export const MAX_TOTAL_CHARS = 20000;

/**
 * What the browser sends: the conversation cut to fit the server's rules, so a long chat never gets a 400.
 * - Assistant replies longer than 2,000 chars are shortened (the model may write more than a user may type).
 * - The OLDEST turns are dropped until ≤ 20 messages and ≤ 20,000 chars.
 * - It still starts with a user message (the server requires user first, alternating, user last).
 * The model then forgets the dropped turns; the page still shows them.
 */
export function historyToSend(conversation: ChatMessage[]): ChatMessage[] {
  let messages = conversation.map((m) =>
    m.role === 'assistant' && m.content.length > MAX_MESSAGE_CHARS
      ? { ...m, content: m.content.slice(0, MAX_MESSAGE_CHARS - 1) + '…' }
      : m,
  );

  const total = (list: ChatMessage[]) => list.reduce((sum, m) => sum + m.content.length, 0);
  while (messages.length > 1 && (messages.length > MAX_MESSAGES || total(messages) > MAX_TOTAL_CHARS)) {
    messages = messages.slice(2);            // one user + one assistant message: roles keep alternating
  }
  return messages;
}