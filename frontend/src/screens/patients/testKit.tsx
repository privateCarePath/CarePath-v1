import { STAFF_FACILITY_KEY } from '../../state/staffSession';
import type { Locale } from '../../i18n/I18n';
import { backend, json, type Handler } from '../../test-backend';
import { renderAt } from '../../test-utils';

// What the screen tests about files without an ID share: a signed-in member of staff and the wire shapes.

const NILE = { id: 3, name: 'Nile Family Clinic', type: 'CLINIC', address: 'Giza' };

const b64url = (text: string) => btoa(text).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
const jwt = (staffTypes: string[]) =>
  `${b64url('{"alg":"HS256"}')}.${b64url(JSON.stringify({ sub: '7', facility_id: 3, staff_types: staffTypes }))}.sig`;

export const WAITING_PATH = '/api/v1/patients/without-id';

/** Mona's file, with a national ID. */
export const MONA = {
  id: 41,
  file_no: 12,
  full_name: 'Mona Ali',
  identifier_type: 'NATIONAL_ID',
  birth_date: '1990-01-15',
  age: 36,
  gender: 'F',
  phone: '01001234567',
  created_at: '2026-12-17T10:00:00Z',
};
export const MONA_SUMMARY = { id: 41, file_no: 12, full_name: 'Mona Ali', age: 36, gender: 'F', phone_last4: '4567', identifier_type: 'NATIONAL_ID' };

/** A file opened for someone nobody knows: the API leaves out what is empty. */
export const UNKNOWN = {
  id: 61,
  file_no: 30,
  identifier_type: 'NONE',
  gender: 'M',
  description: 'about 40, blue jacket',
  created_at: '2026-12-23T01:30:00Z',
};

export const NO_ACCESS = { identity_verified: false, access: 'NONE' };

/** Allergies nobody has written anything about. */
export const NOTHING_WRITTEN = { state: 'NOT_RECORDED', allergies: [], earlier: [], earlier_total: 0 };

/** Someone with these roles reloads straight onto a path. */
export function openAs(staffTypes: string[], path: string, handlers: Record<string, Handler> = {}, locale: Locale = 'en') {
  localStorage.setItem(STAFF_FACILITY_KEY, JSON.stringify(NILE));
  const fetchMock = backend({
    '/api/v1/auth/refresh': () => json(200, { access_token: jwt(staffTypes), expires_in: 900 }),
    '/api/v1/clinic/status': () => json(200, { verification_status: 'VERIFIED', created_at: '2026-11-01T09:00:00Z' }),
    '/api/v1/clinic/disputes/count': () => json(200, { unanswered: 0 }),
    '/api/v1/users/7': () => json(200, { id: 7, facility_id: 3, full_name: 'Dr. Omar Sami', email: 'omar@nile.test', active: true }),
    '/api/v1/me/licence': () => json(200, { status: 'VERIFIED' }),
    [WAITING_PATH]: () => json(200, { items: [], total: 0 }),
    '/api/v1/patients/41': () => json(200, MONA),
    '/api/v1/patients/41/visits': () => json(200, []),
    '/api/v1/patients/41/allergies': () => json(200, NOTHING_WRITTEN),
    '/api/v1/patients/41/portal-access': () => json(200, NO_ACCESS),
    '/api/v1/patients/61': () => json(200, UNKNOWN),
    '/api/v1/patients/61/visits': () => json(200, []),
    '/api/v1/patients/61/allergies': () => json(200, NOTHING_WRITTEN),
    ...handlers,
  });
  const view = renderAt(path, { live: true, locale });
  return { fetchMock, view };
}
