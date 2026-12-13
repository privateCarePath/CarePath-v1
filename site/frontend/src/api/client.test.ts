import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

describe('api client', () => {
  beforeEach(() => {
    vi.resetModules();
    document.cookie = 'XSRF-TOKEN=abc123; path=/';
  });
  afterEach(() => vi.unstubAllGlobals());

  it('sends the CSRF header and cookies on writes', async () => {
    const fetchMock = vi.fn().mockResolvedValue(new Response(null, { status: 204 }));
    vi.stubGlobal('fetch', fetchMock);
    const { api } = await import('./client');
    await api('POST', '/api/v1/me/department', { department: 'NURSE' });
    const [, init] = fetchMock.mock.calls[0];
    expect(init.credentials).toBe('include');
    expect(init.headers['X-XSRF-TOKEN']).toBe('abc123');
  });

  it('refreshes once on 401 and retries', async () => {
    const fetchMock = vi.fn()
      .mockResolvedValueOnce(new Response(null, { status: 401 }))
      .mockResolvedValueOnce(new Response(null, { status: 204 }))
      .mockResolvedValueOnce(new Response(JSON.stringify({ ok: true }), { status: 200 }));
    vi.stubGlobal('fetch', fetchMock);
    const { api } = await import('./client');
    await expect(api('GET', '/api/v1/me')).resolves.toEqual({ ok: true });
    expect(fetchMock.mock.calls.map((c) => c[0])).toEqual(['/api/v1/me', '/api/v1/auth/refresh', '/api/v1/me']);
  });

  it('surfaces the server error code', async () => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(new Response(JSON.stringify({ code: 'FORBIDDEN', message: 'x' }), { status: 403 })));
    const { api, ApiError } = await import('./client');
    await expect(api('GET', '/api/v1/admin/users')).rejects.toBeInstanceOf(ApiError);
  });

  it('waits and tries again when the server is busy', async () => {
    const busy = () => new Response(JSON.stringify({ code: 'BUSY', message: 'مشغول' }), { status: 503, headers: { 'Retry-After': '1' } });
    const fetchMock = vi.fn()
      .mockResolvedValueOnce(busy())
      .mockResolvedValueOnce(busy())
      .mockResolvedValueOnce(new Response(JSON.stringify({ ok: true }), { status: 200 }));
    vi.stubGlobal('fetch', fetchMock);
    const { api, timing } = await import('./client');
    const waits: number[] = [];
    timing.wait = async (ms) => { waits.push(ms); };
    await expect(api('POST', '/api/v1/admissions', { x: 1 })).resolves.toEqual({ ok: true });
    expect(fetchMock).toHaveBeenCalledTimes(3);
    expect(waits[0]).toBeGreaterThanOrEqual(1000);
    expect(waits[1]).toBeGreaterThanOrEqual(2000);
  });

  it('gives up with the busy message after three tries', async () => {
    const fetchMock = vi.fn().mockImplementation(async () =>
      new Response(JSON.stringify({ code: 'BUSY', message: 'مشغول' }), { status: 503 }));
    vi.stubGlobal('fetch', fetchMock);
    const { api, ApiError, timing } = await import('./client');
    timing.wait = async () => {};
    const err = (await api('GET', '/api/v1/wards').catch((e) => e)) as InstanceType<typeof ApiError>;
    expect(err).toBeInstanceOf(ApiError);
    expect(err.code).toBe('BUSY');
    expect(fetchMock).toHaveBeenCalledTimes(4);
  });

  it('does not retry other 503 answers', async () => {
    const fetchMock = vi.fn().mockResolvedValue(new Response('down', { status: 503 }));
    vi.stubGlobal('fetch', fetchMock);
    const { api } = await import('./client');
    await expect(api('GET', '/api/v1/wards')).rejects.toBeTruthy();
    expect(fetchMock).toHaveBeenCalledTimes(1);
  });
});
