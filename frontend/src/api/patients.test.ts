import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { ApiError } from './http';
import { duplicateOf, patientsApi } from './patients';
import { login, staffAuth } from './staff';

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

const NATIONAL_ID = '29001150100018';

const rawPatient = {
  id: 41,
  file_no: 7,
  full_name: 'منى علي',
  identifier_type: 'NATIONAL_ID',
  passport_number: null,
  birth_date: '1990-01-15',
  age: 36,
  gender: 'F',
  birth_governorate: '01',
  phone: '01001234567',
  address: null,
  governorate: 'Cairo',
  occupation: null,
  marital_status: 'MARRIED',
  emergency_contact_name: null,
  emergency_contact_phone: null,
  emergency_contact_relation: null,
  blood_type: 'O+',
  created_at: '2026-12-17T10:00:00Z',
};

const patient = {
  id: 41,
  fileNo: 7,
  fullName: 'منى علي',
  identifierType: 'NATIONAL_ID',
  description: null,
  linkedTo: null,
  linkedFiles: [],
  passportNumber: null,
  birthDate: '1990-01-15',
  age: 36,
  gender: 'F',
  birthGovernorate: '01',
  phone: '01001234567',
  address: null,
  governorate: 'Cairo',
  occupation: null,
  maritalStatus: 'MARRIED',
  emergencyContactName: null,
  emergencyContactPhone: null,
  emergencyContactRelation: null,
  bloodType: 'O+',
  createdAt: '2026-12-17T10:00:00Z',
};

const rawSummary = { id: 41, file_no: 7, full_name: 'منى علي', age: 36, gender: 'F', phone_last4: '4567', identifier_type: 'NATIONAL_ID' };
const summary = { id: 41, fileNo: 7, fullName: 'منى علي', age: 36, gender: 'F', phoneLast4: '4567', identifierType: 'NATIONAL_ID' };

beforeEach(async () => {
  staffAuth.clear();
  fetchMock = vi.spyOn(globalThis, 'fetch');
  fetchMock.mockResolvedValueOnce(
    respond(200, { token: 's-1', expires_in: 900, user: { id: 7, facility_id: 3, full_name: 'A', email: 'a@x.test', active: true } }),
  );
  await login('a@x.test', 'pw', 3, undefined);
});
afterEach(() => vi.restoreAllMocks());

describe('patientsApi', () => {
  it('registers with snake_case and maps the patient back to camelCase', async () => {
    fetchMock.mockResolvedValue(respond(201, rawPatient));

    const out = await patientsApi.register({
      identifierType: 'NATIONAL_ID',
      nationalId: NATIONAL_ID,
      fullName: 'منى علي',
      phone: '01001234567',
      governorate: 'Cairo',
      adultAttested: true,
      acknowledgeDuplicateWarning: false,
    });

    expect(call().url).toBe('/api/v1/patients');
    expect(call().init.method).toBe('POST');
    expect(call().headers.Authorization).toBe('Bearer s-1');
    expect(call().body).toEqual({
      identifier_type: 'NATIONAL_ID',
      national_id: NATIONAL_ID,
      full_name: 'منى علي',
      phone: '01001234567',
      governorate: 'Cairo',
      adult_attested: true,
      acknowledge_duplicate_warning: false,
    });
    expect(out).toEqual(patient);
  });

  it('looks up by national ID in a POST body, never in the URL', async () => {
    fetchMock.mockResolvedValue(respond(200, rawSummary));

    expect(await patientsApi.lookup(NATIONAL_ID)).toEqual(summary);

    expect(call().init.method).toBe('POST');
    expect(call().url).toBe('/api/v1/patients/lookup');
    expect(call().url).not.toContain(NATIONAL_ID);
    expect(call().body).toEqual({ national_id: NATIONAL_ID });
  });

  it('searches with snake_case query parameters and maps the list', async () => {
    fetchMock.mockResolvedValue(respond(200, { items: [rawSummary], truncated: true }));

    const out = await patientsApi.search({ q: 'منى %', birthDate: '1990-01-15', gender: 'F' });

    const url = new URL(call().url, 'http://x');
    expect(url.pathname).toBe('/api/v1/patients/search');
    expect(Object.fromEntries(url.searchParams)).toEqual({ q: 'منى %', birth_date: '1990-01-15', gender: 'F' });
    expect(call().init.method).toBe('GET');
    expect(out).toEqual({ items: [summary], truncated: true });
  });

  it('searches by file number alone', async () => {
    fetchMock.mockResolvedValue(respond(200, { items: [], truncated: false }));

    await patientsApi.search({ fileNo: 7 });

    expect(call().url).toBe('/api/v1/patients/search?file_no=7');
  });

  it('gets one patient by id', async () => {
    fetchMock.mockResolvedValue(respond(200, rawPatient));

    expect(await patientsApi.get(41)).toEqual(patient);
    expect(call().url).toBe('/api/v1/patients/41');
  });

  it('updates with PATCH and only the fields given, in snake_case', async () => {
    fetchMock.mockResolvedValue(respond(200, rawPatient));

    await patientsApi.update(41, { emergencyContactName: 'Ali', bloodType: '', maritalStatus: 'MARRIED' });

    expect(call().init.method).toBe('PATCH');
    expect(call().url).toBe('/api/v1/patients/41');
    expect(call().body).toEqual({ emergency_contact_name: 'Ali', blood_type: '', marital_status: 'MARRIED' });
  });

  it('a missing patient is PATIENT_NOT_FOUND', async () => {
    fetchMock.mockResolvedValue(respond(404, { status: 404, code: 'PATIENT_NOT_FOUND', message: 'No such patient' }));

    await expect(patientsApi.get(999)).rejects.toMatchObject({ status: 404, code: 'PATIENT_NOT_FOUND' });
  });

  it('refreshes the staff token once on a 401', async () => {
    fetchMock
      .mockResolvedValueOnce(respond(401, { code: 'UNAUTHORIZED' }))
      .mockResolvedValueOnce(respond(200, { access_token: 's-2', expires_in: 900 }))
      .mockResolvedValueOnce(respond(200, rawPatient));

    await patientsApi.get(41);

    expect(call(-2).url).toBe('/api/v1/auth/refresh');
    expect(call().headers.Authorization).toBe('Bearer s-2');
  });
});

describe('duplicateOf', () => {
  it('reads the exact match of PATIENT_EXISTS', async () => {
    fetchMock.mockResolvedValue(respond(409, { status: 409, code: 'PATIENT_EXISTS', match: rawSummary }));

    const error = await patientsApi.lookup(NATIONAL_ID).catch((e: unknown) => e);

    expect(error).toBeInstanceOf(ApiError);
    expect((error as ApiError).body).toMatchObject({ code: 'PATIENT_EXISTS' });
    expect(duplicateOf(error)).toEqual({ kind: 'exists', match: summary });
  });

  it('reads the candidates of POSSIBLE_DUPLICATE', async () => {
    fetchMock.mockResolvedValue(respond(409, { status: 409, code: 'POSSIBLE_DUPLICATE', candidates: [rawSummary] }));

    const error = await patientsApi.get(1).catch((e: unknown) => e);

    expect(duplicateOf(error)).toEqual({ kind: 'possible', candidates: [summary] });
  });

  it('is null for any other error', async () => {
    expect(duplicateOf(new ApiError(404, 'PATIENT_NOT_FOUND'))).toBeNull();
    expect(duplicateOf(new Error('x'))).toBeNull();
    expect(duplicateOf(new ApiError(409, 'PATIENT_EXISTS', undefined, {}, { code: 'PATIENT_EXISTS' }))).toBeNull();
  });
});
