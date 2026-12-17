// One way to call the backend for every live client (staff, clinic admin, platform). Requests are
// same-origin JSON; the access token, when there is one, is passed in by the caller and is never
// stored here. A 401 is retried once after the caller's refresh, so an admin whose 15-minute token
// ran out mid-task is not sent back to sign-in.

import { TURNSTILE_HEADER } from '../lib/turnstile';

const BASE = '/api/v1';
const TIMEOUT_MS = 30_000;

/**
 * A refusal, by the backend's machine-readable `code` (roadmap D7). The `message` text is never
 * shown: it is English meant for logs. NETWORK (status 0) means no answer at all.
 */
export class ApiError extends Error {
  constructor(
    readonly status: number,
    readonly code: string,
    readonly retryAfter?: number,
    readonly fieldErrors: Record<string, string> = {},
    /** The parsed error JSON, for refusals that carry more than a code (a duplicate's `match`). */
    readonly body: unknown = undefined,
  ) {
    super(code);
    this.name = 'ApiError';
  }
}

export interface RequestOptions {
  body?: unknown;
  /** Read at send time, so a retry after refresh picks up the new token. */
  token?: () => string | null;
  /** Called once on a 401; resolves true when a new token is ready. */
  refresh?: () => Promise<boolean>;
  turnstile?: string;
}

export type Method = 'GET' | 'POST' | 'PATCH';

async function send(method: Method, path: string, opts: RequestOptions): Promise<Response> {
  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), TIMEOUT_MS);
  const token = opts.token?.() ?? null;
  try {
    return await fetch(BASE + path, {
      method,
      credentials: 'same-origin',
      signal: controller.signal,
      headers: {
        Accept: 'application/json',
        ...(opts.body !== undefined ? { 'Content-Type': 'application/json' } : {}),
        ...(token ? { Authorization: `Bearer ${token}` } : {}),
        ...(opts.turnstile ? { [TURNSTILE_HEADER]: opts.turnstile } : {}),
      },
      body: opts.body !== undefined ? JSON.stringify(opts.body) : undefined,
    });
  } catch {
    throw new ApiError(0, 'NETWORK');
  } finally {
    clearTimeout(timer);
  }
}

async function read(res: Response): Promise<unknown> {
  const text = await res.text().catch(() => '');
  if (!text) return undefined;
  try {
    return JSON.parse(text);
  } catch {
    return undefined; // an HTML error page from a proxy, say
  }
}

function refusal(res: Response, data: unknown): ApiError {
  const payload = (data && typeof data === 'object' ? data : {}) as Record<string, unknown>;
  const code = typeof payload.code === 'string' ? payload.code : 'UNKNOWN';
  const retryHeader = Number(res.headers.get('Retry-After'));
  const retryAfter = Number.isFinite(retryHeader) && retryHeader > 0 ? retryHeader : undefined;
  const fieldErrors =
    payload.field_errors && typeof payload.field_errors === 'object' ? (payload.field_errors as Record<string, string>) : {};
  return new ApiError(res.status, code, retryAfter, fieldErrors, data);
}

export async function request<T>(method: Method, path: string, opts: RequestOptions = {}): Promise<T> {
  let res = await send(method, path, opts);
  if (res.status === 401 && opts.refresh && (await opts.refresh())) {
    res = await send(method, path, opts);
  }
  const data = await read(res);
  if (res.ok) return data as T;
  throw refusal(res, data);
}
