import { useEffect, useRef, useState, type FormEvent, type KeyboardEvent } from 'react';
import { ApiError, getCapabilities, sendChat, type Capabilities, type ChatMessage, type Usage } from '../../api';
import { errorMessage } from '../../auth';
import { useAuth } from '../../auth/authContext';
import { historyToSend, MAX_MESSAGE_CHARS } from '../../chat/history';
import { MarkdownReply } from '../../chat/MarkdownReply';
import { UpgradePrompt } from '../../components/UpgradePrompt';
import { hasTier, useMe } from '../../me/meContext';

/** A message on screen; `tools` (assistant only) = which tools answered it, shown as labels. */
type Turn = ChatMessage & { tools?: string[] };

type Notice = { text: string; requestId?: string };

/** "Thu, Dec 25, 4:41 AM" in the browser's time zone (the API sends UTC). */
function localTime(iso: string): string {
  return new Date(iso).toLocaleString(undefined, {
    weekday: 'short', month: 'short', day: 'numeric', hour: 'numeric', minute: '2-digit',
  });
}

/**
 * /app/assistant (6.3). The conversation lives only in this component (the server is stateless): reloading the
 * page starts over. Lazy-loaded from App.tsx, so react-markdown only downloads when this page opens.
 */
export default function AssistantPage() {
  const { me } = useMe();
  const { signOut } = useAuth();
  const [caps, setCaps] = useState<Capabilities | null>(null);
  const [quota, setQuota] = useState<Usage | null>(null);
  const [turns, setTurns] = useState<Turn[]>([]);
  const [draft, setDraft] = useState('');
  const [pending, setPending] = useState(false);
  const [notice, setNotice] = useState<Notice | null>(null);
  const endRef = useRef<HTMLDivElement>(null);

  useEffect(() => {
    let active = true;
    getCapabilities().then(
      (result) => {
        if (!active) return;
        setCaps(result);
        setQuota(result.quota);
      },
      (e: unknown) => {
        if (!active) return;
        if (e instanceof ApiError && e.isAuthError) {
          void signOut('Your session expired. Please sign in again.');
        } else {
          setNotice({ text: errorMessage(e) });
        }
      },
    );
    return () => {
      active = false;
    };
  }, [signOut]);

  useEffect(() => {
    endRef.current?.scrollIntoView({ behavior: 'smooth', block: 'end' });
  }, [turns.length, pending]);

  const labelOf = (tool: string) => caps?.tools.find((t) => t.name === tool)?.label ?? tool;
  const outOfQuestions = quota !== null && quota.remaining <= 0;

  function send() {
    const text = draft.trim();
    if (!text || pending || outOfQuestions) return;

    const before = turns;
    const conversation: Turn[] = [...turns, { role: 'user', content: text }];
    setTurns(conversation);
    setDraft('');
    setPending(true);
    setNotice(null);

    const toSend = historyToSend(conversation.map(({ role, content }) => ({ role, content })));
    sendChat(toSend)
      .then(
        (response) => {
          setTurns([...conversation, { role: 'assistant', content: response.reply, tools: response.toolsUsed }]);
          setQuota(response.quota);
        },
        (e: unknown) => {
          setTurns(before);                  // not answered: take the question back out…
          setDraft(text);                    // …and put it back in the box, so nothing is lost
          if (e instanceof ApiError && e.isQuotaError) {
            const resetAt = e.problem?.resetAt;   // used up (e.g. in another tab since the page loaded)
            setQuota((q) => ({ used: q?.limit ?? 0, limit: q?.limit ?? 0, remaining: 0, resetAt: resetAt ?? q?.resetAt }));
          } else if (e instanceof ApiError && e.isAiDisabled) {
            setNotice({ text: "The assistant is paused right now. Your question wasn't counted. Please try again later." });
          } else if (e instanceof ApiError && e.isAiUnavailable) {
            setNotice({ text: "The assistant isn't available right now. Your question wasn't counted. Please try again." });
          } else if (e instanceof ApiError && e.isAuthError) {
            void signOut('Your session expired. Please sign in again.');
          } else {
            const requestId = e instanceof ApiError ? e.problem?.requestId : undefined;
            setNotice({ text: errorMessage(e), requestId });
          }
        },
      )
      .finally(() => setPending(false));
  }

  function onSubmit(event: FormEvent) {
    event.preventDefault();
    send();
  }

  function onKeyDown(event: KeyboardEvent<HTMLTextAreaElement>) {
    if (event.key === 'Enter' && !event.shiftKey) {   // Enter sends, Shift+Enter = new line
      event.preventDefault();
      send();
    }
  }

  function newConversation() {
    setTurns([]);
    setNotice(null);
  }

  return (
    <section className="chat">
      <header className="chat-header">
        <h2>Assistant</h2>
        {quota && (
          <p className="hint">
            {quota.remaining} of {quota.limit} questions left
            {quota.resetAt && <> · more on {localTime(quota.resetAt)}</>}
          </p>
        )}
        {turns.length > 0 && (
          <button type="button" className="link" onClick={newConversation} disabled={pending}>
            New conversation
          </button>
        )}
      </header>

      {turns.length === 0 && (
        <div className="chat-empty">
          <h3>What I can answer</h3>
          {caps ? (
            <ul className="capabilities">
              {caps.tools.map((tool) => (
                <li key={tool.name} className={tool.available ? undefined : 'locked'}>
                  {tool.available ? '✓' : '🔒'} {tool.label}
                  {tool.requires && <span className={`badge tier-${tool.requires.toLowerCase()}`}>{tool.requires}</span>}
                </li>
              ))}
            </ul>
          ) : (
            !notice && <p className="hint">Loading…</p>
          )}
          <p className="hint">
            I only answer from your own account data. The conversation isn't saved: reloading the page starts over.
          </p>
        </div>
      )}

      <div className="chat-messages" aria-live="polite">
        {turns.map((turn, i) => (
          <div key={i} className={`chat-message ${turn.role}`}>
            {turn.role === 'assistant' ? <MarkdownReply text={turn.content} /> : <p>{turn.content}</p>}
            {turn.tools && turn.tools.length > 0 && (
              <p className="chat-tools">Looked up: {turn.tools.map(labelOf).join(', ')}</p>
            )}
          </div>
        ))}
        {pending && <div className="chat-message assistant typing">Thinking…</div>}
        <div ref={endRef} />
      </div>

      {notice && (
        <p className="error">
          {notice.text}
          {notice.requestId && <span className="hint"> (Request ID: {notice.requestId})</span>}
        </p>
      )}
      {outOfQuestions && (
        <div className="chat-limit">
          <p>
            You've used all your questions for now.
            {quota.resetAt && ` More on ${localTime(quota.resetAt)}.`}
          </p>
          {!hasTier(me, 'PRO') && <UpgradePrompt required="PRO" />}
        </div>
      )}

      <form className="chat-form" onSubmit={onSubmit}>
        <textarea
          value={draft}
          onChange={(e) => setDraft(e.target.value)}
          onKeyDown={onKeyDown}
          maxLength={MAX_MESSAGE_CHARS}
          rows={2}
          placeholder={outOfQuestions ? 'No questions left for now' : 'Ask about your account…'}
          disabled={pending || outOfQuestions}
          aria-label="Your question"
        />
        <button type="submit" disabled={pending || outOfQuestions || draft.trim() === ''}>
          Send
        </button>
      </form>
    </section>
  );
}