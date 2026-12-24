import { act, fireEvent, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { staffAuth } from '../../api/staff';
import type { Locale } from '../../i18n/I18n';
import { resetTurnstileLoaderForTests, TURNSTILE_HEADER, type TurnstileRenderOptions } from '../../lib/turnstile';
import { LAST_CLINIC_KEY } from '../../state/staffSession';
import { backend, json, requestsTo, type Handler } from '../../test-backend';
import { renderAt } from '../../test-utils';

// SER-3 and 8: staff who forgot their password ask for a link by email, and always get the same answer.

const OPTIONS = '/api/v1/auth/options';
const FORGOT = '/api/v1/auth/forgot-password';
const ANSWER = 'If this email is confirmed, we sent it a link. It works for one hour.';
const NILE = { id: 3, name: 'Nile Family Clinic', type: 'CLINIC', address: 'Giza', verification_status: 'VERIFIED' };
const DELTA = { ...NILE, id: 4, name: 'Delta Clinic' };

const accepted = () => new Response(null, { status: 202 });

function open(handlers: Record<string, Handler> = {}, path = '/staff/forgot-password', locale: Locale = 'en') {
  localStorage.setItem(LAST_CLINIC_KEY, JSON.stringify(NILE));
  const fetchMock = backend({
    [OPTIONS]: () => json(200, { password_reset: true }),
    '/api/v1/facilities/search': () => json(200, [DELTA]),
    [FORGOT]: accepted,
    ...handlers,
  });
  return { fetchMock, view: renderAt(path, { live: true, locale }) };
}
const email = () => screen.getByLabelText('Email');
const send = () => screen.getByRole('button', { name: 'Send me a link' });

beforeEach(() => {
  localStorage.clear();
  staffAuth.clear();
});
afterEach(() => {
  vi.restoreAllMocks();
  vi.unstubAllEnvs();
  delete window.turnstile;
  resetTurnstileLoaderForTests();
});

describe('from the sign-in page', () => {
  it('takes the clinic and the email along, never in the address', async () => {
    const { view, fetchMock } = open({}, '/staff/login');
    await userEvent.click(screen.getByRole('button', { name: 'Change' }));
    await userEvent.type(screen.getByLabelText('Clinic'), 'delta');
    await userEvent.click(await screen.findByRole('button', { name: /Delta Clinic/ }));
    await userEvent.type(email(), 'hana@example.com');
    await userEvent.click(await screen.findByRole('link', { name: 'Forgot your password?' }));

    expect(view.path()).toBe('/staff/forgot-password');
    expect(view.search() + view.hash()).toBe('');
    expect(screen.getByRole('heading', { name: 'Forgot your password?' })).toBeInTheDocument();
    expect(screen.getByText('Delta Clinic')).toBeInTheDocument();
    expect(email()).toHaveValue('hana@example.com');

    await userEvent.click(send());
    await waitFor(() => expect(screen.getByRole('status')).toHaveTextContent(ANSWER));
    expect(JSON.parse(String(requestsTo(fetchMock, FORGOT)[0].body))).toEqual({ facility_id: 4, email: 'hana@example.com' });
  });
});

describe('asking for a link', () => {
  async function filled(handlers: Record<string, Handler> = {}) {
    const opened = open(handlers);
    await userEvent.type(email(), 'hana@example.com');
    return opened;
  }

  it('gives the one answer, says what to do if nothing comes, and leads back to the sign-in', async () => {
    await filled();
    const line = screen.getByRole('status');
    expect(line).toBeEmptyDOMElement();
    await userEvent.click(send());
    await waitFor(() => expect(line).toHaveTextContent(ANSWER));
    expect(line).toHaveTextContent("Nothing arrived? Look in spam, or ask your clinic's admin for a link.");
    expect(screen.getByRole('link', { name: /Back/ })).toHaveAttribute('href', '/staff/login');

    // "This email" would now be another one.
    await userEvent.type(email(), 'x');
    expect(line).toBeEmptyDOMElement();
  });

  it.each([
    [429, 'RATE_LIMITED', 'Too many requests. Try again in an hour.'],
    [403, 'CHALLENGE_FAILED', "We couldn't verify your browser."],
    [400, 'VALIDATION_ERROR', 'Check the email address and try again.'],
    [500, 'INTERNAL', 'Something went wrong. Try again in a moment.'],
  ])('says what went wrong (%i), and keeps the form', async (status, code, words) => {
    await filled({ [FORGOT]: () => json(status, { status, code }) });
    await userEvent.click(send());
    expect(await screen.findByRole('alert')).toHaveTextContent(words);
    expect(email()).toHaveValue('hana@example.com');
    expect(screen.getByRole('status')).toBeEmptyDOMElement();
    expect(send()).toBeEnabled();
  });

  it('says that the server was out of reach', async () => {
    await filled({ [FORGOT]: () => Promise.reject(new TypeError('Failed to fetch')) });
    await userEvent.click(send());
    expect(await screen.findByRole('alert')).toHaveTextContent("We couldn't reach the server.");
    expect(email()).toHaveValue('hana@example.com');
  });

  it('asks for the email first', async () => {
    const { fetchMock } = open();
    await userEvent.click(send());
    expect(email()).toHaveAccessibleDescription('Required.');
    expect(email()).toHaveFocus();
    expect(requestsTo(fetchMock, FORGOT)).toHaveLength(0);
  });

  it('a double tap asks once', async () => {
    let answer!: (r: Response) => void;
    const { fetchMock } = await filled({ [FORGOT]: () => new Promise<Response>((r) => (answer = r)) });
    const button = send();
    fireEvent.click(button);
    fireEvent.click(button);
    await waitFor(() => expect(requestsTo(fetchMock, FORGOT)).toHaveLength(1));
    await act(async () => answer(accepted()));
    expect(requestsTo(fetchMock, FORGOT)).toHaveLength(1);
  });

  // A server without email answers 202 too, so the page would promise a link that never comes.
  it('says who to ask instead, when the server sends no email', async () => {
    open({ [OPTIONS]: () => json(200, { password_reset: false }) });
    expect(await screen.findByText("Forgot your password? Ask your clinic's admin for a new link.")).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Send me a link' })).not.toBeInTheDocument();
    expect(screen.getByRole('link', { name: /Back/ })).toHaveAttribute('href', '/staff/login');
  });

  it("solves the challenge under the backend's staff-forgot action, and sends its token", async () => {
    vi.stubEnv('VITE_TURNSTILE_SITE_KEY', '1x00000000000000000000AA');
    const widgets: TurnstileRenderOptions[] = [];
    window.turnstile = {
      render: vi.fn((_el: HTMLElement, options: TurnstileRenderOptions) => {
        widgets.push(options);
        return `w${widgets.length}`;
      }),
      reset: vi.fn(),
      remove: vi.fn(),
    };
    const { fetchMock } = await filled();
    await waitFor(() => expect(widgets.at(-1)?.action).toBe('staff-forgot'));
    expect(send()).toBeDisabled();
    act(() => widgets.at(-1)?.callback?.('ts-token'));
    await userEvent.click(send());
    await waitFor(() => expect(requestsTo(fetchMock, FORGOT)).toHaveLength(1));
    expect((requestsTo(fetchMock, FORGOT)[0].headers as Record<string, string>)[TURNSTILE_HEADER]).toBe('ts-token');
  });

  it('reads right in Arabic', async () => {
    open({}, '/staff/forgot-password', 'ar');
    expect(screen.getByRole('heading', { name: 'نسيت كلمة المرور؟' })).toBeInTheDocument();
    await userEvent.type(screen.getByLabelText('الإيميل'), 'hana@example.com');
    await userEvent.click(screen.getByRole('button', { name: 'ابعتلي رابط' }));
    await waitFor(() => expect(screen.getByRole('status')).toHaveTextContent('لو الإيميل ده متأكّد، بعتنا عليه رابط. الرابط شغال لمدة ساعة.'));
    expect(screen.getByRole('status')).toHaveTextContent('ماوصلش حاجة؟ بص في الـ spam، أو اطلب رابط من مسؤول العيادة.');
  });
});
