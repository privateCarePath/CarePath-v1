import { act, fireEvent, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import type { Locale } from '../../i18n/I18n';
import { json, requestsTo, type Handler } from '../../test-backend';
import { openAs } from '../patients/testKit';

// LIC-1, 7 and 8 on the staff pages: a doctor sends their syndicate number, and sees where it stands.

const PROFILE = '/api/v1/me/profile';
const LICENCE = '/api/v1/me/licence';
const ME = { full_name: 'Dr Hana Adel', email: 'hana@example.com', clinic_name: 'Nile Clinic', roles: [{ staff_type: 'DOCTOR', joined_at: '2026-12-02T10:00:00Z' }] };

const NOT_SENT = { status: 'NOT_SENT' };
// 22:30 UTC is already the next day in Cairo.
const PENDING = { status: 'PENDING', syndicate: 'DENTISTS', number: '204417', sent_at: '2026-12-23T22:30:00Z' };
const VERIFIED = { ...PENDING, status: 'VERIFIED', decided_at: '2026-12-24T22:30:00Z' };
const REJECTED = { ...VERIFIED, status: 'REJECTED', reason: 'The card is not theirs' };
const WITHDRAWN = { ...REJECTED, status: 'WITHDRAWN' };

const STRIPS: [string, object, string, string][] = [
  ['not sent', NOT_SENT, 'To record visits, send your registration number.', 'عشان تسجّل زيارات، ابعت رقم القيد بتاعك.'],
  ['waiting', PENDING, 'Your licence is being checked. You can open files, but not record visits yet.', 'ترخيصك لسه بيتراجع. تقدر تفتح الملفات، بس مش هتقدر تسجّل زيارات دلوقتي.'],
  ['rejected', REJECTED, "You can't record visits now. The reason is in My account.", 'مش هتقدر تسجّل زيارات دلوقتي. السبب في حسابي.'],
  ['withdrawn', WITHDRAWN, "You can't record visits now. The reason is in My account.", 'مش هتقدر تسجّل زيارات دلوقتي. السبب في حسابي.'],
];

function open(state: object, options: { path?: string; roles?: string[]; handlers?: Record<string, Handler>; locale?: Locale } = {}) {
  const { path = '/staff/account', roles = ['DOCTOR'], handlers = {}, locale = 'en' } = options;
  return openAs(roles, path, { [PROFILE]: () => json(200, ME), [LICENCE]: () => json(200, state), ...handlers }, locale);
}
/** The panel, once its read has answered. */
async function panel(name = 'Syndicate licence') {
  const region = await screen.findByRole('region', { name });
  await waitFor(() => expect(region.querySelector('[class*="skeleton"]')).toBeNull());
  return region;
}
const number = () => screen.getByLabelText('Registration number');
const type = (value: string) => fireEvent.change(number(), { target: { value } });
const send = () => userEvent.click(screen.getByRole('button', { name: 'Send for checking' }));
const sent = (request: RequestInit) => [request.method, JSON.parse(request.body as string)];
const puts = (fetchMock: ReturnType<typeof open>['fetchMock']) => requestsTo(fetchMock, LICENCE).filter((r) => r.method === 'PUT');

beforeEach(() => localStorage.clear());
afterEach(() => vi.restoreAllMocks());

describe('the panel', () => {
  it('asks a doctor who sent nothing', async () => {
    open(NOT_SENT);
    const region = await panel();
    expect(region).toHaveTextContent('You can record visits once CarePath has checked your licence.');
    expect(within(region).getAllByRole('radio').map((r) => r.closest('label')!.textContent)).toEqual(['Doctors', 'Dentists', 'Physiotherapists']);
    expect(within(region).getByRole('radio', { name: 'Doctors' })).toBeChecked();
    expect(number()).toHaveValue('');
    expect(number()).toHaveAccessibleDescription('The number on your syndicate card. Not your national ID.');
  });

  it('says it waits, with what was sent', async () => {
    open(PENDING);
    const region = await panel();
    expect(region).toHaveTextContent('Waiting for CarePath since 24 December 2026. We may call the clinic to see your card.');
    expect(region).toHaveTextContent('Dentists');
    expect(within(region).getByText('204417')).toHaveAttribute('dir', 'ltr');
    expect(screen.queryByLabelText('Registration number')).not.toBeInTheDocument();
  });

  it('says when it was checked, and then it cannot be changed', async () => {
    open(VERIFIED);
    const region = await panel();
    expect(region).toHaveTextContent('Your licence was checked on 25 December 2026.');
    expect(region).not.toHaveTextContent('once CarePath has checked');
    expect(within(region).queryByRole('button')).not.toBeInTheDocument();
    expect(screen.queryByLabelText('Registration number')).not.toBeInTheDocument();
  });

  it.each([
    ['rejected', REJECTED, "Your licence wasn't accepted: The card is not theirs"],
    ['withdrawn', WITHDRAWN, 'Your verification was withdrawn: The card is not theirs'],
  ])('gives the reason when it was %s, and takes a new number', async (_, state, text) => {
    open(state);
    const region = await panel();
    expect(region).toHaveTextContent(text);
    expect(within(region).getByText('The card is not theirs').tagName).toBe('BDI');
    expect(number()).toHaveValue('204417');
    expect(screen.getByRole('radio', { name: 'Dentists' })).toBeChecked();
  });

  it('reads right in Arabic', async () => {
    const first = open(NOT_SENT, { locale: 'ar' });
    const region = await panel('ترخيص النقابة');
    expect(region).toHaveTextContent('تقدر تسجّل زيارات بعد ما CarePath تراجع ترخيصك.');
    for (const name of ['نقابة الأطباء', 'نقابة أطباء الأسنان', 'نقابة العلاج الطبيعي']) {
      expect(screen.getByRole('radio', { name })).toBeInTheDocument();
    }
    expect(screen.getByLabelText('رقم القيد')).toHaveAccessibleDescription('الرقم اللي على كارنيه النقابة. مش الرقم القومي.');
    fireEvent.change(screen.getByLabelText('رقم القيد'), { target: { value: '12' } });
    await userEvent.click(screen.getByRole('button', { name: 'ابعت للمراجعة' }));
    expect(screen.getByLabelText('رقم القيد')).toHaveAccessibleDescription('اكتب رقم القيد: من 3 لـ 12 رقم أو حرف.');
    first.view.unmount();

    for (const [state, text] of [
      [PENDING, 'مستني مراجعة CarePath من 24 ديسمبر 2026. ممكن نكلم العيادة عشان نشوف الكارنيه.'],
      [VERIFIED, 'ترخيصك اتراجع يوم 25 ديسمبر 2026.'],
      [REJECTED, 'الترخيص ماتقبلش: The card is not theirs'],
      [WITHDRAWN, 'توثيق ترخيصك اتسحب: The card is not theirs'],
    ] as const) {
      const { view } = open(state, { locale: 'ar' });
      expect(await panel('ترخيص النقابة')).toHaveTextContent(text);
      view.unmount();
    }
  });

  it.each([['NURSE'], ['RECEPTIONIST'], ['ADMIN']])('is not there for %s, and nothing is asked', async (role) => {
    const { fetchMock } = open(NOT_SENT, { roles: [role] });
    await screen.findByText('Nile Clinic');
    await act(async () => undefined);
    expect(screen.queryByRole('region', { name: 'Syndicate licence' })).not.toBeInTheDocument();
    expect(requestsTo(fetchMock, LICENCE)).toHaveLength(0);
  });

  it('is there for the owner of a clinic in review', async () => {
    open(NOT_SENT, {
      roles: ['ADMIN', 'DOCTOR'],
      handlers: { '/api/v1/clinic/status': () => json(200, { verification_status: 'PENDING', created_at: '2026-12-01T09:00:00Z' }) },
    });
    expect(await panel()).toBeInTheDocument();
  });

  it('offers to try again when it cannot be read, and leaves the rest of the page', async () => {
    let down = true;
    open(NOT_SENT, { handlers: { [LICENCE]: () => (down ? json(500, { code: 'INTERNAL' }) : json(200, PENDING)) } });
    const region = await panel();
    expect(await screen.findByLabelText('Current password')).toBeInTheDocument();
    down = false;
    await userEvent.click(within(region).getByRole('button', { name: 'Try again' }));
    await waitFor(() => expect(region).toHaveTextContent('Waiting for CarePath since'));
  });
});

describe('sending', () => {
  it.each([[''], ['12'], ['1234567890123'], ['29001150100017'], ['290-0115 0100017'], ['٢٩٠٠١١٥٠١٠٠٠١٧'], ['204/417'], ['رقم 204']])(
    'refuses "%s" without a request',
    async (value) => {
      const { fetchMock } = open(NOT_SENT);
      await panel();
      type(value);
      await send();
      expect(number()).toHaveAccessibleDescription('Enter the registration number: 3 to 12 digits or letters.');
      expect(number()).toHaveFocus();
      expect(puts(fetchMock)).toHaveLength(0);
    },
  );

  it('waits then, and the strip changes without a reload', async () => {
    const { fetchMock } = open(NOT_SENT, {
      handlers: { [LICENCE]: (_body, init) => json(200, init.method === 'PUT' ? { ...PENDING, syndicate: 'PHYSIOTHERAPISTS' } : NOT_SENT) },
    });
    const region = await panel();
    expect(screen.getByText(STRIPS[0][2])).toBeInTheDocument();
    await userEvent.click(screen.getByRole('radio', { name: 'Physiotherapists' }));
    type(' ٢٠٤-٤١٧ ');
    await send();

    await waitFor(() => expect(region).toHaveTextContent('Waiting for CarePath since 24 December 2026.'));
    expect(within(region).getByText(/^Waiting for CarePath/)).toHaveFocus();
    expect(screen.getByText(STRIPS[1][2])).toBeInTheDocument();
    expect(screen.queryByText(STRIPS[0][2])).not.toBeInTheDocument();
    expect(puts(fetchMock).map(sent)).toEqual([['PUT', { syndicate: 'PHYSIOTHERAPISTS', number: '204-417' }]]);
  });

  it('sends once when it is tapped twice', async () => {
    let release = () => undefined as void;
    const { fetchMock } = open(NOT_SENT, {
      handlers: {
        [LICENCE]: (_body, init) =>
          init.method === 'PUT' ? new Promise((resolve) => (release = () => resolve(json(200, PENDING)))) : json(200, NOT_SENT),
      },
    });
    await panel();
    type('204417');
    await send();
    await userEvent.click(screen.getByRole('button', { name: 'Sending…' }));
    release();
    await screen.findByText(/^Waiting for CarePath/);
    expect(puts(fetchMock)).toHaveLength(1);
  });

  it('"Change the number" opens the form filled, and Cancel closes it', async () => {
    open(PENDING);
    await panel();
    await userEvent.click(screen.getByRole('button', { name: 'Change the number' }));
    expect(number()).toHaveValue('204417');
    expect(number()).toHaveFocus();
    expect(screen.getByRole('radio', { name: 'Dentists' })).toBeChecked();
    await userEvent.click(screen.getByRole('button', { name: 'Cancel' }));
    expect(screen.queryByLabelText('Registration number')).not.toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Change the number' })).toHaveFocus();
  });

  it('shows the verification when the operator was first', async () => {
    let state: object = PENDING;
    open(PENDING, {
      handlers: {
        [LICENCE]: (_body, init) => {
          if (init.method !== 'PUT') return json(200, state);
          state = VERIFIED;
          return json(409, { code: 'LICENCE_VERIFIED' });
        },
      },
    });
    const region = await panel();
    await userEvent.click(screen.getByRole('button', { name: 'Change the number' }));
    type('204418');
    await send();
    await waitFor(() => expect(region).toHaveTextContent('Your licence was checked on 25 December 2026.'));
    expect(screen.queryByText(STRIPS[1][2])).not.toBeInTheDocument();
  });

  it('says so when that cannot be read either', async () => {
    let down = false;
    open(PENDING, {
      handlers: {
        [LICENCE]: (_body, init) => {
          if (init.method !== 'PUT') return down ? json(500, { code: 'INTERNAL' }) : json(200, PENDING);
          down = true;
          return json(409, { code: 'LICENCE_VERIFIED' });
        },
      },
    });
    await panel();
    await userEvent.click(screen.getByRole('button', { name: 'Change the number' }));
    await send();
    expect(await screen.findByRole('alert')).toBeInTheDocument();
  });

  it.each([
    ['too many', () => json(429, { code: 'RATE_LIMITED' }), 'Too many attempts. Try again in an hour.'],
    ['a network failure', () => Promise.reject(new TypeError('down')), "We couldn't reach the server."],
  ])('keeps the number after %s', async (_, answer, text) => {
    open(NOT_SENT, { handlers: { [LICENCE]: (_body, init) => (init.method === 'PUT' ? answer() : json(200, NOT_SENT)) } });
    await panel();
    type('204417');
    await send();
    expect(await screen.findByRole('alert')).toHaveTextContent(text);
    expect(number()).toHaveValue('204417');
  });

  it('puts what the server refuses under the box', async () => {
    open(NOT_SENT, {
      handlers: { [LICENCE]: (_body, init) => (init.method === 'PUT' ? json(400, { code: 'VALIDATION_ERROR', field_errors: { number: 'x' } }) : json(200, NOT_SENT)) },
    });
    await panel();
    type('204417');
    await send();
    await waitFor(() => expect(number()).toHaveAccessibleDescription('Enter the registration number: 3 to 12 digits or letters.'));
    expect(screen.queryByRole('alert')).not.toBeInTheDocument();
  });
});

describe('a decision while My account is open', () => {
  it.each([
    ['verifies', VERIFIED, 'Your licence was checked on 25 December 2026.'],
    ['rejects', REJECTED, "Your licence wasn't accepted: The card is not theirs"],
  ])('shows in the panel when the strip learns that CarePath %s', async (_, decided, text) => {
    let state: object = PENDING;
    const { fetchMock } = open(PENDING, { handlers: { [LICENCE]: () => json(200, state) } });
    const region = await panel();
    await waitFor(() => expect(region).toHaveTextContent('Waiting for CarePath since'));
    state = decided;
    await userEvent.click(screen.getByRole('link', { name: 'Open My account' }));
    await waitFor(() => expect(region).toHaveTextContent(text));
    expect(region).not.toHaveTextContent('Waiting for CarePath since');
    const reads = requestsTo(fetchMock, LICENCE).length;
    await act(async () => undefined);
    expect(requestsTo(fetchMock, LICENCE)).toHaveLength(reads);
  });

  it('leaves a number that is being typed', async () => {
    let state: object = PENDING;
    open(PENDING, { handlers: { [LICENCE]: () => json(200, state) } });
    await panel();
    await userEvent.click(await screen.findByRole('button', { name: 'Change the number' }));
    type('9001');
    state = REJECTED;
    await userEvent.click(screen.getByRole('link', { name: 'Open My account' }));
    await screen.findByText(STRIPS[2][2], { exact: false });
    expect(number()).toHaveValue('9001');
  });
});

describe('the strip', () => {
  it.each(STRIPS)('says so when it is %s, and leads to My account', async (_, state, en, ar) => {
    const { view } = open(state, { path: '/staff/patients' });
    expect(await screen.findByText(en, { exact: false })).toBeInTheDocument();
    await userEvent.click(screen.getByRole('link', { name: 'Open My account' }));
    expect(view.path()).toBe('/staff/account');
    view.unmount();

    open(state, { path: '/staff/patients', locale: 'ar' });
    expect(await screen.findByText(ar, { exact: false })).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'افتح حسابي' })).toBeInTheDocument();
  });

  it.each([
    ['the licence is verified', () => json(200, VERIFIED)],
    ['it cannot be read', () => json(500, { code: 'INTERNAL' })],
    ['the server does not know it', () => json(404, { code: 'NOT_FOUND' })],
  ])('stays away when %s', async (_, answer) => {
    const { fetchMock } = open(VERIFIED, { path: '/staff/patients', handlers: { [LICENCE]: answer } });
    await screen.findByRole('heading', { name: 'Patients' });
    await waitFor(() => expect(requestsTo(fetchMock, LICENCE).length).toBeGreaterThan(0));
    await act(async () => undefined);
    expect(screen.queryByRole('link', { name: 'Open My account' })).not.toBeInTheDocument();
  });

  it('is read again on each page change until the licence is verified', async () => {
    let state: object = PENDING;
    const { fetchMock, view } = open(PENDING, { path: '/staff/patients', handlers: { [LICENCE]: () => json(200, state) } });
    await screen.findByText(STRIPS[1][2], { exact: false });
    expect(requestsTo(fetchMock, LICENCE)).toHaveLength(1);

    state = VERIFIED;
    await view.go('/staff/patients/41');
    await waitFor(() => expect(screen.queryByText(STRIPS[1][2], { exact: false })).not.toBeInTheDocument());
    expect(requestsTo(fetchMock, LICENCE)).toHaveLength(2);

    await view.go('/staff/patients');
    await screen.findByRole('heading', { name: 'Patients' });
    expect(requestsTo(fetchMock, LICENCE)).toHaveLength(2);
  });

  it('drops a read that answers after a later send', async () => {
    let reads = 0;
    let late = () => undefined as void;
    open(NOT_SENT, {
      path: '/staff/patients',
      handlers: {
        [LICENCE]: (_body, init) => {
          if (init.method === 'PUT') return json(200, PENDING);
          // 1: before the first screen. 2 and 3: the strip and the panel, on opening My account.
          return ++reads === 2 ? new Promise((resolve) => (late = () => resolve(json(200, NOT_SENT)))) : json(200, NOT_SENT);
        },
      },
    });
    await userEvent.click(await screen.findByRole('link', { name: 'Open My account' }));
    await panel();
    await screen.findByLabelText('Registration number');
    type('204417');
    await send();
    await screen.findByText(STRIPS[1][2], { exact: false });
    await act(async () => late());
    expect(screen.getByText(STRIPS[1][2], { exact: false })).toBeInTheDocument();
  });
});
