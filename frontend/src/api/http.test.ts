import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { ApiError, request, requestFile } from './http';

function respond(status: number, body?: unknown) {
  return new Response(body === undefined ? null : JSON.stringify(body), {
    status,
    headers: { 'Content-Type': 'application/json' },
  });
}

let fetchMock: ReturnType<typeof vi.spyOn>;
beforeEach(() => {
  fetchMock = vi.spyOn(globalThis, 'fetch');
});
afterEach(() => vi.restoreAllMocks());

describe('request', () => {
  it('retries once after a 401 with a refreshed token', async () => {
    let token = 'old';
    fetchMock.mockResolvedValueOnce(respond(401, { code: 'UNAUTHORIZED' })).mockResolvedValueOnce(respond(200, [1]));
    const refresh = vi.fn(async () => {
      token = 'new';
      return true;
    });

    const out = await request<number[]>('GET', '/clinic/staff', { token: () => token, refresh });

    expect(out).toEqual([1]);
    expect(refresh).toHaveBeenCalledTimes(1);
    const auth = (fetchMock.mock.calls as [string, RequestInit][]).map(([, init]) => init.headers as Record<string, string>);
    expect(auth[0].Authorization).toBe('Bearer old');
    expect(auth[1].Authorization).toBe('Bearer new');
  });

  it('does not retry a second time', async () => {
    fetchMock.mockResolvedValue(respond(401, { code: 'UNAUTHORIZED' }));
    const refresh = vi.fn(async () => true);

    const err = await request('GET', '/clinic/staff', { token: () => 't', refresh }).catch((e: unknown) => e);

    expect(err).toBeInstanceOf(ApiError);
    expect((err as ApiError).status).toBe(401);
    expect(refresh).toHaveBeenCalledTimes(1);
    expect(fetchMock).toHaveBeenCalledTimes(2);
  });

  it('does not retry when the refresh fails', async () => {
    fetchMock.mockResolvedValue(respond(401, { code: 'UNAUTHORIZED' }));
    const refresh = vi.fn(async () => false);

    await expect(request('GET', '/x', { token: () => 't', refresh })).rejects.toMatchObject({ status: 401 });
    expect(fetchMock).toHaveBeenCalledTimes(1);
  });

  it('maps a network failure to code NETWORK', async () => {
    fetchMock.mockRejectedValue(new TypeError('Failed to fetch'));

    await expect(request('GET', '/x')).rejects.toMatchObject({ status: 0, code: 'NETWORK' });
  });

  it('keeps the code and field errors of a refusal', async () => {
    fetchMock.mockResolvedValue(respond(400, { code: 'VALIDATION_ERROR', field_errors: { phone: 'bad' } }));

    await expect(request('POST', '/x', { body: {} })).rejects.toMatchObject({
      status: 400,
      code: 'VALIDATION_ERROR',
      fieldErrors: { phone: 'bad' },
    });
  });

  it('answers undefined for an empty 204', async () => {
    fetchMock.mockResolvedValue(new Response(null, { status: 204 }));

    await expect(request('POST', '/x')).resolves.toBeUndefined();
  });
});

describe('requestFile', () => {
  it('gives a slow file a minute, its body included', async () => {
    vi.useFakeTimers();
    try {
      fetchMock.mockImplementation(async (_url: unknown, init: RequestInit) => {
        const body = new ReadableStream({
          start(controller) {
            init.signal?.addEventListener('abort', () => controller.error(new DOMException('aborted', 'AbortError')));
          },
        });
        return new Response(body, { status: 200, headers: { 'Content-Type': 'application/pdf' } });
      });
      let failed: unknown;
      const call = requestFile('/portal/history.pdf').catch((err: unknown) => (failed = err));
      await vi.advanceTimersByTimeAsync(59_000);
      expect(failed).toBeUndefined();
      await vi.advanceTimersByTimeAsync(1_000);
      await call;
      expect(failed).toMatchObject({ status: 0, code: 'NETWORK' });
    } finally {
      vi.useRealTimers();
    }
  });
});
