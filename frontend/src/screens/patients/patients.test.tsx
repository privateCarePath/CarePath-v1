import { cleanup, fireEvent, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { staffAuth } from '../../api/staff';
import { STAFF_FACILITY_KEY } from '../../state/staffSession';
import { backend, json, requestsTo, type Handler } from '../../test-backend';
import { renderAt } from '../../test-utils';

vi.mock('qrcode', () => ({ default: { toCanvas: vi.fn(async () => undefined) }, toCanvas: vi.fn(async () => undefined) }));

const NILE = { id: 3, name: 'Nile Family Clinic', type: 'CLINIC', address: 'Giza' };
const USER = { id: 7, facility_id: 3, full_name: 'Dr. Mona Adel', email: 'mona@nile.test', active: true };

function b64url(text: string) {
  return btoa(text).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
}
function jwt(staffTypes: string[]) {
  return `${b64url('{"alg":"HS256"}')}.${b64url(JSON.stringify({ sub: '7', facility_id: 3, staff_types: staffTypes }))}.sig`;
}

const NID = '29001150100018'; // 15 Jan 1990, male
const MINOR_NID = '31001150100018'; // 15 Jan 2010

const SUMMARY = { id: 41, file_no: 12, full_name: 'منى علي', age: 36, gender: 'F', phone_last4: '4567' };
const PATIENT = {
  id: 41,
  file_no: 12,
  full_name: 'Mona Ali',
  identifier_type: 'NATIONAL_ID',
  passport_number: null,
  birth_date: '1990-01-15',
  age: 36,
  gender: 'F',
  birth_governorate: '01',
  phone: '01001234567',
  address: '12 Nile St',
  governorate: 'Cairo',
  occupation: null,
  marital_status: 'MARRIED',
  emergency_contact_name: null,
  emergency_contact_phone: null,
  emergency_contact_relation: null,
  blood_type: 'O+',
  created_at: '2026-12-17T10:00:00Z',
};

const search = (params: Record<string, string>) => `/api/v1/patients/search?${new URLSearchParams(params).toString()}`;

/** Signs in through the staff sign-in with a token carrying these staff types. */
async function signInAs(staffTypes: string[], handlers: Record<string, Handler> = {}) {
  const fetchMock = backend({
    '/api/v1/facilities/search': () => json(200, [NILE]),
    '/api/v1/auth/login': () => json(200, { token: jwt(staffTypes), expires_in: 900, user: USER }),
    '/api/v1/clinic/disputes/count': () => json(200, { unanswered: 0 }),
    '/api/v1/clinic/status': () => json(200, { verification_status: 'VERIFIED', created_at: '2026-11-01T09:00:00Z' }),
    '/api/v1/clinic/staff': () => json(200, []),
    '/api/v1/clinic/staff/pending': () => json(200, []),
    '/api/v1/patients/without-id': () => json(200, { items: [], total: 0 }),
    ...handlers,
  });
  const view = renderAt('/staff/login', { live: true, locale: 'en' });
  await userEvent.type(screen.getByLabelText('Clinic'), 'nile');
  await userEvent.click(await screen.findByRole('button', { name: /Nile Family Clinic/ }));
  await userEvent.type(screen.getByLabelText('Email'), 'mona@nile.test');
  await userEvent.type(screen.getByLabelText('Password'), 'pw-123456');
  await userEvent.click(screen.getByRole('button', { name: 'Sign in' }));
  await waitFor(() => expect(view.path()).not.toBe('/staff/login'));
  return { fetchMock, view };
}

/** A signed-in doctor reloads straight onto a path. */
function openAt(path: string, handlers: Record<string, Handler> = {}) {
  localStorage.setItem(STAFF_FACILITY_KEY, JSON.stringify(NILE));
  const fetchMock = backend({
    '/api/v1/auth/refresh': () => json(200, { access_token: jwt(['DOCTOR']), expires_in: 900 }),
    '/api/v1/clinic/status': () => json(200, { verification_status: 'VERIFIED', created_at: '2026-11-01T09:00:00Z' }),
    '/api/v1/users/7': () => json(200, USER),
    '/api/v1/patients/without-id': () => json(200, { items: [], total: 0 }),
    '/api/v1/patients/41/visits': () => json(200, []),
    '/api/v1/patients/41/allergies': () => json(200, { state: 'NOT_RECORDED', allergies: [], earlier: [], earlier_total: 0 }),
    '/api/v1/patients/41/portal-access': () =>
      json(200, { identity_verified: false, identity_verified_at: null, identity_verified_clinic: null, access: 'NONE', setup_link_expires_at: null }),
    '/api/v1/patients/50/portal-access': () =>
      json(200, { identity_verified: false, identity_verified_at: null, identity_verified_clinic: null, access: 'NONE', setup_link_expires_at: null }),
    ...handlers,
  });
  const view = renderAt(path, { live: true, locale: 'en' });
  return { fetchMock, view };
}

async function openNewPatient(handlers: Record<string, Handler> = {}) {
  const out = openAt('/staff/patients', handlers);
  await userEvent.click(await screen.findByRole('button', { name: 'New patient' }));
  return { ...out, dialog: within(screen.getByRole('dialog')) };
}

async function fillNationalIdPatient(dialog: ReturnType<typeof within>, nid = NID) {
  await userEvent.type(dialog.getByLabelText('National ID number'), nid);
  await userEvent.type(dialog.getByLabelText('Full name'), 'Mona Ali');
  await userEvent.type(dialog.getByLabelText('Mobile'), '01001234567');
}

beforeEach(() => {
  staffAuth.clear();
  localStorage.clear();
});
afterEach(() => vi.restoreAllMocks());

describe('where staff land', () => {
  it('clinical staff land on Today, admins without a clinical role on Staff', async () => {
    const nurse = await signInAs(['NURSE']);
    await waitFor(() => expect(nurse.view.path()).toBe('/staff/today'));
    const nurseNav = within(await screen.findByRole('navigation'));
    expect(nurseNav.getByRole('link', { name: 'Today' })).toHaveAttribute('aria-current', 'page');
    expect(nurseNav.getByRole('link', { name: 'Patients' })).toBeInTheDocument();
    expect(nurseNav.queryByRole('link', { name: 'Staff' })).not.toBeInTheDocument();
    cleanup();
    vi.restoreAllMocks();
    staffAuth.clear();
    localStorage.clear();

    const admin = await signInAs(['ADMIN']);
    expect(await screen.findByRole('heading', { name: 'Staff' })).toBeInTheDocument();
    expect(admin.view.path()).toBe('/staff/team');
    expect(within(screen.getByRole('navigation')).queryByRole('link', { name: 'Patients' })).not.toBeInTheDocument();
    cleanup();
    vi.restoreAllMocks();
    staffAuth.clear();
    localStorage.clear();

    const both = await signInAs(['ADMIN', 'DOCTOR']);
    await waitFor(() => expect(both.view.path()).toBe('/staff/today'));
    await userEvent.click(within(screen.getByRole('navigation')).getByRole('link', { name: 'Staff' }));
    expect(await screen.findByRole('heading', { name: 'Staff' })).toBeInTheDocument();
    expect(both.view.path()).toBe('/staff/team');
  });

  it('an admin without a clinical role is sent away from Patients', async () => {
    localStorage.setItem(STAFF_FACILITY_KEY, JSON.stringify(NILE));
    backend({
      '/api/v1/auth/refresh': () => json(200, { access_token: jwt(['ADMIN']), expires_in: 900 }),
      '/api/v1/clinic/disputes/count': () => json(200, { unanswered: 0 }),
      '/api/v1/clinic/status': () => json(200, { verification_status: 'VERIFIED', created_at: '2026-11-01T09:00:00Z' }),
      '/api/v1/users/7': () => json(200, USER),
      '/api/v1/clinic/staff': () => json(200, []),
      '/api/v1/clinic/staff/pending': () => json(200, []),
    });
    const view = renderAt('/staff/patients', { live: true, locale: 'en' });

    await waitFor(() => expect(view.path()).toBe('/staff/team'));
  });
});

describe('finding a patient', () => {
  it('search box: 14 digits looks up by national ID, short digits by file number, a name needs mobile or birth date', async () => {
    const { fetchMock } = openAt('/staff/patients', {
      '/api/v1/patients/lookup': () => json(200, SUMMARY),
      [search({ file_no: '12' })]: () => json(200, { items: [SUMMARY], truncated: false }),
      [search({ q: 'منى', phone: '01001234567' })]: () => json(200, { items: [SUMMARY], truncated: false }),
    });
    const box = await screen.findByLabelText('National ID, file number or name');

    await userEvent.type(box, NID);
    await userEvent.click(screen.getByRole('button', { name: 'Search' }));
    await screen.findByText('•••• 4567');
    const lookups = requestsTo(fetchMock, '/api/v1/patients/lookup');
    expect(lookups).toHaveLength(1);
    expect(lookups[0].method).toBe('POST');
    expect(JSON.parse(lookups[0].body as string)).toEqual({ national_id: NID });
    expect(fetchMock.mock.calls.every(([url]) => !String(url).includes(NID))).toBe(true);

    await userEvent.clear(box);
    await userEvent.type(box, '12');
    await userEvent.click(screen.getByRole('button', { name: 'Search' }));
    await waitFor(() => expect(requestsTo(fetchMock, search({ file_no: '12' }))).toHaveLength(1));

    await userEvent.clear(box);
    await userEvent.type(box, 'منى');
    await userEvent.click(screen.getByRole('button', { name: 'Search' }));
    expect(await screen.findByText('A name needs the mobile, birth date or sex too.')).toBeInTheDocument();
    expect(fetchMock.mock.calls.filter(([url]) => String(url).includes('q='))).toHaveLength(0);

    await userEvent.type(screen.getByLabelText('Mobile'), '01001234567');
    await userEvent.click(screen.getByRole('button', { name: 'Search' }));
    await waitFor(() => expect(requestsTo(fetchMock, search({ q: 'منى', phone: '01001234567' }))).toHaveLength(1));
  });

  // Review #7 findings F3 and B6: a national ID never reaches a URL, whatever else is in the box.
  it('a national ID wrapped in direction marks is still looked up in the request body', async () => {
    const { fetchMock } = openAt('/staff/patients', { '/api/v1/patients/lookup': () => json(200, SUMMARY) });
    const box = await screen.findByLabelText('National ID, file number or name');

    fireEvent.change(box, { target: { value: `\u200F${NID}\u200E` } });
    await userEvent.click(screen.getByRole('button', { name: 'Search' }));

    await screen.findByText('•••• 4567');
    expect(JSON.parse(requestsTo(fetchMock, '/api/v1/patients/lookup')[0].body as string)).toEqual({ national_id: NID });
    expect(fetchMock.mock.calls.every(([url]) => !String(url).includes(NID))).toBe(true);
  });

  it('a name search with an ID or phone number in it is refused before anything is sent', async () => {
    const { fetchMock } = openAt('/staff/patients', {});
    const box = await screen.findByLabelText('National ID, file number or name');
    await userEvent.type(screen.getByLabelText('Mobile'), '01001234567');

    for (const value of [`ID ${NID}`, `منى ${NID}`, `${NID.slice(0, 7)}/${NID.slice(7)}`]) {
      fireEvent.change(box, { target: { value } });
      await userEvent.click(screen.getByRole('button', { name: 'Search' }));
      expect(await screen.findByText(/Enter a national ID on its own/)).toBeInTheDocument();
    }
    expect(fetchMock.mock.calls.filter(([url]) => String(url).includes('/patients/search'))).toHaveLength(0);
  });

  it('results show mobile last 4 and open the file', async () => {
    const { view } = openAt('/staff/patients', {
      [search({ file_no: '12' })]: () => json(200, { items: [SUMMARY], truncated: false }),
      '/api/v1/patients/41': () => json(200, PATIENT),
    });
    await userEvent.type(await screen.findByLabelText('National ID, file number or name'), '12');
    await userEvent.click(screen.getByRole('button', { name: 'Search' }));

    const table = within(await screen.findByRole('table'));
    expect(table.getByText('•••• 4567')).toBeInTheDocument();
    expect(table.queryByText('01001234567')).not.toBeInTheDocument();
    await userEvent.click(table.getByRole('link', { name: 'منى علي' }));

    await waitFor(() => expect(view.path()).toBe('/staff/patients/41'));
    expect(await screen.findByRole('heading', { name: 'Mona Ali' })).toBeInTheDocument();
  });

  it('no result offers "Register as new patient" with the typed name', async () => {
    openAt('/staff/patients', {
      [search({ q: 'منى علي', phone: '01001234567' })]: () => json(200, { items: [], truncated: false }),
    });
    await userEvent.type(await screen.findByLabelText('National ID, file number or name'), 'منى علي');
    await userEvent.type(screen.getByLabelText('Mobile'), '01001234567');
    await userEvent.click(screen.getByRole('button', { name: 'Search' }));

    await userEvent.click(await screen.findByRole('button', { name: 'Register as new patient' }));

    const dialog = within(screen.getByRole('dialog'));
    expect(dialog.getByLabelText('Full name')).toHaveValue('منى علي');
    expect(dialog.getByLabelText('Mobile')).toHaveValue('01001234567');
  });
});

describe('registering a patient', () => {
  it('new patient: national ID fills birth date and sex preview; under 21 shows the Beta message', async () => {
    const { dialog, fetchMock } = await openNewPatient();

    await userEvent.type(dialog.getByLabelText('National ID number'), NID);
    expect(dialog.getByText(/1990-01-15/)).toBeInTheDocument();
    expect(dialog.getByText(/Male/)).toBeInTheDocument();

    await userEvent.clear(dialog.getByLabelText('National ID number'));
    await userEvent.type(dialog.getByLabelText('National ID number'), MINOR_NID);
    expect(dialog.getByText("Patients under 21 can't be registered during the Beta.")).toBeInTheDocument();
    await userEvent.type(dialog.getByLabelText('Full name'), 'Young One');
    await userEvent.type(dialog.getByLabelText('Mobile'), '01001234567');
    await userEvent.click(dialog.getByRole('button', { name: 'Register' }));
    expect(requestsTo(fetchMock, '/api/v1/patients')).toHaveLength(0);
  });

  it('normalises Arabic digits before sending', async () => {
    const { dialog, fetchMock } = await openNewPatient({ '/api/v1/patients': () => json(201, PATIENT), '/api/v1/patients/41': () => json(200, PATIENT) });

    await userEvent.type(dialog.getByLabelText('National ID number'), '٢٩٠٠١١٥٠١٠٠٠١٨');
    await userEvent.type(dialog.getByLabelText('Full name'), 'Mona Ali');
    await userEvent.type(dialog.getByLabelText('Mobile'), '٠١٠٠ ١٢٣ ٤٥٦٧');
    await userEvent.click(dialog.getByRole('button', { name: 'Register' }));

    await waitFor(() => expect(requestsTo(fetchMock, '/api/v1/patients')).toHaveLength(1));
    const body = JSON.parse(requestsTo(fetchMock, '/api/v1/patients')[0].body as string);
    expect(body).toMatchObject({ identifier_type: 'NATIONAL_ID', national_id: NID, phone: '01001234567', full_name: 'Mona Ali' });
  });

  it('passport shows the 21-or-older tick and blocks without it', async () => {
    const { dialog, fetchMock } = await openNewPatient({ '/api/v1/patients': () => json(201, PATIENT), '/api/v1/patients/41': () => json(200, PATIENT) });

    expect(dialog.queryByLabelText('The patient is 21 or older')).not.toBeInTheDocument();
    await userEvent.click(dialog.getByRole('radio', { name: 'Passport' }));
    await userEvent.type(dialog.getByLabelText('Passport number'), 'a1234567');
    await userEvent.type(dialog.getByLabelText('Full name'), 'John Smith');
    await userEvent.type(dialog.getByLabelText('Mobile'), '01001234567');
    await userEvent.click(dialog.getByRole('button', { name: 'Register' }));

    expect(await dialog.findByText('Confirm the patient is 21 or older.')).toBeInTheDocument();
    expect(requestsTo(fetchMock, '/api/v1/patients')).toHaveLength(0);

    await userEvent.click(dialog.getByLabelText('The patient is 21 or older'));
    await userEvent.click(dialog.getByRole('button', { name: 'Register' }));
    await waitFor(() => expect(requestsTo(fetchMock, '/api/v1/patients')).toHaveLength(1));
    const body = JSON.parse(requestsTo(fetchMock, '/api/v1/patients')[0].body as string);
    expect(body).toMatchObject({ identifier_type: 'PASSPORT', passport_number: 'A1234567', adult_attested: true });
    expect(body).not.toHaveProperty('national_id');
  });

  // Review #7 finding F6: the tick answered for the candidates of the details as they were.
  it('editing the details after ticking "This is a different person" checks the new details again', async () => {
    let calls = 0;
    const { dialog, fetchMock } = await openNewPatient({
      '/api/v1/patients': () =>
        ++calls === 1
          ? json(409, { status: 409, code: 'POSSIBLE_DUPLICATE', candidates: [SUMMARY] })
          : json(409, { status: 409, code: 'POSSIBLE_DUPLICATE', candidates: [{ ...SUMMARY, id: 43, file_no: 14 }] }),
    });
    await fillNationalIdPatient(dialog);
    await userEvent.click(dialog.getByRole('button', { name: 'Register' }));
    await userEvent.click(await dialog.findByLabelText('This is a different person'));

    await userEvent.clear(dialog.getByLabelText('Full name'));
    await userEvent.type(dialog.getByLabelText('Full name'), 'Mona Aly');
    expect(dialog.queryByLabelText('This is a different person')).not.toBeInTheDocument();
    await userEvent.click(dialog.getByRole('button', { name: 'Register' }));

    await waitFor(() => expect(requestsTo(fetchMock, '/api/v1/patients')).toHaveLength(2));
    const bodies = requestsTo(fetchMock, '/api/v1/patients').map((r) => JSON.parse(r.body as string));
    expect(bodies[1].acknowledge_duplicate_warning).toBe(false);
  });

  it('PATIENT_EXISTS shows "Open their file"', async () => {
    const { dialog, view } = await openNewPatient({
      '/api/v1/patients': () => json(409, { status: 409, code: 'PATIENT_EXISTS', match: SUMMARY }),
      '/api/v1/patients/41': () => json(200, PATIENT),
    });
    await fillNationalIdPatient(dialog);
    await userEvent.click(dialog.getByRole('button', { name: 'Register' }));

    await userEvent.click(await dialog.findByRole('button', { name: 'Open their file' }));
    await waitFor(() => expect(view.path()).toBe('/staff/patients/41'));
  });

  it('POSSIBLE_DUPLICATE lists candidates and "This is a different person" resends with acknowledge', async () => {
    let calls = 0;
    const { dialog, view, fetchMock } = await openNewPatient({
      '/api/v1/patients': () =>
        ++calls === 1
          ? json(409, {
              status: 409,
              code: 'POSSIBLE_DUPLICATE',
              candidates: [SUMMARY, { id: 42, file_no: 13, full_name: 'منى على', age: 12, gender: 'F', phone_last4: '4567' }],
            })
          : json(201, { ...PATIENT, id: 50 }),
      '/api/v1/patients/50': () => json(200, { ...PATIENT, id: 50 }),
    });
    await fillNationalIdPatient(dialog);
    await userEvent.click(dialog.getByRole('button', { name: 'Register' }));

    expect(await dialog.findByText('منى علي')).toBeInTheDocument();
    expect(dialog.getByText('منى على')).toBeInTheDocument();
    await userEvent.click(dialog.getByLabelText('This is a different person'));
    await userEvent.click(dialog.getByRole('button', { name: 'Register' }));

    await waitFor(() => expect(view.path()).toBe('/staff/patients/50'));
    const bodies = requestsTo(fetchMock, '/api/v1/patients').map((r) => JSON.parse(r.body as string));
    expect(bodies[0].acknowledge_duplicate_warning).toBe(false);
    expect(bodies[1].acknowledge_duplicate_warning).toBe(true);
  });

  it('disables Register while the request is in flight', async () => {
    const { dialog, fetchMock } = await openNewPatient({ '/api/v1/patients': () => new Promise<Response>(() => undefined) });
    await fillNationalIdPatient(dialog);
    await userEvent.click(dialog.getByRole('button', { name: 'Register' }));

    const busy = await dialog.findByRole('button', { name: 'Registering…' });
    expect(busy).toBeDisabled();
    await userEvent.click(busy);
    expect(requestsTo(fetchMock, '/api/v1/patients')).toHaveLength(1);
  });
});

describe("the patient's file", () => {
  it('file shows the logged-under-your-name note and no national ID', async () => {
    openAt('/staff/patients/41', { '/api/v1/patients/41': () => json(200, PATIENT) });

    expect(await screen.findByRole('heading', { name: 'Mona Ali' })).toBeInTheDocument();
    expect(screen.getByText('Your opening of this file is logged under your name.')).toBeInTheDocument();
    expect(screen.getByText('Only what was recorded at your clinic shows here.')).toBeInTheDocument();
    expect(screen.getByText('National ID')).toBeInTheDocument();
    // Typed text is isolated, so a Latin address reads right on an Arabic page.
    expect(screen.getByText('12 Nile St').tagName).toBe('BDI');
    expect(document.body.textContent).not.toMatch(/\d{14}/);
  });

  it('edit details saves and shows IMMUTABLE_FIELD inline', async () => {
    let patches = 0;
    const { fetchMock } = openAt('/staff/patients/41', {
      '/api/v1/patients/41': (_body, init) => {
        if (init.method !== 'PATCH') return json(200, PATIENT);
        return ++patches === 1
          ? json(200, { ...PATIENT, occupation: 'Teacher' })
          : json(400, { status: 400, code: 'IMMUTABLE_FIELD' });
      },
    });
    await userEvent.click(await screen.findByRole('button', { name: 'Edit' }));
    let dialog = within(screen.getByRole('dialog'));
    await userEvent.type(dialog.getByLabelText('Occupation'), 'Teacher');
    await userEvent.click(dialog.getByRole('button', { name: 'Save' }));

    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
    expect(screen.getByText('Teacher')).toBeInTheDocument();
    const firstPatch = requestsTo(fetchMock, '/api/v1/patients/41').find((r) => r.method === 'PATCH')!;
    expect(JSON.parse(firstPatch.body as string)).toEqual({ occupation: 'Teacher' });

    await userEvent.click(screen.getByRole('button', { name: 'Edit' }));
    dialog = within(screen.getByRole('dialog'));
    await userEvent.type(dialog.getByLabelText('Full name'), ' Hassan');
    await userEvent.click(dialog.getByRole('button', { name: 'Save' }));

    expect(await dialog.findByText("This detail comes from the patient's ID and can't be changed.")).toBeInTheDocument();
    expect(screen.getByRole('dialog')).toBeInTheDocument();
  });

  it('a 404 file shows not found, not an error', async () => {
    openAt('/staff/patients/999', {
      '/api/v1/patients/999': () => json(404, { status: 404, code: 'PATIENT_NOT_FOUND' }),
    });

    expect(await screen.findByRole('heading', { name: 'Patient not found' })).toBeInTheDocument();
    expect(screen.queryByRole('alert')).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Try again' })).not.toBeInTheDocument();
  });
});
