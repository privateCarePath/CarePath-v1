import { fireEvent, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, describe, expect, it, vi } from 'vitest';
import type { Locale } from '../../i18n/I18n';
import { STAFF_FACILITY_KEY } from '../../state/staffSession';
import { backend, json, requestsTo, type Handler } from '../../test-backend';
import { renderAt } from '../../test-utils';

const { toCanvas } = vi.hoisted(() => ({ toCanvas: vi.fn(async () => undefined) }));
vi.mock('qrcode', () => ({ default: { toCanvas }, toCanvas }));

const ACCESS = '/api/v1/patients/41/portal-access';
const CHECK = `${ACCESS}/card-check`;
const GIVE = `${ACCESS}/setup-link`;
const UNLINK = `${ACCESS}/unlink`;
const NID = '29001150100017';
const LINK = 'https://app.test/portal/setup#token=one-time-secret';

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
  phone: '01001234567',
  created_at: '2026-12-17T10:00:00Z',
};

function state(access: string, extra: Record<string, unknown> = {}) {
  return {
    identity_verified: true,
    identity_verified_at: '2026-12-20T09:00:00Z',
    identity_verified_clinic: 'عيادة النيل',
    access,
    setup_link_expires_at: null,
    card_checked_until: null,
    ...extra,
  };
}
const NOT_VERIFIED = { identity_verified: false, identity_verified_at: null, identity_verified_clinic: null };
/** Good for a doctor: the desk's check runs out far in the future. */
const CHECKED = { card_checked_until: '2099-12-24T09:30:00Z' };
const linkGiven = () => json(200, { setup_link: LINK, expires_at: '2099-12-26T09:00:00Z' });
const refusal = (status: number, code: string) => json(status, { status, error: 'x', message: 'x', code });


function openFile(staffTypes: string[], handlers: Record<string, Handler> = {}, locale: Locale = 'en') {
  localStorage.setItem(STAFF_FACILITY_KEY, JSON.stringify({ id: 3, name: 'Nile', type: 'CLINIC', address: 'Giza' }));
  const fetchMock = backend({
    '/api/v1/auth/refresh': () => json(200, { access_token: jwt(staffTypes), expires_in: 900 }),
    '/api/v1/clinic/disputes/count': () => json(200, { unanswered: 0 }),
    '/api/v1/clinic/status': () => json(200, { verification_status: 'VERIFIED', created_at: '2026-11-01T09:00:00Z' }),
    '/api/v1/users/7': () => json(200, { id: 7, facility_id: 3, full_name: 'Nada', email: 'n@nile.test', active: true }),
    '/api/v1/me/licence': () => json(200, { status: 'VERIFIED' }),
    '/api/v1/patients/41': () => json(200, PATIENT),
    '/api/v1/patients/41/visits': () => json(200, []),
    '/api/v1/patients/41/allergies': () => json(200, { state: 'NOT_RECORDED', allergies: [], earlier: [], earlier_total: 0 }),
    [ACCESS]: () => json(200, state('NONE', NOT_VERIFIED)),
    ...handlers,
  });
  return { fetchMock, view: renderAt('/staff/patients/41', { live: true, locale }) };
}

const panel = () => screen.findByRole('region', { name: 'Portal access' });
const stateLine = () => document.querySelector('.portal-state');
const sent = (fetchMock: ReturnType<typeof backend>, path: string) =>
  requestsTo(fetchMock, path).map((r) => JSON.parse(r.body as string));

/** Opens the dialog and types the number on the card. */
async function typeCard() {
  await userEvent.click(await within(await panel()).findByRole('button', { name: 'Check ID card' }));
  const dialog = within(screen.getByRole('dialog'));
  await userEvent.type(dialog.getByLabelText("Type the number on the patient's ID card"), NID);
  await userEvent.click(dialog.getByRole('button', { name: 'Check the card' }));
  return dialog;
}

afterEach(() => {
  vi.restoreAllMocks();
  toCanvas.mockClear();
});

describe('portal access on the patient file', () => {
  it('reception checks the card and never sees a link', async () => {
    let checked = false;
    const { fetchMock, view } = openFile(['RECEPTIONIST'], {
      [ACCESS]: () => json(200, checked ? state('NONE', CHECKED) : state('NONE', NOT_VERIFIED)),
      [CHECK]: () => {
        checked = true;
        return json(200, state('NONE', CHECKED));
      },
    });
    expect(await within(await panel()).findByText('ID not verified')).toBeInTheDocument();
    expect(within(await panel()).getByText('No portal access')).toBeInTheDocument();

    const dialog = await typeCard();
    expect(await dialog.findByText('The card matches. The doctor can now give the patient their link.')).toBeInTheDocument();
    expect(dialog.queryByRole('textbox')).not.toBeInTheDocument();
    expect(sent(fetchMock, CHECK)).toEqual([{ national_id: NID }]);

    await userEvent.click(dialog.getByRole('button', { name: 'Done' }));
    expect(
      await within(await panel()).findByText('Card checked. A doctor can give the link until 24 December 2099 at 11:30.'),
    ).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Give portal link' })).not.toBeInTheDocument();
    expect(document.body.innerHTML).not.toContain('token=');
    expect(document.body.innerHTML).not.toContain(NID);
    expect(requestsTo(fetchMock, GIVE)).toEqual([]);
    expect(view.path()).toBe('/staff/patients/41');
    expect(fetchMock.mock.calls.some(([url]) => String(url).includes(NID))).toBe(false);
  });

  it('a doctor gives the link once, on the screen in front of the patient', async () => {
    let given = false;
    const { fetchMock } = openFile(['DOCTOR'], {
      [ACCESS]: () =>
        json(200, given ? state('SETUP_LINK_GIVEN', { ...CHECKED, setup_link_expires_at: '2099-12-26T09:00:00Z' }) : state('NONE', CHECKED)),
      [GIVE]: () => {
        given = true;
        return linkGiven();
      },
    });
    const region = within(await panel());
    expect(await region.findByText(/Card checked\. A doctor can give the link until/)).toBeInTheDocument();
    expect(region.queryByRole('button', { name: 'Check ID card' })).not.toBeInTheDocument();

    await userEvent.click(region.getByRole('button', { name: 'Give portal link' }));
    const dialog = within(screen.getByRole('dialog', { name: 'Give portal link' }));
    expect(dialog.getByText('Do this with the patient in front of you. A new link cancels the last one.')).toBeInTheDocument();
    expect(requestsTo(fetchMock, GIVE)).toEqual([]);

    await userEvent.dblClick(dialog.getByRole('button', { name: 'Show the link' }));
    expect(await dialog.findByDisplayValue(LINK)).toBeInTheDocument();
    expect(requestsTo(fetchMock, GIVE)).toHaveLength(1);
    expect(requestsTo(fetchMock, GIVE)[0].body).toBeUndefined();
    const qr = dialog.getByRole('img', { name: "The patient can scan this with their phone's camera." });
    await waitFor(() => expect(toCanvas).toHaveBeenCalledWith(qr, LINK, expect.anything()));
    expect(dialog.getByText(/It works once, for 72 hours, and won't be shown again/)).toBeInTheDocument();
    expect(dialog.getByText(/A new password disconnects their other clinics/)).toBeInTheDocument();
    expect(dialog.getByText('Works until 26 December 2099.')).toBeInTheDocument();

    await userEvent.click(dialog.getByRole('button', { name: 'Done' }));
    await waitFor(() => expect(stateLine()).toHaveTextContent('Setup link given, not used yet. It expires 26 December 2099.'));
    expect(document.body.innerHTML).not.toContain('one-time-secret');
  });

  it('the link still shows when the QR code cannot be drawn', async () => {
    toCanvas.mockRejectedValueOnce(new Error('chunk is gone'));
    openFile(['DOCTOR'], { [ACCESS]: () => json(200, state('NONE', CHECKED)), [GIVE]: linkGiven });
    await userEvent.click(await within(await panel()).findByRole('button', { name: 'Give portal link' }));
    const dialog = within(screen.getByRole('dialog'));
    await userEvent.click(dialog.getByRole('button', { name: 'Show the link' }));
    expect(await dialog.findByDisplayValue(LINK)).toBeInTheDocument();
    await waitFor(() => expect(dialog.queryByRole('img')).not.toBeInTheDocument());
  });

  it('copies the link', async () => {
    openFile(['DOCTOR'], { [ACCESS]: () => json(200, state('LINKED', CHECKED)), [GIVE]: linkGiven });
    await userEvent.click(await within(await panel()).findByRole('button', { name: 'Give portal link' }));
    const dialog = within(screen.getByRole('dialog'));
    await userEvent.click(dialog.getByRole('button', { name: 'Show the link' }));
    const copy = await dialog.findByRole('button', { name: 'Copy link' });
    const write = vi.fn(async () => undefined);
    Object.defineProperty(navigator, 'clipboard', { value: { writeText: write }, configurable: true });
    fireEvent.click(copy);
    expect(write).toHaveBeenCalledWith(LINK);
    expect(await dialog.findByText('Copied.')).toBeInTheDocument();
  });

  it.each([null, '2026-12-01T09:00:00Z'])('a doctor without a good check reads what to do (%s)', async (until) => {
    openFile(['DOCTOR'], { [ACCESS]: () => json(200, state('LINKED', { card_checked_until: until })) });
    const region = within(await panel());
    expect(await region.findByText("To give a link, reception checks the patient's ID card first.")).toBeInTheDocument();
    expect(region.getByText('Portal access active')).toBeInTheDocument();
    expect(region.queryByText(/Card checked/)).not.toBeInTheDocument();
    expect(region.queryByRole('button')).not.toBeInTheDocument();
  });

  it('a check that ran out while the page was open says so, and closing reloads the panel', async () => {
    let calls = 0;
    openFile(['DOCTOR'], {
      [ACCESS]: () => json(200, state('NONE', ++calls === 1 ? CHECKED : {})),
      [GIVE]: () => refusal(409, 'PORTAL_CARD_CHECK_NEEDED'),
    });
    await userEvent.click(await within(await panel()).findByRole('button', { name: 'Give portal link' }));
    const dialog = within(screen.getByRole('dialog'));
    await userEvent.click(dialog.getByRole('button', { name: 'Show the link' }));
    expect(await dialog.findByRole('alert')).toHaveTextContent(
      "The card check has run out or didn't match. Ask reception to check the card again.",
    );
    expect(dialog.queryByRole('img')).not.toBeInTheDocument();
    await userEvent.click(dialog.getByRole('button', { name: 'Cancel' }));
    expect(await within(await panel()).findByText("To give a link, reception checks the patient's ID card first.")).toBeInTheDocument();
  });

  it('an owner who is also the doctor has both buttons', async () => {
    openFile(['ADMIN', 'DOCTOR'], { [ACCESS]: () => json(200, state('NONE', CHECKED)) });
    const region = within(await panel());
    expect(await region.findByRole('button', { name: 'Check ID card' })).toBeInTheDocument();
    expect(region.getByRole('button', { name: 'Give portal link' })).toBeInTheDocument();
  });

  it.each([
    ['NATIONAL_ID_MISMATCH', 409, "This card doesn't match the patient's file. Check that you opened the right file."],
    ['NATIONAL_ID_IN_USE', 409, 'This ID number is already registered to another person.'],
    ['NATIONAL_ID_INVALID', 400, 'This is not a valid national ID number.'],
    ['IDENTITY_CHECK_RATE_LIMITED', 429, 'Too many ID checks. Wait a few minutes and try again.'],
    ['PORTAL_NEEDS_NATIONAL_ID', 409, "Portal access needs an Egyptian national ID card. It isn't available for passport patients yet."],
  ])('a refused check (%s) shows why and keeps the dialog open', async (code, status, message) => {
    openFile(['RECEPTIONIST'], {
      [CHECK]: () => refusal(status, code),
    });
    const dialog = await typeCard();
    expect(await dialog.findByRole('alert')).toHaveTextContent(message);
    expect(dialog.getByLabelText("Type the number on the patient's ID card")).toBeEnabled();
  });

  it('a mistyped number is caught before anything is sent', async () => {
    const { fetchMock } = openFile(['RECEPTIONIST']);
    await userEvent.click(await within(await panel()).findByRole('button', { name: 'Check ID card' }));
    const dialog = within(screen.getByRole('dialog'));
    await userEvent.type(dialog.getByLabelText("Type the number on the patient's ID card"), '123');
    await userEvent.click(dialog.getByRole('button', { name: 'Check the card' }));
    expect(await dialog.findByText('This is not a valid national ID number.')).toBeInTheDocument();
    expect(requestsTo(fetchMock, CHECK)).toEqual([]);
  });

  it('the card number is gone when the dialog opens again', async () => {
    openFile(['RECEPTIONIST']);
    await userEvent.click(await within(await panel()).findByRole('button', { name: 'Check ID card' }));
    const label = "Type the number on the patient's ID card";
    await userEvent.type(screen.getByLabelText(label), NID);
    await userEvent.click(within(screen.getByRole('dialog')).getByRole('button', { name: 'Cancel' }));
    await userEvent.click(within(await panel()).getByRole('button', { name: 'Check ID card' }));
    expect(screen.getByLabelText(label)).toHaveValue('');
  });

  it('a nurse sees the badge and the state, and no buttons', async () => {
    openFile(['NURSE'], { [ACCESS]: () => json(200, state('LINKED')) });
    const region = within(await panel());
    expect(await region.findByText('Portal access active')).toBeInTheDocument();
    expect(region.getByText(/ID verified/)).toHaveTextContent('ID verified · عيادة النيل · 20 December 2026');
    expect(region.getByText('عيادة النيل').tagName).toBe('BDI');
    expect(region.queryByRole('button')).not.toBeInTheDocument();
  });

  it('a nurse sees that the card was checked, and still has no buttons', async () => {
    openFile(['NURSE'], { [ACCESS]: () => json(200, state('NONE', CHECKED)) });
    const region = within(await panel());
    expect(await region.findByText(/^Card checked\. A doctor can give the link until/)).toBeInTheDocument();
    expect(region.queryByRole('button')).not.toBeInTheDocument();
  });

  it.each([['DOCTOR'], ['RECEPTIONIST'], ['NURSE']])('a passport patient has no card to check (%s)', async (type) => {
    openFile([type], { '/api/v1/patients/41': () => json(200, { ...PATIENT, identifier_type: 'PASSPORT', passport_number: 'A123' }) });
    const region = within(await panel());
    expect(
      await region.findByText("Portal access needs an Egyptian national ID card. It isn't available for passport patients yet."),
    ).toBeInTheDocument();
    expect(region.queryByText(/reception checks/)).not.toBeInTheDocument();
    expect(region.queryByRole('button')).not.toBeInTheDocument();
  });

  it('focus moves to the result when the card matches, and stays in the dialog', async () => {
    openFile(['RECEPTIONIST'], { [CHECK]: () => json(200, state('NONE', CHECKED)) });
    const dialog = await typeCard();
    await waitFor(() => expect(dialog.getByText('The card matches. The doctor can now give the patient their link.')).toHaveFocus());
    await userEvent.tab({ shift: true });
    expect(dialog.getByRole('button', { name: 'Done' })).toHaveFocus();
  });

  it('focus moves to the instructions when the link shows', async () => {
    openFile(['DOCTOR'], { [ACCESS]: () => json(200, state('NONE', CHECKED)), [GIVE]: linkGiven });
    await userEvent.click(await within(await panel()).findByRole('button', { name: 'Give portal link' }));
    const dialog = within(screen.getByRole('dialog'));
    await userEvent.click(dialog.getByRole('button', { name: 'Show the link' }));
    await waitFor(() => expect(dialog.getByText(/^Give this link to the patient\./)).toHaveFocus());
    await userEvent.tab();
    expect(dialog.getByDisplayValue(LINK)).toHaveFocus();
  });

  it('says when a setup link has expired', async () => {
    openFile(['NURSE'], { [ACCESS]: () => json(200, state('SETUP_LINK_GIVEN', { setup_link_expires_at: '2026-12-01T09:00:00Z' })) });
    await panel();
    await waitFor(() => expect(stateLine()).toHaveTextContent('The setup link expired on 1 December 2026.'));
  });

  it('only an administrator removes access, and must say why', async () => {
    const reception = openFile(['RECEPTIONIST'], { [ACCESS]: () => json(200, state('LINKED')) });
    expect(await within(await panel()).findByRole('button', { name: 'Check ID card' })).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Remove portal access' })).not.toBeInTheDocument();
    reception.view.unmount();
    vi.restoreAllMocks();

    const { fetchMock } = openFile(['DOCTOR', 'ADMIN'], {
      [ACCESS]: () => json(200, state('LINKED')),
      [UNLINK]: () => json(200, state('NONE')),
    });
    await userEvent.click(await within(await panel()).findByRole('button', { name: 'Remove portal access' }));
    const dialog = within(screen.getByRole('dialog'));
    const confirm = dialog.getByRole('button', { name: 'Remove portal access' });
    expect(confirm).toBeDisabled();
    await userEvent.type(dialog.getByLabelText('Reason'), '   ');
    expect(confirm).toBeDisabled();
    expect(sent(fetchMock, UNLINK)).toEqual([]);

    await userEvent.type(dialog.getByLabelText('Reason'), 'Asked to leave');
    await userEvent.click(confirm);
    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
    expect(within(await panel()).getByText('No portal access')).toBeInTheDocument();
    expect(sent(fetchMock, UNLINK)).toEqual([{ reason: 'Asked to leave' }]);
  });

  it('a failed load can be tried again without losing the file', async () => {
    let calls = 0;
    openFile(['NURSE'], { [ACCESS]: () => (++calls === 1 ? refusal(500, 'INTERNAL_ERROR') : json(200, state('LINKED'))) });
    await userEvent.click(await within(await panel()).findByRole('button', { name: 'Try again' }));
    expect(await within(await panel()).findByText('Portal access active')).toBeInTheDocument();
  });

  it('reads in Arabic', async () => {
    openFile(['ADMIN', 'DOCTOR'], { [ACCESS]: () => json(200, state('LINKED', CHECKED)) }, 'ar');
    const region = within(await screen.findByRole('region', { name: 'دخول بوابة المريض' }));
    expect(await region.findByText(/الهوية متأكدة/)).toHaveTextContent('عيادة النيل');
    expect(region.getByText(/^البطاقة اتراجعت\. الدكتور يقدر يدّي الرابط لحد 24 ديسمبر 2099/)).toHaveTextContent('11:30');
    expect(region.getByRole('button', { name: 'راجع بطاقة المريض' })).toBeInTheDocument();
    expect(region.getByRole('button', { name: 'ادّي المريض رابط البوابة' })).toBeInTheDocument();
  });
});

describe('a doctor whose licence is not verified', () => {
  it('has no link to give, and is not sent to reception for a card check', async () => {
    const pending = { '/api/v1/me/licence': () => json(200, { status: 'PENDING' }) };
    const first = openFile(['DOCTOR'], { ...pending, [ACCESS]: () => json(200, state('NONE', CHECKED)) });
    expect(await within(await panel()).findByText('No portal access')).toBeInTheDocument();
    expect(within(await panel()).queryByRole('button', { name: 'Give portal link' })).not.toBeInTheDocument();
    first.view.unmount();

    openFile(['DOCTOR'], { ...pending, [ACCESS]: () => json(200, state('NONE')) });
    const region = within(await panel());
    await region.findByText('No portal access');
    expect(region.queryByText(/reception/i)).not.toBeInTheDocument();
  });

  it('is told so when the server refuses the link', async () => {
    openFile(['DOCTOR'], { [ACCESS]: () => json(200, state('NONE', CHECKED)), [GIVE]: () => refusal(403, 'DOCTOR_NOT_VERIFIED') });
    await userEvent.click(await within(await panel()).findByRole('button', { name: 'Give portal link' }));
    const dialog = within(screen.getByRole('dialog'));
    await userEvent.click(dialog.getByRole('button', { name: 'Show the link' }));
    expect(await dialog.findByRole('alert')).toHaveTextContent("Your licence isn't verified now.");
  });
});
