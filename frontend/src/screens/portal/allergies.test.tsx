import { screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { portalApi } from '../../api/portal';
import type { Locale } from '../../i18n/I18n';
import { backend, json, requestsTo, type Handler } from '../../test-backend';
import { renderAt } from '../../test-utils';

const MINE = '/api/v1/portal/allergies';

const CLINICS = [
  { clinic: 'عيادة النيل', state: 'LISTED', allergies: [{ substance: 'Penicillin', reaction: 'rash', recorded_at: '2026-12-03T10:00:00Z' }] },
  { clinic: 'Delta', state: 'NONE_KNOWN', allergies: [], none_known_at: '2026-12-12T10:00:00Z' },
  { clinic: 'Giza', state: 'NOT_RECORDED', allergies: [] },
];

function open(answer: Handler, locale: Locale = 'en', clinics = [{ id: 3, name: 'Nile' }]) {
  const fetchMock = backend({
    '/api/v1/portal/auth/refresh': () => json(200, { token: 'pt-1', expires_in: 900 }),
    '/api/v1/portal/me': () => json(200, { full_name: 'Mona', email: 'mona@x.test', identity_verified: false, clinics }),
    '/api/v1/portal/visits': () => json(200, []),
    [MINE]: answer,
  });
  return { fetchMock, view: renderAt('/portal', { live: true, locale }) };
}

beforeEach(() => {
  localStorage.clear();
  portalApi.signOut();
});
afterEach(() => vi.restoreAllMocks());

describe('your allergies', () => {
  it.each<[Locale, string, string, string, string, string, string]>([
    ['en', 'Your allergies', '3 December 2026', 'No known allergies', '12 December 2026', 'Nothing written yet', 'Something wrong or missing? Tell the clinic.'],
    ['ar', 'الحساسية عندك', '3 ديسمبر 2026', 'مفيش حساسية معروفة', '12 ديسمبر 2026', 'لسه مفيش حاجة مكتوبة', 'في حاجة غلط أو ناقصة؟ قول للعيادة.'],
  ])('clinic by clinic, in %s', async (locale, title, written, none, asked, nothing, last) => {
    open(() => json(200, CLINICS), locale);
    const block = within(await screen.findByRole('region', { name: title }));
    const [nile, delta, giza] = await block.findAllByRole('article');
    expect(within(nile).getByText('عيادة النيل').tagName).toBe('BDI');
    expect(within(nile).getByText('Penicillin').tagName).toBe('BDI');
    expect(within(nile).getByText('rash')).toBeInTheDocument();
    expect(nile).toHaveTextContent(written);
    expect(within(delta).getByText('Delta')).toBeInTheDocument();
    expect(within(delta).getByText(none)).toBeInTheDocument();
    expect(delta).toHaveTextContent(asked);
    expect(within(giza).getByText('Giza')).toBeInTheDocument();
    expect(within(giza).getByText(nothing)).toBeInTheDocument();
    expect(block.getByText(last)).toBeInTheDocument();
  });

  /** Review Focus 1. */
  it.each<[string, Handler, Locale, string]>([
    ['a server error', () => json(500, {}), 'en', "Allergies couldn't be loaded. Don't treat this as none."],
    ['a lost network', () => { throw new TypeError('Failed to fetch'); }, 'ar', 'الحساسية ماتحمّلتش. ده مش معناه إن مفيش.'],
    ['too many reads', () => json(429, { code: 'PORTAL_VISITS_RATE_LIMITED' }), 'en',
      'You opened a lot of pages in a short time. Wait a minute and try again.'],
  ])('warns after %s, and never says none', async (_, fail, locale, words) => {
    let answer = fail;
    open((body, init) => answer(body, init), locale);
    expect(await screen.findByRole('alert')).toHaveTextContent(words);
    for (const none of ['No known allergies', 'مفيش حساسية معروفة', 'Nothing written yet', 'لسه مفيش حاجة مكتوبة']) {
      expect(screen.queryByText(none)).not.toBeInTheDocument();
    }
    answer = () => json(200, CLINICS);
    await userEvent.click(screen.getByRole('button', { name: locale === 'en' ? 'Try again' : 'جرّب تاني' }));
    expect(await screen.findByText('Penicillin')).toBeInTheDocument();
  });

  it('someone without a clinic gets no block, and nothing is requested', async () => {
    const { fetchMock } = open(() => json(200, []), 'en', []);
    await screen.findByText(/No clinic is linked to your account now/);
    expect(screen.queryByRole('region', { name: 'Your allergies' })).not.toBeInTheDocument();
    expect(requestsTo(fetchMock, MINE)).toHaveLength(0);
  });
});
