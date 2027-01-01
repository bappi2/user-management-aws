import { fetchAuthSession } from 'aws-amplify/auth';
import { config } from './config';

/** Evently: UserResponse */
export type Profile = { id: string; email: string; firstName: string; lastName: string };
/** Same values as the Java Tier enum. Unknown future values are still strings → treated as no access. */
export type Tier = 'FREE' | 'PRO';

/** GET /v1/users/me */
export type Me = Profile & { tier: Tier; tutorialVersion: number };


/** Same shapes as the Java ProblemDetails / FieldError records (and the API Gateway templates) */
export type FieldError = { field: string; code: string; message: string };
export type ProblemDetails = {
  type: string;
  title: string;          // for humans, may be reworded any time
  status?: number;        // missing on API Gateway's generic 4xx/5xx: use ApiError.status
  detail?: string;
  code?: string;          // stable contract: compare THIS, never the title
  requestId?: string;     // show it, so a user can report it → search CloudWatch
  errors?: FieldError[];
  resetAt?: string;       // only on 429 Quota.Exceeded: when the window ends (ISO-8601 UTC)
};

export class ApiError extends Error {
  readonly status: number;
  readonly problem: ProblemDetails | null;

  constructor(status: number, problem: ProblemDetails | null) {
    super(problem?.detail ?? problem?.title ?? `HTTP ${status}`);
    this.status = status;
    this.problem = problem;
  }

  /** 403 Tier.Required from Java: valid user, tier too low → upgrade prompt, NOT sign-in */
  get isTierError(): boolean {
    return this.status === 403 && this.problem?.code === 'Tier.Required';
  }

  /** 401 (missing token) or 403 (token rejected) from the Cognito authorizer → sign in again */
  get isAuthError(): boolean {
    return (this.status === 401 || this.status === 403) && !this.isTierError;
  }

  /** 429 Quota.Exceeded from Java: all questions of this window used; problem.resetAt says when they come back */
  get isQuotaError(): boolean {
    return this.status === 429 && this.problem?.code === 'Quota.Exceeded';
  }

  /** 503 Ai.Unavailable: the model failed; the question was refunded, trying again is fine */
  get isAiUnavailable(): boolean {
    return this.status === 503 && this.problem?.code === 'Ai.Unavailable';
  }

  /** 503 Ai.Disabled (6.4c): the owner paused the assistant (kill switch); nothing was counted */
  get isAiDisabled(): boolean {
    return this.status === 503 && this.problem?.code === 'Ai.Disabled';
  }
}


type Options = { method?: 'GET' | 'PUT' | 'POST'; body?: unknown };

async function apiFetch(path: string, { method = 'GET', body }: Options = {}): Promise<Response> {
  const session = await fetchAuthSession();          // refreshes an expired ID token automatically
  const idToken = session.tokens?.idToken?.toString();
  if (!idToken) {
    throw new ApiError(401, null);
  }

  const headers: Record<string, string> = { Authorization: idToken };
  if (body !== undefined) {
    headers['Content-Type'] = 'application/json';
  }

  const response = await fetch(new URL(path, config.apiUrl), {
    method,
    headers,
    body: body === undefined ? undefined : JSON.stringify(body),
  });

  if (!response.ok) {
    const problem = (await response.json().catch(() => null)) as ProblemDetails | null;
    throw new ApiError(response.status, problem);
  }
  return response;
}

export async function getProfile(): Promise<Profile> {
  const response = await apiFetch('v1/users/profile');
  return (await response.json()) as Profile;
}

export async function updateProfile(update: { firstName: string; lastName: string }): Promise<void> {
  await apiFetch('v1/users/profile', { method: 'PUT', body: update });   // 204 No Content
}

export async function getMe(): Promise<Me> {
  const response = await apiFetch('v1/users/me');
  return (await response.json()) as Me;
}

export async function getProDemo(): Promise<{ message: string }> {
  const response = await apiFetch('v1/demo/pro');
  return (await response.json()) as { message: string };
}

export async function updateTutorialProgress(version: number): Promise<void> {
  await apiFetch('v1/users/me/tutorial', { method: 'PUT', body: { version } });   // 204, only ever raises it
}

/** Same shape as the Java UsageView (GET /me usage, chat quota). resetAt missing = window not started yet */
export type Usage = { used: number; limit: number; remaining: number; resetAt?: string };

/** POST /v1/ai/chat: text only; the browser keeps the conversation (the server stores nothing) */
export type ChatMessage = { role: 'user' | 'assistant'; content: string };
export type ChatResponse = { reply: string; toolsUsed: string[]; quota: Usage };

export async function sendChat(messages: ChatMessage[]): Promise<ChatResponse> {
  const response = await apiFetch('v1/ai/chat', { method: 'POST', body: { messages } });
  return (await response.json()) as ChatResponse;
}

/** GET /v1/ai/capabilities: the SAME tool list the model gets, with what this user may use */
export type AssistantTool = { name: string; label: string; available: boolean; requires?: Tier };
export type Capabilities = { tools: AssistantTool[]; quota: Usage };

export async function getCapabilities(): Promise<Capabilities> {
  const response = await apiFetch('v1/ai/capabilities');
  return (await response.json()) as Capabilities;
}