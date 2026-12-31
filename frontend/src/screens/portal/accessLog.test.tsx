import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { portalApi } from '../../api/portal';
import type { Locale } from '../../i18n/I18n';
import { backend, json, requestsTo, type Handler } from '../../test-backend';
import { renderAt } from '../../test-utils';

const REFRESH = '/api/v1/portal/auth/refresh';
const LOG = '/api/v1/portal/access-log';
const NEXT = `${LOG}?cursor=abc_-`;

const line = (over: Record<string, unknown> = {}) => ({
  at: '2026-12-22T23:30:00Z',
  clinic: 'عيادة النيل',
  roles: ['DOCTOR'],
  activity: 'VISITS',
  ...over,
});
const FIRST = { items: [line(), line({ at: '2026-12-21T10:00:00Z', activity: 'FILE' })], next_cursor: 'abc_-' };
const LAST = { items: [line({ at: '2026-12-20T10:00:00Z', roles: ['NURSE'], activity: 'DETAILS' })] };
const refusal = (status: number, code: string) => json(status, { status, error: 'x', message: 'x', code });

function open(handlers: Record<string, Handler> = {}, locale: Locale = 'en', path = '/portal/access') {
  const fetchMock = backend({
    [REFRESH]: () => json(200, { token: 'pt-1', expires_in: 900 }),
    '/api/v1/portal/me': () =>
      json(200, { full_name: 'Mona', email: 'mona@x.test', identity_verified: false, clinics: [{ id: 3, name: 'Nile' }] }),
    '/api/v1/portal/visits': () => json(200, []),
    '/api/v1/portal/allergies': () => json(200, []),
    [LOG]: () => json(200, FIRST),
    [NEXT]: () => json(200, LAST),
    ...handlers,
  });
  return { fetchMock, view: renderAt(path, { live: true, locale }) };
}

const lines = () => screen.findAllByRole('article');
const earlier = () => screen.findByRole('button', { name: 'Show earlier' });

beforeEach(() => {
  localStorage.clear();
  portalApi.signOut();
});
afterEach(() => vi.restoreAllMocks());

describe('who opened my record', () => {
  it('opens from the top bar', async () => {
    const { view } = open({}, 'en', '/portal');
    await userEvent.click(await screen.findByRole('link', { name: 'Who opened my record' }));
    expect(view.path()).toBe('/portal/access');
    expect(await screen.findByRole('heading', { level: 1, name: 'Who opened my record' })).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Who opened my record' })).toHaveAttribute('aria-current', 'page');
    expect(screen.getByRole('link', { name: 'Home' })).not.toHaveAttribute('aria-current');
  });

  it.each<[Locale, string, string[]]>([
    [
      'en',
      '23 December 2026 at 01:30',
      [
        'Registered you at the clinic',
        'Opened your file',
        'Changed your details',
        'Opened or changed your visits',
        'Opened or changed your allergies',
        'Linked an emergency file to yours, or undid it',
        'Gave or removed your portal access',
        'Opened your record from your other clinics',
      ],
    ],
    [
      'ar',
      '23 ديسمبر 2026 في 01:30',
      [
        'تسجيلك في العيادة',
        'فتح ملفك',
        'تعديل بياناتك',
        'فتح زياراتك أو تعديلها',
        'فتح الحساسية بتاعتك أو تعديلها',
        'ربط ملف طوارئ بملفك أو فك ربطه',
        'تفعيل دخولك للبوابة أو إلغاؤه',
        'فتح ملفك من عياداتك التانية',
      ],
    ],
  ])('a line shows when, where and what, in %s', async (locale, when, texts) => {
    const groups = ['REGISTERED', 'FILE', 'DETAILS', 'VISITS', 'ALLERGIES', 'FILES_LINKED', 'PORTAL_ACCESS',
      'SHARED_RECORD'];
    open({ [LOG]: () => json(200, { items: groups.map((activity) => line({ activity })) }) }, locale);
    const shown = await lines();
    expect(shown).toHaveLength(8);
    shown.forEach((article, i) => {
      expect(within(article).getByText(texts[i])).toBeInTheDocument();
      expect(within(article).getByText(when)).toBeInTheDocument();
      expect(within(article).getByText('عيادة النيل').tagName).toBe('BDI');
    });
  });

  it.each<[Locale, string[]]>([
    ['en', ['Admin', 'Doctor', 'Nurse', 'Receptionist', 'Doctor, Nurse', 'A staff member']],
    ['ar', ['مسؤول', 'طبيب', 'ممرض', 'استقبال', 'طبيب، ممرض', 'موظف في العيادة']],
  ])('and in which job, in %s', async (locale, texts) => {
    const jobs = [['ADMIN'], ['DOCTOR'], ['NURSE'], ['RECEPTIONIST'], ['DOCTOR', 'NURSE'], []];
    open({ [LOG]: () => json(200, { items: jobs.map((roles) => line({ roles })) }) }, locale);
    (await lines()).forEach((article, i) => expect(within(article).getByText(texts[i])).toBeInTheDocument());
  });

  // Review Focus 5: a page left open while the server was updated.
  it('an unknown group or job still shows the line, and no raw code', async () => {
    open({ [LOG]: () => json(200, { items: [line({ roles: ['PORTER'], activity: 'NEW_ONE' })] }) });
    const [article] = await lines();
    expect(within(article).getByText('23 December 2026 at 01:30')).toBeInTheDocument();
    expect(within(article).getByText('عيادة النيل')).toBeInTheDocument();
    expect(within(article).getByText('A staff member')).toBeInTheDocument();
    expect(document.body).not.toHaveTextContent(/PORTER|NEW_ONE|portal\.access/);
  });

  it.each([
    ['lines', FIRST],
    ['nothing', { items: [] }],
  ])('says what it covers and leaves out, with %s to show', async (_, page) => {
    open({ [LOG]: () => json(200, page) });
    expect(
      await screen.findByText(/Searches where your name came up, and your own visits to the portal, aren't listed\./),
    ).toBeInTheDocument();
    expect(
      screen.getByText('Staff who opened or changed your file at the clinics linked to your account now. Newest first.'),
    ).toBeInTheDocument();
  });

  it('says when there is nothing', async () => {
    open({ [LOG]: () => json(200, { items: [] }) });
    expect(
      await screen.findByText('Nothing to show. This page covers only the clinics linked to your account now.'),
    ).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Show earlier' })).not.toBeInTheDocument();
  });

  it('a failure never looks like nothing, and a retry brings the lines', async () => {
    let calls = 0;
    open({ [LOG]: () => (++calls === 1 ? refusal(500, 'INTERNAL_ERROR') : json(200, FIRST)) });
    const retry = await screen.findByRole('button', { name: 'Try again' });
    expect(screen.queryByText(/Nothing to show/)).not.toBeInTheDocument();
    await userEvent.click(retry);
    expect(await lines()).toHaveLength(2);
  });

  it('too many reads have their own message', async () => {
    open({ [LOG]: () => refusal(429, 'PORTAL_VISITS_RATE_LIMITED') });
    expect(await screen.findByText('You opened a lot of pages in a short time. Wait a minute and try again.')).toBeInTheDocument();
  });
});

describe('show earlier', () => {
  it('adds the next page, moves focus to its first line, and goes away on the last', async () => {
    open();
    await userEvent.click(await earlier());
    await waitFor(async () => expect(await lines()).toHaveLength(3));
    const all = await lines();
    expect(within(all[2]).getByText('Changed your details')).toBeInTheDocument();
    expect(all[2]).toHaveFocus();
    expect(screen.queryByRole('button', { name: 'Show earlier' })).not.toBeInTheDocument();
  });

  it('a last page with nothing on it leaves the focus on the last line', async () => {
    open({ [NEXT]: () => json(200, { items: [] }) });
    await userEvent.click(await earlier());
    await waitFor(() => expect(screen.queryByRole('button', { name: 'Show earlier' })).not.toBeInTheDocument());
    const all = await lines();
    expect(all).toHaveLength(2);
    expect(all[1]).toHaveFocus();
  });

  it('a failure keeps the lines, and its retry asks for the same page', async () => {
    let calls = 0;
    const { fetchMock } = open({ [NEXT]: () => (++calls === 1 ? refusal(500, 'INTERNAL_ERROR') : json(200, LAST)) });
    await userEvent.click(await earlier());
    const retry = await screen.findByRole('button', { name: 'Try again' });
    expect(await lines()).toHaveLength(2);
    await userEvent.click(retry);
    await waitFor(async () => expect(await lines()).toHaveLength(3));
    expect(requestsTo(fetchMock, NEXT)).toHaveLength(2);
  });

  // Review Focus 3.
  it('two quick taps ask once', async () => {
    let answer!: (res: Response) => void;
    const { fetchMock } = open({ [NEXT]: () => new Promise<Response>((resolve) => (answer = resolve)) });
    await userEvent.dblClick(await earlier());
    expect(requestsTo(fetchMock, NEXT)).toHaveLength(1);
    answer(json(200, LAST));
    await waitFor(async () => expect(await lines()).toHaveLength(3));
  });

  // Review Focus 4: the token lasts 15 minutes.
  it('an expired sign-in is renewed on the way', async () => {
    let calls = 0;
    const { view, fetchMock } = open({
      [NEXT]: () => (++calls === 1 ? refusal(401, 'UNAUTHENTICATED') : json(200, LAST)),
    });
    await userEvent.click(await earlier());
    await waitFor(async () => expect(await lines()).toHaveLength(3));
    expect(requestsTo(fetchMock, REFRESH)).toHaveLength(2);
    expect(view.path()).toBe('/portal/access');
  });
});
