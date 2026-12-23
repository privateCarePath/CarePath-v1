import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { portalApi } from '../../api/portal';
import type { Locale } from '../../i18n/I18n';
import { backend, json, requestsTo, type Handler } from '../../test-backend';
import { renderAt } from '../../test-utils';

const REFRESH = '/api/v1/portal/auth/refresh';
const ME = '/api/v1/portal/me';
const VISITS = '/api/v1/portal/visits';

const PROFILE = {
  full_name: 'منى علي',
  email: 'mona@x.test',
  identity_verified: false,
  clinics: [{ id: 3, name: 'عيادة النيل' }],
};
const FLU = {
  id: 8,
  clinic: 'عيادة النيل',
  doctor_name: 'د. هاني',
  doctor_specialty: 'Cardiology',
  visit_datetime: '2026-12-20T22:30:00Z',
  diagnosis: 'Seasonal flu',
  has_notes: true,
  created_at: '2026-12-20T22:40:00Z',
  corrections: [
    {
      id: 9,
      doctor_name: 'د. سلمى',
      doctor_specialty: 'Chest',
      diagnosis: 'Bronchitis',
      has_notes: true,
      reason: 'X-ray came back',
      created_at: '2026-12-22T10:00:00Z',
    },
  ],
};
const NOTES_ONLY = {
  id: 7,
  clinic: 'Alexandria Clinic',
  doctor_name: 'Dr Omar',
  visit_datetime: '2026-11-01T09:00:00Z',
  has_notes: true,
  created_at: '2026-11-01T09:10:00Z',
  corrections: [],
};
const FLU_FULL = {
  ...FLU,
  notes: 'Drink water.\nRest for a week.',
  department_name: 'Heart unit',
  corrections: [{ ...FLU.corrections[0], notes: 'Antibiotics for seven days' }],
};
const refusal = (status: number, code: string) => json(status, { status, error: 'x', message: 'x', code });

function open(path: string, handlers: Record<string, Handler> = {}, locale: Locale = 'en') {
  const fetchMock = backend({
    [REFRESH]: () => json(200, { token: 'pt-1', expires_in: 900 }),
    [ME]: () => json(200, PROFILE),
    [VISITS]: () => json(200, [FLU, NOTES_ONLY]),
    [`${VISITS}/8`]: () => json(200, FLU_FULL),
    ...handlers,
  });
  return { fetchMock, view: renderAt(path, { live: true, locale }) };
}

const card = async (index: number) => within((await screen.findAllByRole('article'))[index]);

beforeEach(() => {
  localStorage.clear();
  portalApi.signOut();
});
afterEach(() => vi.restoreAllMocks());

describe('the visit list', () => {
  it('lists visits with date, clinic, doctor, specialty and diagnosis, and no notes', async () => {
    open('/portal');
    const flu = await card(0);
    // Half past ten in the evening UTC is already the next day in Cairo.
    expect(flu.getByText('21 December 2026 at 00:30')).toBeInTheDocument();
    for (const part of ['عيادة النيل', 'د. هاني', 'Cardiology', 'Seasonal flu']) {
      expect(flu.getByText(part).tagName).toBe('BDI');
    }
    expect(flu.getByRole('link', { name: 'Open the visit 21 December 2026 at 00:30' })).toHaveAttribute('href', '/portal/visits/8');
    expect(flu.queryByText("Open the visit to read the doctor's notes.")).not.toBeInTheDocument();
  });

  it('shows a correction under its visit, with its reason', async () => {
    open('/portal');
    const correction = within((await card(0)).getByRole('group', { name: 'Correction' }));
    expect(correction.getByText('Bronchitis')).toBeInTheDocument();
    expect(correction.getByText('د. سلمى')).toBeInTheDocument();
    expect(correction.getByText('X-ray came back')).toBeInTheDocument();
  });

  it('marks a correction whose visit is gone', async () => {
    open('/portal', { [VISITS]: () => json(200, [{ ...FLU, corrections: [], correction_reason: 'Wrong date' }]) });
    const alone = await card(0);
    expect(alone.getByText('Correction')).toBeInTheDocument();
    expect(alone.getByText('Wrong date')).toBeInTheDocument();
  });

  it('a visit with notes only says where to read them', async () => {
    open('/portal');
    expect((await card(1)).getByText("Open the visit to read the doctor's notes.")).toBeInTheDocument();
  });

  it('says when there is nothing yet', async () => {
    open('/portal', { [VISITS]: () => json(200, []) });
    expect(await screen.findByText('No visits to show yet.')).toBeInTheDocument();
  });

  it('the clinics still show when the visits fail, and a retry brings them', async () => {
    let calls = 0;
    open('/portal', { [VISITS]: () => (++calls === 1 ? refusal(500, 'INTERNAL_ERROR') : json(200, [FLU])) });
    await userEvent.click(await screen.findByRole('button', { name: 'Try again' }));
    expect((await card(0)).getByText('Seasonal flu')).toBeInTheDocument();
    expect(screen.getByRole('region', { name: 'Your clinics' })).toHaveTextContent('عيادة النيل');
  });

  it('a session ended elsewhere returns to the sign-in', async () => {
    let refreshes = 0;
    const { view } = open('/portal', {
      [REFRESH]: () => (++refreshes === 1 ? json(200, { token: 'pt-1', expires_in: 900 }) : refusal(401, 'INVALID_REFRESH_TOKEN')),
      [VISITS]: () => refusal(401, 'UNAUTHENTICATED'),
    });
    await waitFor(() => expect(view.path()).toBe('/portal/login'));
  });
});

describe('one visit', () => {
  it('opens from the list with notes, department and corrections, and goes back', async () => {
    const { view } = open('/portal');
    await userEvent.click((await card(0)).getByRole('link'));
    expect(view.path()).toBe('/portal/visits/8');
    expect(await screen.findByRole('heading', { name: '21 December 2026 at 00:30' })).toBeInTheDocument();
    expect(screen.getByText(/Drink water\.\s+Rest for a week\./)).toBeInTheDocument();
    expect(screen.getByText('Heart unit')).toBeInTheDocument();
    const correction = within(screen.getByRole('group', { name: 'Correction' }));
    expect(correction.getByText('Antibiotics for seven days')).toBeInTheDocument();
    expect(correction.getByText('X-ray came back')).toBeInTheDocument();

    await userEvent.click(screen.getByRole('link', { name: 'Back to your visits' }));
    expect(view.path()).toBe('/portal');
    expect(await screen.findAllByRole('article')).toHaveLength(2);
  });

  it('opens from its own address, with the way out in reach', async () => {
    open('/portal/visits/8');
    expect(await screen.findByText('Seasonal flu')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Sign out' })).toBeInTheDocument();
  });

  it("a visit that isn't available says so", async () => {
    open('/portal/visits/70', { [`${VISITS}/70`]: () => refusal(404, 'VISIT_NOT_FOUND') });
    expect(await screen.findByText("This visit isn't available.")).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Back to your visits' })).toHaveAttribute('href', '/portal');
    expect(screen.queryByRole('button', { name: 'Try again' })).not.toBeInTheDocument();
  });

  it.each(['abc', '0', '-8', '99999999999999999999'])('an address that names no visit (%s) asks the server nothing', async (id) => {
    const { fetchMock } = open(`/portal/visits/${id}`);
    expect(await screen.findByText("This visit isn't available.")).toBeInTheDocument();
    expect(requestsTo(fetchMock, `${VISITS}/${id}`)).toEqual([]);
  });

  it('a failed load offers a retry', async () => {
    let calls = 0;
    open('/portal/visits/8', { [`${VISITS}/8`]: () => (++calls === 1 ? refusal(500, 'INTERNAL_ERROR') : json(200, FLU_FULL)) });
    await userEvent.click(await screen.findByRole('button', { name: 'Try again' }));
    expect(await screen.findByText('Seasonal flu')).toBeInTheDocument();
  });

  it('a session ended elsewhere returns to the sign-in', async () => {
    let refreshes = 0;
    const { view } = open('/portal/visits/8', {
      [REFRESH]: () => (++refreshes === 1 ? json(200, { token: 'pt-1', expires_in: 900 }) : refusal(401, 'INVALID_REFRESH_TOKEN')),
      [`${VISITS}/8`]: () => refusal(401, 'UNAUTHENTICATED'),
    });
    await waitFor(() => expect(view.path()).toBe('/portal/login'));
  });
});

describe('too many reads in a minute', () => {
  const LIMITED = 'You opened a lot of pages in a short time. Wait a minute and try again.';

  it.each([
    ['/portal', VISITS],
    ['/portal/visits/8', `${VISITS}/8`],
  ])('%s says to wait, and a retry brings it back', async (path, api) => {
    let calls = 0;
    open(path, {
      [api]: () => (++calls === 1 ? refusal(429, 'PORTAL_VISITS_RATE_LIMITED') : json(200, path === '/portal' ? [FLU] : FLU_FULL)),
    });
    expect(await screen.findByRole('alert')).toHaveTextContent(LIMITED);
    await userEvent.click(screen.getByRole('button', { name: 'Try again' }));
    expect(await screen.findByText('Seasonal flu')).toBeInTheDocument();
  });
});

describe('visits in Arabic', () => {
  it('reads in Arabic, with an English diagnosis kept in its own direction', async () => {
    const { view } = open('/portal', {}, 'ar');
    const flu = await card(0);
    expect(flu.getByText(/^21 ديسمبر 2026 .*00:30$/)).toBeInTheDocument();
    expect(flu.getByText('Seasonal flu').tagName).toBe('BDI');
    await userEvent.click(flu.getByRole('link', { name: /^افتح الزيارة/ }));
    expect(view.path()).toBe('/portal/visits/8');
    expect(await screen.findByRole('link', { name: 'ارجع لزياراتك' })).toBeInTheDocument();
    expect(screen.getByText(/^القسم/)).toHaveTextContent('Heart unit');
    expect(screen.getByRole('group', { name: 'تصحيح' })).toHaveTextContent('X-ray came back');
  });
});
