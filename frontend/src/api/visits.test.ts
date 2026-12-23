import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { login, staffAuth } from './staff';
import { visitsApi } from './visits';

function respond(status: number, body?: unknown) {
  return new Response(body === undefined ? null : JSON.stringify(body), {
    status,
    headers: { 'Content-Type': 'application/json' },
  });
}

let fetchMock: ReturnType<typeof vi.spyOn>;
function call(i = -1) {
  const [url, init] = fetchMock.mock.calls.at(i) as [string, RequestInit];
  return { url, init, headers: init.headers as Record<string, string>, body: init.body ? JSON.parse(init.body as string) : undefined };
}

const rawAmendment = {
  id: 12,
  doctor_id: 5,
  doctor_name: 'د. سامي',
  doctor_specialty: 'General Practice',
  department_id: null,
  department_name: null,
  visit_datetime: '2026-12-19T23:30:00+02:00',
  diagnosis: 'Flu',
  notes: null,
  amendment_reason: 'Typo in diagnosis',
  created_at: '2026-12-19T22:00:00Z',
};

const rawVisit = {
  id: 11,
  patient_id: 41,
  doctor_id: 5,
  doctor_name: 'د. سامي',
  doctor_specialty: 'General Practice',
  department_id: 2,
  department_name: 'Internal Medicine',
  visit_datetime: '2026-12-19T23:30:00+02:00',
  diagnosis: 'Flue',
  notes: 'Rest and fluids',
  amends_visit_id: null,
  amendment_reason: null,
  patient_visible: true,
  created_at: '2026-12-19T21:31:00Z',
  amendments: [rawAmendment],
  from_file: { id: 61, file_no: 30 },
};

const visit = {
  id: 11,
  amendsVisitId: null,
  doctorName: 'د. سامي',
  doctorSpecialty: 'General Practice',
  departmentName: 'Internal Medicine',
  visitDatetime: '2026-12-19T23:30:00+02:00',
  diagnosis: 'Flue',
  notes: 'Rest and fluids',
  amendmentReason: null,
  patientVisible: true,
  createdAt: '2026-12-19T21:31:00Z',
  review: null,
  voided: null,
  fromFile: { id: 61, fileNo: 30 },
  amendments: [
    {
      id: 12,
      doctorName: 'د. سامي',
      doctorSpecialty: 'General Practice',
      visitDatetime: '2026-12-19T23:30:00+02:00',
      diagnosis: 'Flu',
      notes: null,
      amendmentReason: 'Typo in diagnosis',
      createdAt: '2026-12-19T22:00:00Z',
      review: null,
      voided: null,
    },
  ],
};

beforeEach(async () => {
  staffAuth.clear();
  fetchMock = vi.spyOn(globalThis, 'fetch');
  fetchMock.mockResolvedValueOnce(
    respond(200, { token: 's-1', expires_in: 900, user: { id: 7, facility_id: 3, full_name: 'A', email: 'a@x.test', active: true } }),
  );
  await login('a@x.test', 'pw', 3, undefined);
});
afterEach(() => vi.restoreAllMocks());

describe('visitsApi', () => {
  it('list maps snake_case to camelCase, amendments included', async () => {
    fetchMock.mockResolvedValue(respond(200, [rawVisit]));

    const out = await visitsApi.list(41);

    expect(call().url).toBe('/api/v1/patients/41/visits');
    expect(call().init.method).toBe('GET');
    expect(call().headers.Authorization).toBe('Bearer s-1');
    expect(out).toEqual([visit]);
  });

  it('record posts snake_case and keeps the offset in visit_datetime', async () => {
    fetchMock.mockResolvedValue(respond(201, { ...rawVisit, amendments: [] }));

    const out = await visitsApi.record(41, {
      visitDatetime: '2026-12-19T23:30:00+02:00',
      diagnosis: 'Flue',
      notes: 'Rest and fluids',
      patientVisible: false,
    });

    expect(call().url).toBe('/api/v1/patients/41/visits');
    expect(call().init.method).toBe('POST');
    expect(call().body).toEqual({
      visit_datetime: '2026-12-19T23:30:00+02:00',
      diagnosis: 'Flue',
      notes: 'Rest and fluids',
      patient_visible: false,
    });
    expect(out.visitDatetime).toBe('2026-12-19T23:30:00+02:00');
    expect(out.amendments).toEqual([]);
  });

  it('amend posts amendment_reason to /visits/{id}/amend', async () => {
    fetchMock.mockResolvedValue(respond(201, { ...rawVisit, id: 12, amends_visit_id: 11, amendment_reason: 'Typo', amendments: [] }));

    const out = await visitsApi.amend(11, { diagnosis: 'Flu', amendmentReason: 'Typo' });

    expect(call().url).toBe('/api/v1/visits/11/amend');
    expect(call().init.method).toBe('POST');
    expect(call().body).toEqual({ diagnosis: 'Flu', amendment_reason: 'Typo' });
    expect(out.id).toBe(12);
    expect(out.amendsVisitId).toBe(11);
    expect(out.amendmentReason).toBe('Typo');
  });

  it('list maps a report, its answers and a void, on the visit and on a correction', async () => {
    const review = {
      state: 'DISPUTED',
      reason: 'OTHER',
      detail: 'Not my file',
      reviewed_at: '2026-12-20T08:00:00Z',
      answers: [{ id: 3, kind: 'REPLY', body: 'We are checking', author_name: 'Dr. Mona', created_at: '2026-12-20T09:00:00Z' }],
      link_undone: true,
    };
    fetchMock.mockResolvedValue(
      respond(200, [
        {
          ...rawVisit,
          voided: { reason: 'Wrong file', voided_at: '2026-12-21T09:00:00Z' },
          // Null fields are left out of the JSON.
          amendments: [{ ...rawAmendment, review: { state: 'CONFIRMED', reviewed_at: '2026-12-20T08:00:00Z', answers: [] } }],
          review,
        },
      ]),
    );

    const [out] = await visitsApi.list(41);

    expect(out.voided).toEqual({ reason: 'Wrong file', voidedAt: '2026-12-21T09:00:00Z' });
    expect(out.review).toEqual({
      state: 'DISPUTED',
      reason: 'OTHER',
      detail: 'Not my file',
      reviewedAt: '2026-12-20T08:00:00Z',
      answers: [{ id: 3, kind: 'REPLY', body: 'We are checking', authorName: 'Dr. Mona', createdAt: '2026-12-20T09:00:00Z' }],
      linkUndone: true,
    });
    expect(out.amendments[0].review).toEqual({
      state: 'CONFIRMED',
      reason: null,
      detail: null,
      reviewedAt: '2026-12-20T08:00:00Z',
      answers: [],
      linkUndone: false,
    });
    expect(out.amendments[0].voided).toBeNull();
  });

  it('answer posts the reply to the reported version', async () => {
    fetchMock.mockResolvedValue(
      respond(201, { id: 4, kind: 'REPLY', body: 'We are checking', author_name: 'Dr. Mona', created_at: '2026-12-20T09:00:00Z' }),
    );

    const out = await visitsApi.answer(12, 'We are checking');

    expect(call().url).toBe('/api/v1/visits/12/dispute/responses');
    expect(call().init.method).toBe('POST');
    expect(call().body).toEqual({ body: 'We are checking' });
    expect(out).toEqual({ id: 4, kind: 'REPLY', body: 'We are checking', authorName: 'Dr. Mona', createdAt: '2026-12-20T09:00:00Z' });
  });
});
