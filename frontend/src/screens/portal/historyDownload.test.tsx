import { act, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { portalApi } from '../../api/portal';
import type { Locale } from '../../i18n/I18n';
import { saveFile } from '../../lib/saveFile';
import { backend, file, json, requestsTo, type Handler } from '../../test-backend';
import { renderAt } from '../../test-utils';

vi.mock('../../lib/saveFile', () => ({ saveFile: vi.fn() }));
const saved = vi.mocked(saveFile);

const REFRESH = '/api/v1/portal/auth/refresh';
const VISITS = '/api/v1/portal/visits';
const ENGLISH = '/api/v1/portal/history.pdf?lang=EN';
const ARABIC = '/api/v1/portal/history.pdf?lang=AR';
const NAME = 'carepath-visits-2026-12-24.pdf';

const VISIT = {
  id: 8,
  clinic: 'Nile Clinic',
  doctor_name: 'Dr Omar',
  visit_datetime: '2026-12-20T22:30:00Z',
  diagnosis: 'Seasonal flu',
  has_notes: false,
  created_at: '2026-12-20T22:40:00Z',
  corrections: [],
};
const refusal = (status: number, code: string) => json(status, { status, error: 'x', message: 'x', code });
const pdf = () => file('%PDF-bytes', NAME);

function open(handlers: Record<string, Handler> = {}, locale: Locale = 'en') {
  const fetchMock = backend({
    [REFRESH]: () => json(200, { token: 'pt-1', expires_in: 900 }),
    '/api/v1/portal/me': () =>
      json(200, { full_name: 'Mona', email: 'mona@x.test', identity_verified: false, clinics: [{ id: 3, name: 'Nile Clinic' }] }),
    '/api/v1/portal/auth/logout': () => new Response(null, { status: 204 }),
    [VISITS]: () => json(200, [VISIT]),
    '/api/v1/portal/allergies': () => json(200, []),
    [ENGLISH]: pdf,
    ...handlers,
  });
  return { fetchMock, view: renderAt('/portal', { live: true, locale }) };
}

const button = () => screen.findByRole('button', { name: 'Download PDF' });

/** An answer that comes when the test says so. */
function later() {
  let answer!: (res: Response) => void;
  const promise = new Promise<Response>((resolve) => (answer = resolve));
  return { handler: () => promise, answer: (res: Response) => act(async () => answer(res)) };
}

beforeEach(() => {
  localStorage.clear();
  portalApi.signOut();
  saved.mockClear();
});
afterEach(() => vi.restoreAllMocks());

describe('downloading the history', () => {
  it.each([
    ['en', ENGLISH, 'Download PDF', 'Your file is downloaded.'],
    ['ar', ARABIC, 'نزّل PDF', 'الملف نزل.'],
  ] as const)("downloads in the portal's language: %s", async (locale, path, name, done) => {
    const { fetchMock } = open({ [path]: pdf }, locale);
    await userEvent.click(await screen.findByRole('button', { name }));

    await waitFor(() => expect(screen.getByText(done).closest('[role="status"]')).not.toBeNull());
    expect(saved).toHaveBeenCalledTimes(1);
    const [blob, savedAs] = saved.mock.calls[0];
    expect(await blob.text()).toBe('%PDF-bytes');
    expect(savedAs).toBe(NAME);
    const headers = requestsTo(fetchMock, path)[0].headers as Record<string, string>;
    expect(headers.Authorization).toBe('Bearer pt-1');
    expect(headers.Accept).toBe('application/pdf, application/json');
  });

  it.each([
    ['an empty list', []],
    ['only withdrawn visits', [{ ...VISIT, diagnosis: undefined, withdrawn: true }]],
  ])('is not there with %s', async (_, visits) => {
    open({ [VISITS]: () => json(200, visits) });
    await screen.findByText(visits.length ? /The clinic withdrew this visit/ : 'No visits to show yet.');
    expect(screen.queryByRole('button', { name: 'Download PDF' })).not.toBeInTheDocument();
  });

  it('a double click asks once', async () => {
    const wait = later();
    const { fetchMock } = open({ [ENGLISH]: wait.handler });
    await userEvent.dblClick(await button());

    expect(screen.getByRole('button', { name: 'Preparing your file…' })).toBeDisabled();
    expect(requestsTo(fetchMock, ENGLISH)).toHaveLength(1);
    await wait.answer(pdf());
    expect(await button()).toBeEnabled();
    expect(saved).toHaveBeenCalledTimes(1);
  });

  it('saves nothing after the patient has left', async () => {
    const wait = later();
    const { view } = open({ [ENGLISH]: wait.handler });
    await userEvent.click(await button());
    view.unmount();
    await wait.answer(pdf());
    expect(saved).not.toHaveBeenCalled();
  });

  /** On a shared phone the next person would find the file. */
  it('saves nothing after the patient has signed out', async () => {
    const wait = later();
    const { view } = open({ [ENGLISH]: wait.handler });
    await userEvent.click(await button());
    await userEvent.click(screen.getByRole('button', { name: 'Sign out' }));
    await waitFor(() => expect(view.path()).toBe('/portal/login'));
    await wait.answer(pdf());
    expect(saved).not.toHaveBeenCalled();
  });

  it('refreshes an expired sign-in once', async () => {
    let asked = 0;
    const { fetchMock } = open({ [ENGLISH]: () => (++asked === 1 ? refusal(401, 'UNAUTHORIZED') : pdf()) });
    await userEvent.click(await button());
    await waitFor(() => expect(saved).toHaveBeenCalledTimes(1));
    expect(requestsTo(fetchMock, ENGLISH)).toHaveLength(2);
  });

  it.each([
    ['too many', () => refusal(429, 'PORTAL_PDF_RATE_LIMITED'), 'You downloaded this file several times. Try again in 10 minutes.'],
    ['busy', () => refusal(503, 'PORTAL_PDF_BUSY'), "We're preparing other files right now. Try again in a minute."],
    ['still being made', () => refusal(409, 'PORTAL_PDF_IN_PROGRESS'), "We're still preparing the file you asked for before. Try again in a minute."],
    ['too long', () => refusal(409, 'PORTAL_HISTORY_TOO_LONG'), 'Your history is too long for one file. Ask your clinic for a copy.'],
    ['no network', () => Promise.reject(new TypeError('offline')), "We couldn't reach the server"],
    ['cut off on the way', () => cutOff(), "We couldn't reach the server"],
    ['a server error', () => refusal(500, 'INTERNAL_ERROR'), 'Something went wrong'],
    ['a page in place of the file', () => file('<html>', NAME, 'text/html'), 'Something went wrong'],
  ])('%s has its line, and the button works again', async (_, answer, line) => {
    let asked = 0;
    open({ [ENGLISH]: () => (++asked === 1 ? answer() : pdf()) });
    await userEvent.click(await button());
    expect(await screen.findByRole('alert')).toHaveTextContent(line);
    expect(saved).not.toHaveBeenCalled();

    await userEvent.click(await button());
    await waitFor(() => expect(saved).toHaveBeenCalledTimes(1));
    expect(screen.queryByRole('alert')).not.toBeInTheDocument();
  });

  it('a session that is over goes to sign-in', async () => {
    let refreshes = 0;
    const { view } = open({
      [REFRESH]: () => (++refreshes === 1 ? json(200, { token: 'pt-1', expires_in: 900 }) : refusal(401, 'INVALID_REFRESH_TOKEN')),
      [ENGLISH]: () => refusal(401, 'UNAUTHORIZED'),
    });
    await userEvent.click(await button());
    await waitFor(() => expect(view.path()).toBe('/portal/login'));
    expect(saved).not.toHaveBeenCalled();
  });
});

/** The first bytes arrive, then the connection ends. */
function cutOff() {
  const body = new ReadableStream({
    start(controller) {
      controller.enqueue(new TextEncoder().encode('%PDF'));
      controller.error(new TypeError('terminated'));
    },
  });
  return new Response(body, { status: 200, headers: { 'Content-Type': 'application/pdf' } });
}
