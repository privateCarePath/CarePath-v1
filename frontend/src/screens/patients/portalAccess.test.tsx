import { fireEvent, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, describe, expect, it, vi } from 'vitest';
import type { Locale } from '../../i18n/I18n';
import { STAFF_FACILITY_KEY } from '../../state/staffSession';
import { backend, json, requestsTo, type Handler } from '../../test-backend';
import { renderAt } from '../../test-utils';

const ACCESS = '/api/v1/patients/41/portal-access';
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
    ...extra,
  };
}
const NOT_VERIFIED = { identity_verified: false, identity_verified_at: null, identity_verified_clinic: null };
const outcome = (value: string, extra: Record<string, unknown> = {}) =>
  json(200, { outcome: value, setup_link: null, expires_at: null, masked_email: null, ...extra });
const refusal = (status: number, code: string) => json(status, { status, error: 'x', message: 'x', code });

const isPost = (init: RequestInit) => init.method === 'POST';

function openFile(staffTypes: string[], handlers: Record<string, Handler> = {}, locale: Locale = 'en') {
  localStorage.setItem(STAFF_FACILITY_KEY, JSON.stringify({ id: 3, name: 'Nile', type: 'CLINIC', address: 'Giza' }));
  const fetchMock = backend({
    '/api/v1/auth/refresh': () => json(200, { access_token: jwt(staffTypes), expires_in: 900 }),
    '/api/v1/clinic/status': () => json(200, { verification_status: 'VERIFIED', created_at: '2026-11-01T09:00:00Z' }),
    '/api/v1/users/7': () => json(200, { id: 7, facility_id: 3, full_name: 'Nada', email: 'n@nile.test', active: true }),
    '/api/v1/patients/41': () => json(200, PATIENT),
    '/api/v1/patients/41/visits': () => json(200, []),
    [ACCESS]: () => json(200, state('NONE', NOT_VERIFIED)),
    ...handlers,
  });
  return { fetchMock, view: renderAt('/staff/patients/41', { live: true, locale }) };
}

const panel = () => screen.findByRole('region', { name: 'Portal access' });
const stateLine = () => document.querySelector('.portal-state');
const sent = (fetchMock: ReturnType<typeof backend>, path = ACCESS) =>
  requestsTo(fetchMock, path).filter(isPost).map((r) => JSON.parse(r.body as string));

/** Opens the dialog and types the number on the card. */
async function typeCard(button = 'Give portal access') {
  await userEvent.click(await within(await panel()).findByRole('button', { name: button }));
  const dialog = within(screen.getByRole('dialog'));
  await userEvent.type(dialog.getByLabelText("Type the number on the patient's ID card"), NID);
  await userEvent.click(dialog.getByRole('button', { name: 'Check the card' }));
  return dialog;
}

afterEach(() => vi.restoreAllMocks());

describe('portal access on the patient file', () => {
  it('reception gives access and sees the link once', async () => {
    let given = false;
    const { fetchMock, view } = openFile(['RECEPTIONIST'], {
      [ACCESS]: (_body, init) => {
        if (!isPost(init)) {
          return json(200, given ? state('SETUP_LINK_GIVEN', { setup_link_expires_at: '2099-12-26T09:00:00Z' }) : state('NONE', NOT_VERIFIED));
        }
        given = true;
        return outcome('SETUP_LINK', { setup_link: LINK, expires_at: '2099-12-26T09:00:00Z' });
      },
    });
    expect(await within(await panel()).findByText('ID not verified')).toBeInTheDocument();
    expect(within(await panel()).getByText('No portal access')).toBeInTheDocument();

    const dialog = await typeCard();
    expect(await dialog.findByDisplayValue(LINK)).toBeInTheDocument();
    expect(dialog.getByText(/It works once, for 72 hours, and won't be shown again/)).toBeInTheDocument();
    expect(dialog.getByRole('button', { name: 'Copy link' })).toBeInTheDocument();
    expect(dialog.queryByText(/disconnects the patient's other clinics/)).not.toBeInTheDocument();
    expect(sent(fetchMock)).toEqual([{ national_id: NID }]);

    await userEvent.click(dialog.getByRole('button', { name: 'Done' }));
    await waitFor(() => expect(stateLine()).toHaveTextContent('Setup link given, not used yet. It expires 26 December 2099.'));
    expect(document.body.innerHTML).not.toContain('one-time-secret');
    expect(document.body.innerHTML).not.toContain(NID);
    expect(view.path()).toBe('/staff/patients/41');
    expect(fetchMock.mock.calls.some(([url]) => String(url).includes(NID))).toBe(false);
  });

  it('copies the link', async () => {
    openFile(['RECEPTIONIST'], {
      [ACCESS]: (_b, init) =>
        isPost(init) ? outcome('SETUP_LINK', { setup_link: LINK, expires_at: '2099-12-26T09:00:00Z' }) : json(200, state('NONE')),
    });
    const dialog = await typeCard();
    const copy = await dialog.findByRole('button', { name: 'Copy link' });
    const write = vi.fn(async () => undefined);
    Object.defineProperty(navigator, 'clipboard', { value: { writeText: write }, configurable: true });
    fireEvent.click(copy);
    expect(write).toHaveBeenCalledWith(LINK);
    expect(await dialog.findByText('Copied.')).toBeInTheDocument();
  });

  it('links an account the patient recognises, with no link shown', async () => {
    const { fetchMock } = openFile(['RECEPTIONIST'], {
      [ACCESS]: (body, init) =>
        !isPost(init)
          ? json(200, state('NONE'))
          : body?.account_choice
            ? outcome('LINKED')
            : outcome('CONFIRM_ACCOUNT', { masked_email: 'm•••@gmail.com' }),
    });
    const dialog = await typeCard();
    expect(await dialog.findByText('m•••@gmail.com')).toBeInTheDocument();
    await userEvent.click(dialog.getByRole('button', { name: 'Yes, link it' }));

    expect(await dialog.findByText('Linked. The patient will now see visits from this clinic.')).toBeInTheDocument();
    expect(dialog.queryByRole('button', { name: 'Copy link' })).not.toBeInTheDocument();
    expect(sent(fetchMock)).toEqual([{ national_id: NID }, { national_id: NID, account_choice: 'LINK_EXISTING' }]);
  });

  it('gives a new link when the account is not theirs or the password is forgotten, and warns first', async () => {
    const { fetchMock } = openFile(['RECEPTIONIST'], {
      [ACCESS]: (body, init) =>
        !isPost(init)
          ? json(200, state('NONE'))
          : body?.account_choice
            ? outcome('SETUP_LINK', { setup_link: LINK, expires_at: '2099-12-26T09:00:00Z' })
            : outcome('CONFIRM_ACCOUNT', { masked_email: 'm•••@gmail.com' }),
    });
    const warning = "Using this link disconnects the patient's other clinics until each links them again.";
    const dialog = await typeCard();
    await userEvent.click(await dialog.findByRole('button', { name: 'No, or password forgotten' }));

    expect(await dialog.findByDisplayValue(LINK)).toBeInTheDocument();
    expect(dialog.getByText(warning)).toBeInTheDocument();
    expect(sent(fetchMock).at(-1)).toEqual({ national_id: NID, account_choice: 'NEW_SETUP_LINK' });
  });

  it('warns on a new link for a patient this clinic already linked', async () => {
    openFile(['RECEPTIONIST'], { [ACCESS]: () => json(200, state('LINKED')) });
    expect(await within(await panel()).findByText('Portal access active')).toBeInTheDocument();
    await userEvent.click(within(await panel()).getByRole('button', { name: 'New setup link' }));
    expect(within(screen.getByRole('dialog')).getByText(/disconnects the patient's other clinics/)).toBeInTheDocument();
  });

  it.each([
    ['NATIONAL_ID_MISMATCH', 409, "This card doesn't match the patient's file. Check that you opened the right file."],
    ['NATIONAL_ID_IN_USE', 409, 'This ID number is already registered to another person.'],
    ['NATIONAL_ID_INVALID', 400, 'This is not a valid national ID number.'],
    ['IDENTITY_CHECK_RATE_LIMITED', 429, 'Too many ID checks. Wait a few minutes and try again.'],
    ['PORTAL_NEEDS_NATIONAL_ID', 409, "Portal access needs an Egyptian national ID card. It isn't available for passport patients yet."],
  ])('a refused check (%s) shows why and keeps the dialog open', async (code, status, message) => {
    openFile(['RECEPTIONIST'], {
      [ACCESS]: (_b, init) => (isPost(init) ? refusal(status, code) : json(200, state('NONE', NOT_VERIFIED))),
    });
    const dialog = await typeCard();
    expect(await dialog.findByRole('alert')).toHaveTextContent(message);
    expect(dialog.getByLabelText("Type the number on the patient's ID card")).toBeEnabled();
  });

  it('a mistyped number is caught before anything is sent', async () => {
    const { fetchMock } = openFile(['RECEPTIONIST']);
    await userEvent.click(await within(await panel()).findByRole('button', { name: 'Give portal access' }));
    const dialog = within(screen.getByRole('dialog'));
    await userEvent.type(dialog.getByLabelText("Type the number on the patient's ID card"), '123');
    await userEvent.click(dialog.getByRole('button', { name: 'Check the card' }));
    expect(await dialog.findByText('This is not a valid national ID number.')).toBeInTheDocument();
    expect(sent(fetchMock)).toEqual([]);
  });

  it('the card number is gone when the dialog opens again', async () => {
    openFile(['RECEPTIONIST']);
    await userEvent.click(await within(await panel()).findByRole('button', { name: 'Give portal access' }));
    const label = "Type the number on the patient's ID card";
    await userEvent.type(screen.getByLabelText(label), NID);
    await userEvent.click(within(screen.getByRole('dialog')).getByRole('button', { name: 'Cancel' }));
    await userEvent.click(within(await panel()).getByRole('button', { name: 'Give portal access' }));
    expect(screen.getByLabelText(label)).toHaveValue('');
  });

  it('a doctor sees the badge and the state, and no buttons', async () => {
    openFile(['DOCTOR'], { [ACCESS]: () => json(200, state('LINKED')) });
    const region = within(await panel());
    expect(await region.findByText('Portal access active')).toBeInTheDocument();
    expect(region.getByText(/ID verified/)).toHaveTextContent('ID verified · عيادة النيل · 20 December 2026');
    expect(region.getByText('عيادة النيل').tagName).toBe('BDI');
    expect(region.queryByRole('button')).not.toBeInTheDocument();
  });

  it('names the dialog after the button that opened it', async () => {
    openFile(['RECEPTIONIST'], { [ACCESS]: () => json(200, state('SETUP_LINK_GIVEN', { setup_link_expires_at: '2099-12-26T09:00:00Z' })) });
    await userEvent.click(await within(await panel()).findByRole('button', { name: 'New setup link' }));
    expect(screen.getByRole('dialog', { name: 'New setup link' })).toBeInTheDocument();
  });

  it('says when a setup link has expired', async () => {
    openFile(['NURSE'], { [ACCESS]: () => json(200, state('SETUP_LINK_GIVEN', { setup_link_expires_at: '2026-12-01T09:00:00Z' })) });
    await panel();
    await waitFor(() => expect(stateLine()).toHaveTextContent('The setup link expired on 1 December 2026.'));
  });

  it('only an administrator removes access, and must say why', async () => {
    const reception = openFile(['RECEPTIONIST'], { [ACCESS]: () => json(200, state('LINKED')) });
    expect(await within(await panel()).findByRole('button', { name: 'New setup link' })).toBeInTheDocument();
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
    openFile(['RECEPTIONIST'], { [ACCESS]: () => json(200, state('LINKED')) }, 'ar');
    const region = within(await screen.findByRole('region', { name: 'دخول بوابة المريض' }));
    expect(await region.findByText(/الهوية متأكدة/)).toHaveTextContent('عيادة النيل');
    expect(region.getByRole('button', { name: 'رابط تفعيل جديد' })).toBeInTheDocument();
  });
});
