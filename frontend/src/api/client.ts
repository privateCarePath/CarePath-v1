export class ApiError extends Error {
  constructor(public status: number, public code: string, message: string, public fields: Record<string, string> = {}) {
    super(message);
  }
}

function readCookie(name: string): string | null {
  const match = document.cookie.split('; ').find((c) => c.startsWith(name + '='));
  return match ? decodeURIComponent(match.slice(name.length + 1)) : null;
}

let csrfReady: Promise<void> | null = null;
function ensureCsrf(): Promise<void> {
  if (readCookie('XSRF-TOKEN')) return Promise.resolve();
  csrfReady ??= fetch('/api/v1/auth/csrf', { credentials: 'include' }).then(() => undefined).finally(() => { csrfReady = null; });
  return csrfReady;
}

export interface CallOptions { headers?: Record<string, string> }

async function send(method: string, path: string, body?: unknown, opts: CallOptions = {}): Promise<Response> {
  const unsafe = method !== 'GET';
  if (unsafe) await ensureCsrf();
  const headers: Record<string, string> = { ...opts.headers };
  if (body !== undefined) headers['Content-Type'] = 'application/json';
  const xsrf = readCookie('XSRF-TOKEN');
  if (unsafe && xsrf) headers['X-XSRF-TOKEN'] = xsrf;
  return fetch(path, { method, headers, credentials: 'include', body: body === undefined ? undefined : JSON.stringify(body) });
}

let refreshing: Promise<boolean> | null = null;
function refreshOnce(): Promise<boolean> {
  refreshing ??= send('POST', '/api/v1/auth/refresh').then((r) => r.ok).finally(() => { refreshing = null; });
  return refreshing;
}

/** JSON API call. An expired access token is refreshed once (shared by parallel calls), then the call is retried. */
export async function api<T>(method: string, path: string, body?: unknown, opts: CallOptions = {}): Promise<T> {
  let res = await send(method, path, body, opts);
  if (res.status === 401 && !path.startsWith('/api/v1/auth/')) {
    if (await refreshOnce()) res = await send(method, path, body, opts);
  }
  if (!res.ok) {
    let code = 'HTTP_' + res.status;
    let message = '';
    let fields: Record<string, string> = {};
    try {
      const err = await res.json();
      code = err.code ?? code;
      message = err.message ?? '';
      fields = err.fields ?? {};
    } catch {
      /* no JSON body */
    }
    throw new ApiError(res.status, code, message, fields);
  }
  if (res.status === 204) return undefined as T;
  return (await res.json()) as T;
}

/** The server's Arabic message when there is one, otherwise the fallback. */
export function errorText(err: unknown, fallback: string): string {
  return err instanceof ApiError && err.message ? err.message : fallback;
}
