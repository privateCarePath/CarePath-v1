import { fireEvent, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, describe, expect, it, vi } from 'vitest';
import type { Locale } from '../../i18n/I18n';
import { STAFF_FACILITY_KEY } from '../../state/staffSession';
import { backend, json, requestsTo, type Handler } from '../../test-backend';
import { renderAt } from '../../test-utils';

vi.mock('qrcode', () => ({ default: { toCanvas: vi.fn(async () => undefined) }, toCanvas: vi.fn(async () => undefined) }));

const NILE = { id: 3, name: 'Nile Family Clinic', type: 'CLINIC', address: 'Giza' };
const USER = { id: 7, facility_id: 3, full_name: 'Dr. Mona Adel', email: 'mona@nile.test', active: true };
const VISITS = '/api/v1/patients/41/visits';

function b64url(text: string) {
  return btoa(text).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
}
function jwt(staffTypes: string[]) {
  return `${b64url('{"alg":"HS256"}')}.${b64url(JSON.stringify({ sub: '7', facility_id: 3, staff_types: staffTypes }))}.sig`;
}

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
  address: null,
  governorate: 'Cairo',
  occupation: null,
  marital_status: null,
  emergency_contact_name: null,
  emergency_contact_phone: null,
  emergency_contact_relation: null,
  blood_type: null,
  created_at: '2026-12-17T10:00:00Z',
};

function visit(id: number, diagnosis: string, extra: Record<string, unknown> = {}) {
  return {
    id,
    patient_id: 41,
    doctor_id: 9,
    doctor_name: 'Dr. Sami Fouad',
    doctor_specialty: 'General Practice',
    department_id: null,
    department_name: null,
    visit_datetime: '2026-12-18T10:00:00+02:00',
    diagnosis,
    notes: null,
    amends_visit_id: null,
    amendment_reason: null,
    patient_visible: true,
    created_at: '2026-12-18T08:01:00Z',
    amendments: [],
    ...extra,
  };
}

const CORRECTION = {
  id: 13,
  doctor_id: 9,
  doctor_name: 'Dr. Sami Fouad',
  doctor_specialty: 'General Practice',
  department_id: null,
  department_name: null,
  visit_datetime: '2026-12-18T10:00:00+02:00',
  diagnosis: 'Influenza A',
  notes: null,
  amendment_reason: 'Lab result came back',
  created_at: '2026-12-18T12:00:00Z',
};

function openFile(staffTypes: string[], handlers: Record<string, Handler> = {}, locale: Locale = 'en') {
  localStorage.setItem(STAFF_FACILITY_KEY, JSON.stringify(NILE));
  const fetchMock = backend({
    '/api/v1/auth/refresh': () => json(200, { access_token: jwt(staffTypes), expires_in: 900 }),
    '/api/v1/clinic/status': () => json(200, { verification_status: 'VERIFIED', created_at: '2026-11-01T09:00:00Z' }),
    '/api/v1/users/7': () => json(200, USER),
    '/api/v1/patients/41': () => json(200, PATIENT),
    '/api/v1/patients/41/portal-access': () =>
      json(200, { identity_verified: false, identity_verified_at: null, identity_verified_clinic: null, access: 'NONE', setup_link_expires_at: null }),
    ...handlers,
  });
  const view = renderAt('/staff/patients/41', { live: true, locale });
  return { fetchMock, view };
}

afterEach(() => vi.restoreAllMocks());

function visitsPanel() {
  return within(screen.getByRole('region', { name: 'Visits' }));
}

describe('visits in the patient file', () => {
  it('a receptionist sees the doctors-only line and no request is made', async () => {
    const { fetchMock } = openFile(['RECEPTIONIST']);

    expect(await screen.findByText('Only doctors can read visits.')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Record visit' })).not.toBeInTheDocument();
    expect(requestsTo(fetchMock, VISITS)).toHaveLength(0);
  });

  it('a doctor sees visits newest first with corrections under them', async () => {
    openFile(['DOCTOR'], {
      [VISITS]: () =>
        json(200, [
          visit(12, 'Influenza', { visit_datetime: '2026-12-18T10:00:00+02:00', amendments: [CORRECTION] }),
          visit(11, 'Sprained ankle', { visit_datetime: '2026-11-02T09:00:00+02:00', notes: 'Ice and rest' }),
        ]),
    });

    const items = await screen.findAllByRole('article');
    expect(items).toHaveLength(2);
    expect(within(items[0]).getByText('Influenza')).toBeInTheDocument();
    expect(within(items[1]).getByText('Sprained ankle')).toBeInTheDocument();
    expect(within(items[1]).getByText('Ice and rest')).toBeInTheDocument();

    const correction = within(items[0]).getByRole('group', { name: 'Correction' });
    expect(within(correction).getByText('Influenza A')).toBeInTheDocument();
    expect(within(correction).getByText('Lab result came back')).toBeInTheDocument();
    expect(within(items[0]).getAllByText(/Dr\. Sami Fouad/).length).toBeGreaterThan(0);
    expect(within(items[0]).getAllByText(/General Practice/).length).toBeGreaterThan(0);
    expect(visitsPanel().getAllByRole('button', { name: 'Correct' })).toHaveLength(2);
  });

  it('isolates each part of the byline, so an Arabic name keeps its place on an English page', async () => {
    openFile(['DOCTOR'], {
      [VISITS]: () => json(200, [visit(12, 'Influenza', { doctor_name: 'د. سامي فؤاد', department_name: 'Internal Medicine' })]),
    });

    const [item] = await screen.findAllByRole('article');
    const parts = Array.from(item.querySelectorAll('.visit-byline > bdi')).map((b) => b.textContent);
    expect(parts).toEqual(['د. سامي فؤاد', 'General Practice', 'Internal Medicine']);
  });

  it('a hidden visit shows the Hidden from patient tag', async () => {
    openFile(['DOCTOR'], {
      [VISITS]: () => json(200, [visit(12, 'Influenza', { patient_visible: false }), visit(11, 'Checkup')]),
    });

    const items = await screen.findAllByRole('article');
    expect(within(items[0]).getByText('Hidden from patient')).toBeInTheDocument();
    expect(within(items[1]).queryByText('Hidden from patient')).not.toBeInTheDocument();
  });

  it('shows the empty state when there are no visits', async () => {
    openFile(['DOCTOR'], { [VISITS]: () => json(200, []) });

    expect(await screen.findByText('No visits yet')).toBeInTheDocument();
    expect(screen.getByText('Record the first visit with the button above.')).toBeInTheDocument();
  });

  it('recording a visit posts once even when Save is pressed twice', async () => {
    let release: () => void = () => undefined;
    let lists = 0;
    const { fetchMock } = openFile(['DOCTOR'], {
      [VISITS]: (_body, init) => {
        if (init.method !== 'POST') return json(200, ++lists === 1 ? [] : [visit(14, 'Tonsillitis')]);
        return new Promise<Response>((resolve) => {
          release = () => resolve(json(201, visit(14, 'Tonsillitis')));
        });
      },
    });

    await userEvent.click(await screen.findByRole('button', { name: 'Record visit' }));
    const dialog = within(screen.getByRole('dialog'));
    await userEvent.type(dialog.getByLabelText('Diagnosis'), 'Tonsillitis');
    const save = dialog.getByRole('button', { name: 'Save' });
    await userEvent.click(save);
    await userEvent.click(save);
    await waitFor(() => expect(save).toBeDisabled());

    const posts = requestsTo(fetchMock, VISITS).filter((r) => r.method === 'POST');
    expect(posts).toHaveLength(1);
    const sent = JSON.parse(posts[0].body as string);
    expect(sent.diagnosis).toBe('Tonsillitis');
    expect(sent.patient_visible).toBe(true);
    // Left as it was, the time is not sent: the server stamps its own now, so a fast PC clock cannot
    // make the default refused as in the future.
    expect(sent).not.toHaveProperty('visit_datetime');

    release();
    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
    expect(await screen.findByText('Tonsillitis')).toBeInTheDocument();
  });

  it('a changed date and time is sent with its offset', async () => {
    const { fetchMock } = openFile(['DOCTOR'], {
      [VISITS]: (_body, init) => (init.method === 'POST' ? json(201, visit(14, 'Checkup')) : json(200, [])),
    });

    await userEvent.click(await screen.findByRole('button', { name: 'Record visit' }));
    const dialog = within(screen.getByRole('dialog'));
    const when = dialog.getByLabelText('Date and time');
    fireEvent.change(when, { target: { value: '2026-12-18T23:30' } });
    expect(when).toHaveValue('2026-12-18T23:30');
    await userEvent.type(dialog.getByLabelText('Diagnosis'), 'Checkup');
    await userEvent.click(dialog.getByRole('button', { name: 'Save' }));

    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
    const [post] = requestsTo(fetchMock, VISITS).filter((r) => r.method === 'POST');
    expect(JSON.parse(post.body as string).visit_datetime).toMatch(/^2026-12-18T23:30:00[+-]\d{2}:\d{2}$/);
  });

  it('a correction whose visit was voided is still marked as a correction, with its reason', async () => {
    openFile(['DOCTOR'], {
      [VISITS]: () => json(200, [visit(13, 'Influenza A', { amends_visit_id: 12, amendment_reason: 'Lab result came back' })]),
    });

    const [item] = await screen.findAllByRole('article');
    expect(within(item).getByText('Correction')).toBeInTheDocument();
    expect(within(item).getByText('Lab result came back')).toBeInTheDocument();
  });

  it('correcting requires a reason before Save is enabled', async () => {
    const { fetchMock } = openFile(['DOCTOR'], {
      [VISITS]: () => json(200, [visit(12, 'Influenza')]),
      '/api/v1/visits/12/amend': () => json(201, { ...visit(15, 'Influenza B'), amends_visit_id: 12, amendment_reason: 'Typo' }),
    });

    await userEvent.click(await screen.findByRole('button', { name: 'Correct' }));
    const dialog = within(screen.getByRole('dialog'));
    expect(dialog.getByLabelText('Diagnosis')).toHaveValue('Influenza');
    const save = dialog.getByRole('button', { name: 'Save' });
    expect(save).toBeDisabled();

    await userEvent.clear(dialog.getByLabelText('Diagnosis'));
    await userEvent.type(dialog.getByLabelText('Diagnosis'), 'Influenza B');
    expect(save).toBeDisabled();
    await userEvent.type(dialog.getByLabelText('Reason for the correction'), '   ');
    expect(save).toBeDisabled();
    await userEvent.type(dialog.getByLabelText('Reason for the correction'), 'Typo');
    expect(save).toBeEnabled();
    await userEvent.click(save);

    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
    const [amend] = requestsTo(fetchMock, '/api/v1/visits/12/amend');
    expect(JSON.parse(amend.body as string)).toEqual({ diagnosis: 'Influenza B', amendment_reason: 'Typo' });
  });

  it('says that the patient can read the reason, but not for a visit kept from the patient', async () => {
    openFile(['DOCTOR'], {
      [VISITS]: () => json(200, [visit(12, 'Influenza'), visit(11, 'Private', { patient_visible: false })]),
    });
    const hint = 'The patient can read this reason in the portal.';

    await userEvent.click((await screen.findAllByRole('button', { name: 'Correct' }))[0]);
    expect(within(screen.getByRole('dialog')).getByLabelText('Reason for the correction')).toHaveAccessibleDescription(hint);
    await userEvent.click(within(screen.getByRole('dialog')).getByRole('button', { name: 'Cancel' }));

    await userEvent.click(screen.getAllByRole('button', { name: 'Correct' })[1]);
    expect(within(screen.getByRole('dialog')).getByLabelText('Reason for the correction')).not.toHaveAccessibleDescription();
    expect(screen.queryByText(hint)).not.toBeInTheDocument();
  });

  it('an error code shows its message', async () => {
    openFile(['DOCTOR'], {
      [VISITS]: (_body, init) =>
        init.method === 'POST' ? json(409, { status: 409, code: 'SELF_VISIT' }) : json(200, []),
    });

    await userEvent.click(await screen.findByRole('button', { name: 'Record visit' }));
    const dialog = within(screen.getByRole('dialog'));
    await userEvent.type(dialog.getByLabelText('Notes'), 'Follow-up');
    await userEvent.click(dialog.getByRole('button', { name: 'Save' }));

    expect(await dialog.findByRole('alert')).toHaveTextContent("You can't record a visit in your own file.");
    expect(dialog.getByRole('button', { name: 'Save' })).toBeEnabled();
  });

  it('renders right to left in Arabic', async () => {
    openFile(['DOCTOR'], { [VISITS]: () => json(200, [visit(12, 'Influenza')]) }, 'ar');

    expect(await screen.findByRole('button', { name: 'سجّل زيارة' })).toBeInTheDocument();
    expect(document.documentElement).toHaveAttribute('dir', 'rtl');
    expect(screen.getByRole('button', { name: 'صحّح' })).toBeInTheDocument();
  });
});
