import { vi } from 'vitest';

// A stand-in for the A2 backend in screen tests: each path answers with its handler, and any
// other path fails the test, so a screen cannot quietly call an endpoint the test did not expect.

export function json(status: number, body: unknown, headers: Record<string, string> = {}) {
  return new Response(JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json', ...headers } });
}

/** A download: bytes, and the name the server gives the file. */
export function file(bytes: string, name: string, type = 'application/pdf') {
  return new Response(bytes, {
    status: 200,
    headers: { 'Content-Type': type, 'Content-Disposition': `attachment; filename="${name}"` },
  });
}

export type Handler = (body: Record<string, unknown> | undefined, init: RequestInit) => Response | Promise<Response>;

export function backend(handlers: Record<string, Handler>) {
  return vi.spyOn(globalThis, 'fetch').mockImplementation(async (input, init = {}) => {
    const path = String(input);
    const handler = handlers[path];
    if (!handler) throw new Error(`unexpected request to ${path}`);
    const body = typeof init.body === 'string' ? (JSON.parse(init.body) as Record<string, unknown>) : undefined;
    return handler(body, init);
  });
}

export function requestsTo(fetchMock: ReturnType<typeof backend>, path: string) {
  return fetchMock.mock.calls.filter(([url]) => String(url) === path).map(([, init]) => init as RequestInit);
}
