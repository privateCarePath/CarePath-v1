import { act, fireEvent, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import type { Locale } from '../../i18n/I18n';
import { json, requestsTo, type Handler } from '../../test-backend';
import { openAs } from '../patients/testKit';

// SER-1 and 2: everyone confirms their email once, with a code typed while signed in.

const PROFILE = '/api/v1/me/profile';
const SEND = '/api/v1/me/email-code';
const CONFIRM = '/api/v1/me/email-code/confirm';
const STRIP = 'Confirm your email so you can reset your password if you forget it.';

const ME = {
  full_name: 'Dr Hana Adel',
  email: 'hana@example.com',
  clinic_name: 'Nile Clinic',
  roles: [{ staff_type: 'DOCTOR', joined_at: '2026-12-02T10:00:00Z' }],
  email_confirmed: false as boolean | undefined,
};
const noContent = () => new Response(null, { status: 204 });

function open(path = '/staff/account', handlers: Record<string, Handler> = {}, locale: Locale = 'en') {
  return openAs(['DOCTOR'], path, { [PROFILE]: () => json(200, ME), [SEND]: noContent, [CONFIRM]: noContent, ...handlers }, locale);
}
const panel = () => screen.findByRole('region', { name: 'Confirm your email' });
const send = () => screen.getByRole('button', { name: 'Send me a code' });
const code = () => screen.getByLabelText('Code from the email');
const confirm = () => screen.getByRole('button', { name: 'Confirm' });
const type = (value: string) => fireEvent.change(code(), { target: { value } });

beforeEach(() => localStorage.clear());
afterEach(() => vi.restoreAllMocks());

describe('the strip', () => {
  it('shows on a staff page, and leads to My account', async () => {
    const { view } = open('/staff/patients');
    expect(await screen.findByText(STRIP)).toBeInTheDocument();
    await userEvent.click(screen.getByRole('link', { name: 'Confirm it' }));
    expect(view.path()).toBe('/staff/account');
    expect(await panel()).toBeInTheDocument();
  });

  it.each([
    ['the email is confirmed', () => json(200, { ...ME, email_confirmed: true })],
    ['the server sends no email', () => json(200, { ...ME, email_confirmed: undefined })],
  ])('stays away when %s, and so does the panel', async (_, profile) => {
    const { fetchMock } = open('/staff/account', { [PROFILE]: profile });
    await screen.findByText('Nile Clinic');
    await waitFor(() => expect(requestsTo(fetchMock, PROFILE)).toHaveLength(2));
    await act(async () => undefined);
    expect(screen.queryByText(STRIP)).not.toBeInTheDocument();
    expect(screen.queryByRole('region', { name: 'Confirm your email' })).not.toBeInTheDocument();
  });

  it("stays away when the profile can't be read", async () => {
    const { fetchMock } = open('/staff/patients', { [PROFILE]: () => json(500, { code: 'INTERNAL' }) });
    await waitFor(() => expect(requestsTo(fetchMock, PROFILE)).toHaveLength(1));
    await screen.findByRole('heading', { name: 'Patients' });
    expect(screen.queryByText(STRIP)).not.toBeInTheDocument();
  });

  it('is read once, not on every page', async () => {
    const { fetchMock } = open('/staff/patients');
    await screen.findByText(STRIP);
    await userEvent.click(screen.getByRole('link', { name: 'Confirm it' }));
    await panel();
    // Once for the strip, and once for My account itself.
    expect(requestsTo(fetchMock, PROFILE)).toHaveLength(2);
  });

  it('goes when My account finds the email confirmed on another device', async () => {
    let reads = 0;
    open('/staff/patients', { [PROFILE]: () => json(200, { ...ME, email_confirmed: ++reads > 1 }) });
    await screen.findByText(STRIP);
    await userEvent.click(screen.getByRole('link', { name: 'Confirm it' }));
    await screen.findByText('Nile Clinic');
    await waitFor(() => expect(screen.queryByText(STRIP)).not.toBeInTheDocument());
  });
});

describe('the panel', () => {
  it('sends a code, takes it, and is done', async () => {
    const { fetchMock } = open();
    const region = await panel();
    expect(region).toHaveTextContent("We'll send a 6-digit code to hana@example.com.");
    expect(within(region).getByText('hana@example.com')).toHaveAttribute('dir', 'ltr');
    expect(region).toHaveTextContent("Not your email? Ask your clinic's admin to invite you with the right one.");
    // A screen reader speaks what appears inside a status that was there before.
    const line = screen.getAllByRole('status')[0];
    expect(line).toBeEmptyDOMElement();

    await userEvent.click(send());
    await waitFor(() => expect(code()).toHaveFocus());
    expect(screen.getByRole('button', { name: 'Send a new code' })).toBeInTheDocument();
    expect(code()).toHaveAttribute('inputmode', 'numeric');
    expect(code()).toHaveAttribute('autocomplete', 'one-time-code');
    expect(code()).toHaveAttribute('dir', 'ltr');

    type('456123');
    await userEvent.click(confirm());
    await waitFor(() => expect(line).toHaveTextContent('Your email is confirmed.'));
    expect(JSON.parse(String(requestsTo(fetchMock, CONFIRM)[0].body))).toEqual({ code: '456123' });
    expect(screen.queryByRole('region', { name: 'Confirm your email' })).not.toBeInTheDocument();
    expect(screen.queryByText(STRIP)).not.toBeInTheDocument();
    // The button that had the focus is gone: it goes to the line that says so, not to the top of the page.
    expect(line).toHaveFocus();
  });

  it('takes Arabic digits and spaces', async () => {
    const { fetchMock } = open();
    await panel();
    type('٤٥ ٦١٢٣');
    expect(code()).toHaveValue('456123');
    await userEvent.click(confirm());
    await waitFor(() => expect(JSON.parse(String(requestsTo(fetchMock, CONFIRM)[0].body))).toEqual({ code: '456123' }));
  });

  it('asks for six digits before it sends anything', async () => {
    const { fetchMock } = open();
    await panel();
    await userEvent.click(confirm());
    expect(code()).toHaveAccessibleDescription('Required.');
    type('4561');
    await userEvent.click(confirm());
    expect(code()).toHaveAccessibleDescription('That code is wrong or has expired.');
    expect(code()).toHaveFocus();
    expect(requestsTo(fetchMock, CONFIRM)).toHaveLength(0);
  });

  it('says that a code is wrong, and keeps the box', async () => {
    open('/staff/account', { [CONFIRM]: () => json(400, { code: 'EMAIL_CODE_WRONG' }) });
    await panel();
    type('000000');
    await userEvent.click(confirm());
    await waitFor(() => expect(code()).toHaveAccessibleDescription('That code is wrong or has expired.'));
    expect(code()).toHaveFocus();
    expect(screen.getByText(STRIP)).toBeInTheDocument();
  });

  it.each([
    [503, 'EMAIL_NOT_SENT', "The email couldn't be sent. Try again in a few minutes."],
    [429, 'RATE_LIMITED', 'Too many codes. Try again in an hour.'],
    [500, 'INTERNAL', 'Something went wrong. Try again in a moment.'],
  ])('says why no code was sent (%i)', async (status, name, words) => {
    open('/staff/account', { [SEND]: () => json(status, { code: name }) });
    await panel();
    await userEvent.click(send());
    expect(await screen.findByRole('alert')).toHaveTextContent(words);
    // An earlier code may still work.
    expect(code()).toBeInTheDocument();
    expect(send()).toBeEnabled();
  });

  it('a double tap sends one code', async () => {
    let answer!: (r: Response) => void;
    const { fetchMock } = open('/staff/account', { [SEND]: () => new Promise<Response>((r) => (answer = r)) });
    await panel();
    const button = send();
    fireEvent.click(button);
    fireEvent.click(button);
    await waitFor(() => expect(requestsTo(fetchMock, SEND)).toHaveLength(1));
    await act(async () => answer(noContent()));
    expect(requestsTo(fetchMock, SEND)).toHaveLength(1);
  });

  // The email can be there before the server's answer is.
  it('keeps a code typed while the server still answers', async () => {
    let answer!: (r: Response) => void;
    const { fetchMock } = open('/staff/account', { [SEND]: () => new Promise<Response>((r) => (answer = r)) });
    await panel();
    type('111111');
    fireEvent.click(send());
    // The one before it no longer works.
    expect(code()).toHaveValue('');
    await waitFor(() => expect(requestsTo(fetchMock, SEND)).toHaveLength(1));
    type('456123');
    await act(async () => answer(noContent()));
    expect(await screen.findByRole('button', { name: 'Send a new code' })).toBeInTheDocument();
    expect(code()).toHaveValue('456123');
  });

  it('leads to the sign-in when the session is over', async () => {
    const { view } = open('/staff/account', {
      '/api/v1/auth/logout': () => json(200, {}),
      [SEND]: () => json(401, { code: 'SESSION_REVOKED' }),
    });
    await panel();
    await userEvent.click(send());
    await waitFor(() => expect(view.path()).toBe('/staff/login'));
  });

  it('reads right in Arabic', async () => {
    open('/staff/account', { [CONFIRM]: () => json(400, { code: 'EMAIL_CODE_WRONG' }) }, 'ar');
    expect(await screen.findByText('أكّد إيميلك عشان تقدر ترجّع كلمة المرور لو نسيتها.')).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'أكّده' })).toBeInTheDocument();
    const region = await screen.findByRole('region', { name: 'تأكيد الإيميل' });
    expect(region).toHaveTextContent('هنبعت كود من 6 أرقام على hana@example.com.');
    expect(region).toHaveTextContent('ده مش إيميلك؟ اطلب من مسؤول العيادة يدعوك بالإيميل الصح.');
    await userEvent.click(screen.getByRole('button', { name: 'ابعتلي الكود' }));
    expect(await screen.findByRole('button', { name: 'ابعت كود جديد' })).toBeInTheDocument();
    fireEvent.change(screen.getByLabelText('الكود اللي في الإيميل'), { target: { value: '111111' } });
    await userEvent.click(screen.getByRole('button', { name: 'أكّد' }));
    await waitFor(() => expect(screen.getByLabelText('الكود اللي في الإيميل')).toHaveAccessibleDescription('الكود غلط أو انتهى.'));
  });
});
