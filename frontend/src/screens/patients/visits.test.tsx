import { fireEvent, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, describe, expect, it, vi } from 'vitest';
import type { Locale } from '../../i18n/I18n';
import { STAFF_FACILITY_KEY } from '../../state/staffSession';
import { backend, json, requestsTo, type Handler } from '../../test-backend';
import { renderAt } from '../../test-utils';
import type { Visit } from '../../api/visits';
import { standing } from './visitShared';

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
    '/api/v1/me/licence': () => json(200, { status: 'VERIFIED' }),
    '/api/v1/users/7': () => json(200, USER),
    '/api/v1/patients/41': () => json(200, PATIENT),
    '/api/v1/patients/41/allergies': () => json(200, { state: 'NOT_RECORDED', allergies: [], earlier: [], earlier_total: 0 }),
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

  it('says who can read the reason, but not for a visit kept from the patient', async () => {
    openFile(['DOCTOR'], {
      [VISITS]: () => json(200, [visit(12, 'Influenza'), visit(11, 'Private', { patient_visible: false })]),
    });
    const hint =
      "The patient can read this reason in the portal. Admins can too, if the patient reported a problem. Don't write the diagnosis here.";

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

const VOIDED = { reason: 'Wrong file', voided_at: '2026-12-20T09:00:00Z' };

function report(extra: Record<string, unknown> = {}) {
  return { state: 'DISPUTED', reason: 'I_DID_NOT_ATTEND', reviewed_at: '2026-12-19T08:00:00Z', answers: [], ...extra };
}

function answer(id: number, kind: string, body: string, author: string) {
  return { id, kind, body, author_name: author, created_at: '2026-12-19T09:00:00Z' };
}

describe('reports in the patient file', () => {
  it("a report shows its reason, the patient's words, and the answers with their author", async () => {
    openFile(['DOCTOR'], {
      [VISITS]: () =>
        json(200, [
          visit(12, 'Influenza', {
            review: report({
              detail: 'I was at work\nall day',
              answers: [
                answer(1, 'REPLY', 'We are checking', 'Dr. Mona Adel'),
                answer(2, 'CORRECTION', 'Lab result came back', 'Dr. Sami Fouad'),
              ],
            }),
          }),
        ]),
    });

    const [item] = await screen.findAllByRole('article');
    expect(within(item).getByText('Patient reported a problem')).toBeInTheDocument();
    expect(within(item).getByText("Wasn't at the clinic that day")).toBeInTheDocument();
    expect(within(item).getByText(/I was at work/).tagName).toBe('BDI');
    const answers = Array.from(item.querySelectorAll('.visit-answer'));
    expect(answers).toHaveLength(2);
    expect(answers[0]).toHaveTextContent('Dr. Mona Adel');
    expect(answers[0]).toHaveTextContent('19 Dec 2026');
    expect(answers[0]).toHaveTextContent('We are checking');
    expect(answers[1]).toHaveTextContent('Dr. Sami Fouad');
    expect(answers[1]).toHaveTextContent('Lab result came back');
    // Also after answers, another reply can be sent.
    expect(within(item).getByRole('button', { name: /^Reply/ })).toBeInTheDocument();
  });

  it('a report from before a link was undone says whose it is, and takes no reply', async () => {
    openFile(['DOCTOR'], {
      [VISITS]: () => json(200, [visit(12, 'Influenza', { review: { ...report(), link_undone: true } })]),
    });

    expect(await screen.findByText('From another patient, before the link was undone')).toBeInTheDocument();
    expect(screen.queryByText('Patient reported a problem')).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /^Reply/ })).not.toBeInTheDocument();
  });

  it('a confirmed visit says so', async () => {
    openFile(['DOCTOR'], {
      [VISITS]: () =>
        json(200, [visit(12, 'Influenza', { review: { state: 'CONFIRMED', reviewed_at: '2026-12-19T08:00:00Z', answers: [] } })]),
    });

    const [item] = await screen.findAllByRole('article');
    expect(within(item).getByText('Patient confirmed')).toBeInTheDocument();
    expect(within(item).queryByRole('button', { name: /^Reply/ })).not.toBeInTheDocument();
    expect(within(item).queryByText('Voided')).not.toBeInTheDocument();
  });

  it('a voided and reported visit shows both tags, keeps its text, and says the void reason once', async () => {
    openFile(['DOCTOR'], {
      [VISITS]: () =>
        json(200, [
          visit(12, 'Influenza', {
            voided: VOIDED,
            review: report({ answers: [answer(1, 'WITHDRAWAL', 'Wrong file', 'Dr. Sami Fouad')] }),
          }),
        ]),
    });

    const [item] = await screen.findAllByRole('article');
    expect(within(item).getByText('Voided')).toBeInTheDocument();
    expect(within(item).getByText('Patient reported a problem')).toBeInTheDocument();
    expect(within(item).getByText('Influenza')).toBeInTheDocument();
    expect(within(item).getAllByText('Wrong file')).toHaveLength(1);
    expect(within(item).getByRole('button', { name: /^Reply/ })).toBeInTheDocument();
  });

  it('Reply sends to the reported version, once, and reloads the list', async () => {
    let lists = 0;
    let release: () => void = () => undefined;
    const reply = answer(1, 'REPLY', 'We are checking', 'Dr. Mona Adel');
    const path = '/api/v1/visits/13/dispute/responses';
    const { fetchMock } = openFile(['DOCTOR'], {
      [VISITS]: () =>
        json(200, [
          visit(12, 'Influenza', {
            review: report(),
            amendments: [
              {
                ...CORRECTION,
                review: report({ reason: 'OTHER', detail: 'Another name is on it', answers: ++lists === 1 ? [] : [reply] }),
              },
            ],
          }),
        ]),
      [path]: () =>
        new Promise<Response>((resolve) => {
          release = () => resolve(json(201, reply));
        }),
    });

    // One Reply for each report, told apart by the version's date.
    const [original, correction] = await screen.findAllByRole('button', { name: /^Reply/ });
    const minute = (iso: string) =>
      new Intl.DateTimeFormat('en-GB', { dateStyle: 'medium', timeStyle: 'short' }).format(new Date(iso));
    expect(original).toHaveAccessibleName(`Reply ${minute('2026-12-18T10:00:00+02:00')}`);
    expect(correction).toHaveAccessibleName(`Reply ${minute(CORRECTION.created_at)}`);
    await userEvent.click(correction);

    const dialog = within(screen.getByRole('dialog', { name: 'Reply to the report' }));
    const field = dialog.getByLabelText('Your reply');
    // It says which report this answers, also by ear: a reply can't be taken back.
    // The patient's "that day" is the visit's day, not the day the correction was written.
    expect(field).toHaveAccessibleDescription(
      `${minute(CORRECTION.visit_datetime)} Correction ${minute(CORRECTION.created_at)} Something else Another name is on it The patient reads this in the portal, and you can't change it later.`,
    );
    expect(dialog.getByText('Another name is on it').tagName).toBe('BDI');
    expect(field).toHaveAttribute('maxlength', '1000');
    const send = dialog.getByRole('button', { name: 'Send the reply' });
    expect(send).toBeDisabled();
    await userEvent.type(field, '  {Enter} ');
    expect(send).toBeDisabled();
    await userEvent.type(field, 'We are checking');
    await userEvent.click(send);
    await userEvent.click(send);

    expect(send).toBeDisabled();
    expect(dialog.getByRole('button', { name: 'Cancel' })).toBeDisabled();
    await userEvent.keyboard('{Escape}');
    expect(screen.getByRole('dialog')).toBeInTheDocument();
    expect(requestsTo(fetchMock, path)).toHaveLength(1);
    expect(JSON.parse(requestsTo(fetchMock, path)[0].body as string)).toEqual({ body: 'We are checking' });

    release();
    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
    expect(await screen.findByText('We are checking')).toBeInTheDocument();
    expect(requestsTo(fetchMock, VISITS)).toHaveLength(2);
  });

  it.each([
    ['INTERNAL_ERROR', 500, 'Something went wrong. Try again in a moment.'],
    ['OWN_REPORT', 409, 'You made this report as a patient, so a colleague has to answer it.'],
  ])('a reply refused with %s keeps the text and shows its line', async (code, status, line) => {
    openFile(['DOCTOR'], {
      [VISITS]: () => json(200, [visit(12, 'Influenza', { review: report() })]),
      '/api/v1/visits/12/dispute/responses': () => json(status, { status, code }),
    });

    await userEvent.click(await screen.findByRole('button', { name: /^Reply/ }));
    const dialog = within(screen.getByRole('dialog'));
    await userEvent.type(dialog.getByLabelText('Your reply'), 'We are checking');
    await userEvent.click(dialog.getByRole('button', { name: 'Send the reply' }));

    expect(await dialog.findByRole('alert')).toHaveTextContent(line);
    expect(dialog.getByLabelText('Your reply')).toHaveValue('We are checking');
    expect(dialog.getByRole('button', { name: 'Send the reply' })).toBeEnabled();
  });

  it('says who can read the reason in Arabic', async () => {
    openFile(['DOCTOR'], { [VISITS]: () => json(200, [visit(12, 'Influenza')]) }, 'ar');

    await userEvent.click(await screen.findByRole('button', { name: 'صحّح' }));

    expect(screen.getByLabelText('سبب التصحيح')).toHaveAccessibleDescription(
      'المريض يقدر يقرا السبب ده في البوابة. والمسؤول كمان، لو المريض بلّغ عن مشكلة. متكتبش التشخيص هنا.',
    );
  });

  it('shows a report and its reply dialog in Arabic', async () => {
    openFile(['DOCTOR'], { [VISITS]: () => json(200, [visit(12, 'Influenza', { voided: VOIDED, review: report() })]) }, 'ar');

    expect(await screen.findByText('المريض بلّغ عن مشكلة')).toBeInTheDocument();
    expect(screen.getByText('مكانش في العيادة اليوم ده')).toBeInTheDocument();
    expect(screen.getByText('اتلغت')).toBeInTheDocument();
    await userEvent.click(screen.getByRole('button', { name: /^رد/ }));
    const dialog = within(screen.getByRole('dialog', { name: 'رد على البلاغ' }));
    const day = new Intl.DateTimeFormat('ar-EG', { dateStyle: 'medium', timeStyle: 'short' });
    expect(dialog.getByLabelText('ردك')).toHaveAccessibleDescription(
      `${day.format(new Date('2026-12-18T10:00:00+02:00'))} اتلغت مكانش في العيادة اليوم ده المريض هيقرا ده في البوابة، ومش هتقدر تغيّره بعدين.`,
    );
    expect(dialog.getByRole('button', { name: 'ابعت الرد' })).toBeDisabled();
  });

  it.each([
    ['a voided original with a standing correction', { voided: VOIDED, amendments: [CORRECTION] }, 13, 'Influenza A'],
    [
      'a voided last correction',
      { amendments: [CORRECTION, { ...CORRECTION, id: 14, diagnosis: 'Influenza B', voided: VOIDED }] },
      12,
      'Influenza A',
    ],
  ])('Correct works on the version that stands: %s', async (_name, extra, target, text) => {
    const path = `/api/v1/visits/${target}/amend`;
    const { fetchMock } = openFile(['DOCTOR'], {
      [VISITS]: () => json(200, [visit(12, 'Influenza', extra)]),
      [path]: () => json(201, visit(15, 'Cold', { amends_visit_id: target, amendment_reason: 'Typo' })),
    });

    await userEvent.click(await screen.findByRole('button', { name: 'Correct' }));
    const dialog = within(screen.getByRole('dialog'));
    expect(dialog.getByLabelText('Diagnosis')).toHaveValue(text);
    await userEvent.type(dialog.getByLabelText('Reason for the correction'), 'Typo');
    await userEvent.click(dialog.getByRole('button', { name: 'Save' }));

    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
    expect(requestsTo(fetchMock, path)).toHaveLength(1);
  });

  it('has no Correct button when every version is voided', async () => {
    openFile(['DOCTOR'], {
      [VISITS]: () => json(200, [visit(12, 'Influenza', { voided: VOIDED, amendments: [{ ...CORRECTION, voided: VOIDED }] })]),
    });

    const [item] = await screen.findAllByRole('article');
    expect(within(item).getAllByText('Voided')).toHaveLength(2);
    expect(within(item).queryByRole('button', { name: 'Correct' })).not.toBeInTheDocument();
  });
});

describe('standing', () => {
  const voided = { reason: 'Wrong file', voidedAt: '2026-12-20T09:00:00Z' };
  const version = (id: number, isVoided = false) => ({ id, voided: isVoided ? voided : null });
  /** Only the ids and the voids matter here. */
  const of = (original: boolean, ...amendments: ReturnType<typeof version>[]) =>
    ({ ...version(12, original), amendments }) as unknown as Visit;

  it.each([
    ['a visit with no correction', of(false), 12, 12],
    ['the newest correction', of(false, version(13), version(14)), 12, 14],
    ['a voided last correction', of(false, version(13), version(14, true)), 12, 13],
    ['every correction voided', of(false, version(13, true)), 12, 12],
    ['a voided original with standing corrections', of(true, version(13), version(14)), 14, 14],
    ['a voided original and a voided last correction', of(true, version(13), version(14, true)), 13, 13],
  ])('%s', (_name, v, target, textOf) => {
    expect(standing(v)).toMatchObject({ target, text: { id: textOf } });
  });

  it('is nothing when every version is voided', () => {
    expect(standing(of(true))).toBeNull();
    expect(standing(of(true, version(13, true)))).toBeNull();
  });
});

// LIC-1 to 3: the server refuses what a doctor writes before their licence is verified.
describe('a doctor whose licence is not verified', () => {
  const LICENCE = '/api/v1/me/licence';
  const pending = () => json(200, { status: 'PENDING', syndicate: 'DOCTORS', number: '204417', sent_at: '2026-12-24T10:00:00Z' });
  const BLOCKED = "You can't record or correct visits until your licence is verified.";
  const list = { [VISITS]: () => json(200, [visit(12, 'Influenza', { review: report() })]) };

  it('reads the visits, and is told why nothing can be written', async () => {
    openFile(['DOCTOR'], { ...list, [LICENCE]: pending });
    expect(await screen.findByText('Influenza')).toBeInTheDocument();
    expect(visitsPanel().getByText(BLOCKED)).toBeInTheDocument();
    for (const name of ['Record visit', 'Correct', /^Reply/]) {
      expect(visitsPanel().queryByRole('button', { name })).not.toBeInTheDocument();
    }
    expect(visitsPanel().getByRole('link', { name: /^Print/ })).toBeInTheDocument();
  });

  it('is told so in Arabic', async () => {
    openFile(['DOCTOR'], { ...list, [LICENCE]: pending }, 'ar');
    expect(await screen.findByText('ماتقدرش تسجّل أو تصحّح زيارات قبل ما ترخيصك يتوثّق.')).toBeInTheDocument();
  });

  it('is not told to use a button that is not there', async () => {
    openFile(['DOCTOR'], { [VISITS]: () => json(200, []), [LICENCE]: pending });
    expect(await screen.findByText('No visits yet')).toBeInTheDocument();
    expect(screen.queryByText('Record the first visit with the button above.')).not.toBeInTheDocument();
  });

  it('still replies as an administrator, when they are one', async () => {
    openFile(['ADMIN', 'DOCTOR'], { ...list, [LICENCE]: pending });
    await screen.findByText('Influenza');
    expect(visitsPanel().getByRole('button', { name: /^Reply/ })).toBeInTheDocument();
    expect(visitsPanel().queryByRole('button', { name: 'Record visit' })).not.toBeInTheDocument();
  });

  it('keeps every button when the licence cannot be read', async () => {
    openFile(['DOCTOR'], { ...list, [LICENCE]: () => json(500, { code: 'INTERNAL' }) });
    await screen.findByText('Influenza');
    for (const name of ['Record visit', 'Correct', /^Reply/]) {
      expect(visitsPanel().getByRole('button', { name })).toBeInTheDocument();
    }
    expect(screen.queryByText(BLOCKED)).not.toBeInTheDocument();
  });

  // Review Focus 2: the verification is withdrawn while they type.
  it.each([
    ['en', 'Record visit', 'Diagnosis', 'Notes', 'Save', "Not saved. Your licence isn't verified now. Copy what you wrote before you close this.", "You can't record visits now."],
    ['ar', 'سجّل زيارة', 'التشخيص', 'ملاحظات', 'حفظ', 'ماتسجّلش. ترخيصك مش موثّق دلوقتي. انسخ اللي كتبته قبل ما تقفل.', 'مش هتقدر تسجّل زيارات دلوقتي.'],
  ] as const)('aRefusedSave_keepsTheText, in %s', async (locale, record, diagnosis, notes, save, refused, strip) => {
    let withdrawn = false;
    openFile(['DOCTOR'], {
      [LICENCE]: () => json(200, withdrawn ? { status: 'WITHDRAWN', reason: 'x' } : { status: 'VERIFIED' }),
      [VISITS]: (_body, init) => (init.method === 'POST' ? json(403, { code: 'DOCTOR_NOT_VERIFIED' }) : json(200, [])),
    }, locale);
    await userEvent.click(await screen.findByRole('button', { name: record }));
    const dialog = within(screen.getByRole('dialog'));
    await userEvent.type(dialog.getByLabelText(diagnosis), 'Concussion');
    await userEvent.type(dialog.getByLabelText(notes), 'Rest for a week');
    withdrawn = true;
    await userEvent.click(dialog.getByRole('button', { name: save }));

    expect(await dialog.findByRole('alert')).toHaveTextContent(refused);
    expect(await screen.findByText(strip, { exact: false })).toBeInTheDocument();
    expect(dialog.getByLabelText(diagnosis)).toHaveValue('Concussion');
    expect(dialog.getByLabelText(notes)).toHaveValue('Rest for a week');
  });

  it.each([
    ['a correction', 'Correct', 'Reason', '/api/v1/visits/12/amend'],
    ['a reply', /^Reply/, 'Your reply', '/api/v1/visits/12/dispute/responses'],
  ] as const)('keeps what they typed for %s', async (_, open, label, path) => {
    openFile(['DOCTOR'], { ...list, [path]: () => json(403, { code: 'DOCTOR_NOT_VERIFIED' }) });
    await userEvent.click(await screen.findByRole('button', { name: open }));
    const dialog = within(screen.getByRole('dialog'));
    const box = dialog.getByRole('textbox', { name: new RegExp(label, 'i') });
    await userEvent.type(box, 'Typed words');
    await userEvent.click(dialog.getByRole('button', { name: /^(Save|Send)/ }));
    expect(await dialog.findByRole('alert')).toHaveTextContent("Not saved. Your licence isn't verified now.");
    expect(box).toHaveValue('Typed words');
  });
});
