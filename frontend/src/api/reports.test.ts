import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { reportsApi } from './reports';
import { backend, json, requestsTo } from '../test-backend';

const RAW = {
  id: 7,
  visit_id: 13,
  link_undone: true,
  file_no: 12,
  visit_datetime: '2026-12-18T23:30:00+02:00',
  corrected_at: '2026-12-19T09:00:00Z',
  doctor_name: 'Dr. Sami Fouad',
  reason: 'OTHER',
  detail: 'That was my sister',
  reported_at: '2026-12-20T09:00:00Z',
  answered: true,
  withdrawn_at: '2026-12-21T09:00:00Z',
  answers: [{ id: 5, kind: 'WITHDRAWAL', body: 'Wrong patient', author_name: 'Nadia Admin', created_at: '2026-12-21T09:00:00Z' }],
};

beforeEach(() => localStorage.clear());
afterEach(() => vi.restoreAllMocks());

describe('reportsApi', () => {
  it('reads a page of reports and where the next one starts', async () => {
    const fetchMock = backend({
      '/api/v1/clinic/disputes?unanswered=false': () => json(200, { items: [RAW], next_cursor: 'abc_-' }),
    });

    expect(await reportsApi.list({ unanswered: false })).toEqual({
      items: [
        {
          id: 7,
          visitId: 13,
          linkUndone: true,
          fileNo: 12,
          visitDatetime: '2026-12-18T23:30:00+02:00',
          correctedAt: '2026-12-19T09:00:00Z',
          doctorName: 'Dr. Sami Fouad',
          reason: 'OTHER',
          detail: 'That was my sister',
          reportedAt: '2026-12-20T09:00:00Z',
          answered: true,
          withdrawnAt: '2026-12-21T09:00:00Z',
          answers: [{ id: 5, kind: 'WITHDRAWAL', body: 'Wrong patient', authorName: 'Nadia Admin', createdAt: '2026-12-21T09:00:00Z' }],
        },
      ],
      nextCursor: 'abc_-',
    });
    expect(requestsTo(fetchMock, '/api/v1/clinic/disputes?unanswered=false')[0].method).toBe('GET');
  });

  it('sends the cursor, and reads absent fields as null', async () => {
    const { corrected_at: _c, detail: _d, withdrawn_at: _w, ...bare } = RAW;
    backend({ '/api/v1/clinic/disputes?unanswered=true&cursor=a%2Bb': () => json(200, { items: [bare] }) });

    const page = await reportsApi.list({ unanswered: true, cursor: 'a+b' });

    expect(page.nextCursor).toBeNull();
    expect(page.items[0]).toMatchObject({ correctedAt: null, detail: null, withdrawnAt: null });
  });

  it('counts the unanswered ones', async () => {
    backend({ '/api/v1/clinic/disputes/count': () => json(200, { unanswered: 3 }) });

    expect(await reportsApi.count()).toBe(3);
  });

  it('withdraws the visit of a report', async () => {
    const path = '/api/v1/visits/13/dispute/withdraw';
    const fetchMock = backend({ [path]: () => new Response(null, { status: 204 }) });

    await reportsApi.withdraw(13, 'Wrong patient');

    expect(requestsTo(fetchMock, path)[0].method).toBe('POST');
    expect(JSON.parse(requestsTo(fetchMock, path)[0].body as string)).toEqual({ reason: 'Wrong patient' });
  });
});
