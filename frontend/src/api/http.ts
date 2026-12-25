// One way to call the backend for every live client (staff, clinic admin, platform). Requests are
// same-origin JSON; the access token, when there is one, is passed in by the caller and is never
// stored here. A 401 is retried once after the caller's refresh, so an admin whose 15-minute token
// ran out mid-task is not sent back to sign-in.

import { TURNSTILE_HEADER } from '../lib/turnstile';

const BASE = '/api/v1';
const TIMEOUT_MS = 30_000;
/** The server can wait 10 seconds for a place and print for 40, and a phone's network adds to that. */
const FILE_TIMEOUT_MS = 60_000;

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
  /** Gives the request up: its answer, cookie included, is then ignored. */
  signal?: AbortSignal;
}

export type Method = 'GET' | 'POST' | 'PUT' | 'PATCH';

/** {@code file}: a PDF is asked for, and its caller keeps the time. */
async function send(method: Method, path: string, opts: RequestOptions, file?: AbortSignal): Promise<Response> {
  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), TIMEOUT_MS);
  const giveUp = () => controller.abort();
  if (opts.signal?.aborted) giveUp();
  opts.signal?.addEventListener('abort', giveUp, { once: true });
  const token = opts.token?.() ?? null;
  try {
    return await fetch(BASE + path, {
      method,
      credentials: 'same-origin',
      signal: file ?? controller.signal,
      headers: {
        Accept: file ? 'application/pdf, application/json' : 'application/json',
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

/** Sends once, and once more with a new token when the first one had run out. */
async function sendSignedIn(method: Method, path: string, opts: RequestOptions, file?: AbortSignal): Promise<Response> {
  const res = await send(method, path, opts, file);
  if (res.status === 401 && opts.refresh && (await opts.refresh())) return send(method, path, opts, file);
  return res;
}

export async function request<T>(method: Method, path: string, opts: RequestOptions = {}): Promise<T> {
  const res = await sendSignedIn(method, path, opts);
  const data = await read(res);
  if (res.ok) return data as T;
  throw refusal(res, data);
}

/** A PDF, with the name the server gives it. The time limit covers the whole download. */
export async function requestFile(path: string, opts: RequestOptions = {}): Promise<{ blob: Blob; name: string }> {
  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), FILE_TIMEOUT_MS);
  try {
    const res = await sendSignedIn('GET', path, opts, controller.signal);
    const isFile = res.ok && (res.headers.get('Content-Type') ?? '').startsWith('application/pdf');
    if (!isFile) throw refusal(res, await read(res));
    const blob = await res.blob().catch(() => {
      throw new ApiError(0, 'NETWORK'); // cut off on the way
    });
    const name = /filename="([^"]+)"/.exec(res.headers.get('Content-Disposition') ?? '')?.[1];
    return { blob, name: name ?? 'carepath.pdf' };
  } finally {
    clearTimeout(timer);
  }
}
