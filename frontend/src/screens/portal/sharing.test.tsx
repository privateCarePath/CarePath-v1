import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { portalApi } from '../../api/portal';
import type { Locale } from '../../i18n/I18n';
import { backend, json, requestsTo, type Handler } from '../../test-backend';
import { renderAt } from '../../test-utils';

// "Who can see my record": what the patient shared, who opened it, and Stop.

const ME = '/api/v1/portal/me';
const SHARES = '/api/v1/portal/record-shares';
const STOP = `${SHARES}/77/stop`;
const PROFILE = { full_name: 'Sara', email: 'sara@x.test', identity_verified: true, clinics: [], record_sharing: true };

const OPEN = {
  id: 77,
  doctor_name: 'Mona Adel',
  doctor_specialty: 'Neurology',
  clinic: 'Nile Clinic',
  clinics: ['Delta Clinic', 'عيادة الجيزة'],
  agreed_at: '2026-12-30T18:15:00Z',
  until: '2026-12-31T18:15:00Z',
  open: true,
  openings: { total: 2, times: ['2026-12-30T18:40:00Z', '2026-12-30T18:16:00Z'] },
};
const ended = (id: number, doctor: string, why: string, more = {}) => ({
  ...OPEN,
  id,
  doctor_name: doctor,
  open: false,
  ended: why,
  ended_at: '2026-12-03T10:00:00Z',
  openings: { total: 0, times: [] },
  ...more,
});
const refused = (status: number, code: string) => () => json(status, { status, error: 'x', message: 'x', code });
const NOBODY = 'Nobody can see your record from your other clinics now.';

function open(handlers: Record<string, Handler> = {}, locale: Locale = 'en', path = '/portal/sharing') {
  const fetchMock = backend({
    '/api/v1/portal/auth/refresh': () => json(200, { token: 'pt-1', expires_in: 900 }),
    '/api/v1/portal/visits': () => json(200, []),
    '/api/v1/portal/access-log': () => json(200, { items: [] }),
    [ME]: () => json(200, PROFILE),
    [SHARES]: () => json(200, [OPEN]),
    ...handlers,
  });
  return { fetchMock, view: renderAt(path, { live: true, locale }) };
}

beforeEach(() => {
  localStorage.clear();
  portalApi.signOut();
});
afterEach(() => vi.restoreAllMocks());

describe('the list', () => {
  it('an open one: who, where, until when, which clinics, and when it was opened', async () => {
    open();
    const share = within((await screen.findByText('Mona Adel')).closest('article')!);
    for (const words of ['Neurology', 'Nile Clinic', 'Delta Clinic', 'عيادة الجيزة', 'Until 31 December 2026 at 20:15']) {
      expect(share.getByText(words)).toBeInTheDocument();
    }
    expect(share.getByText('Opened 2 times:')).toBeInTheDocument();
    expect(share.getByText('30 December 2026 at 20:40')).toBeInTheDocument();
    expect(share.getByText('30 December 2026 at 20:16')).toBeInTheDocument();
    expect(screen.queryByText(NOBODY)).toBeNull();
  });

  it('many openings: the newest three, the others behind a press, and how many there are in all', async () => {
    const times = Array.from({ length: 20 }, (_, i) => `2026-12-30T1${Math.floor((59 - i) / 10) % 10}:0${i % 10}:00Z`);
    open({ [SHARES]: () => json(200, [{ ...OPEN, openings: { total: 31, times } }]) });
    expect(await screen.findByText('Opened 31 times:')).toBeInTheDocument();
    const older = screen.getByText('The earlier times').closest('details')!;
    expect(older).not.toHaveAttribute('open');
    expect(within(older).getAllByRole('listitem', { hidden: true })).toHaveLength(17);
    expect(within(older).getByText('The list shows the last 20.')).toBeInTheDocument();
  });

  it('the ended ones, each with its reason', async () => {
    open({
      [SHARES]: () =>
        json(200, [
          ended(1, 'A', 'EXPIRED'),
          ended(2, 'B', 'STOPPED'),
          ended(3, 'C', 'REPLACED'),
          ended(4, 'D', 'CLOSED', { ended_at: undefined }),
          ended(5, 'E', 'SOMETHING_NEW'),
        ]),
    });
    const reasonOf = async (doctor: string) => within((await screen.findByText(doctor)).closest('article')!);
    expect((await reasonOf('A')).getByText('Time ran out')).toBeInTheDocument();
    expect((await reasonOf('B')).getByText('You stopped it')).toBeInTheDocument();
    expect((await reasonOf('C')).getByText('Replaced by a newer one')).toBeInTheDocument();
    expect((await reasonOf('D')).getByText('Stopped')).toBeInTheDocument();
    expect((await reasonOf('E')).getByText('Stopped')).toBeInTheDocument();
    expect((await reasonOf('A')).getByText('Not opened')).toBeInTheDocument();
    expect(screen.getByText(NOBODY)).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /^Stop/ })).toBeNull();
  });

  it('a failed read never says that nobody can see it', async () => {
    let tries = 0;
    open({ [SHARES]: () => (++tries === 1 ? json(500, { code: 'X' }) : json(200, [])) });
    await userEvent.click(await screen.findByRole('button', { name: 'Try again' }));
    expect(await screen.findByText(NOBODY)).toBeInTheDocument();
    expect(tries).toBe(2);
  });

  it('in Arabic', async () => {
    open({}, 'ar');
    expect(await screen.findByRole('button', { name: 'وقّف Mona Adel' })).toBeInTheDocument();
    expect(screen.getByRole('heading', { level: 1, name: 'مين يقدر يشوف ملفي' })).toBeInTheDocument();
  });
});

describe('Stop', () => {
  it('stops with one press and shows the list as it is now', async () => {
    let stopped = false;
    const { fetchMock } = open({
      [SHARES]: () => json(200, [stopped ? { ...ended(77, 'Mona Adel', 'STOPPED') } : OPEN]),
      [STOP]: () => {
        stopped = true;
        return new Response(null, { status: 204 });
      },
    });
    await userEvent.click(await screen.findByRole('button', { name: 'Stop Mona Adel' }));
    expect(await screen.findByText('You stopped it')).toBeInTheDocument();
    expect(screen.getByRole('status')).toHaveTextContent('Stopped. Mona Adel can no longer open your record.');
    expect(screen.getByText(NOBODY)).toBeInTheDocument();
    expect(requestsTo(fetchMock, STOP)).toHaveLength(1);
  });

  it('never says "stopped" beside a share that still looks open, however slow the list is', async () => {
    let reads = 0;
    open({
      [SHARES]: () => (++reads === 1 ? json(200, [OPEN]) : new Promise<Response>(() => {})),
      [STOP]: () => new Response(null, { status: 204 }),
    });
    await userEvent.click(await screen.findByRole('button', { name: 'Stop Mona Adel' }));
    expect(await screen.findByText(/^Stopped\. /)).toBeInTheDocument();
    expect(screen.getByText(NOBODY)).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Stop Mona Adel' })).toBeNull();
  });

  it('that got no answer says so, and can be pressed again', async () => {
    let down = true;
    open({
      [STOP]: () => {
        if (down) throw new TypeError('offline');
        return new Response(null, { status: 204 });
      },
    });
    await userEvent.click(await screen.findByRole('button', { name: 'Stop Mona Adel' }));
    expect(await screen.findByRole('alert')).toHaveTextContent("We can't tell whether it stopped. Press Stop again.");
    expect(screen.queryByText(/^Stopped\./)).toBeNull();
    down = false;
    await userEvent.click(screen.getByRole('button', { name: 'Stop Mona Adel' }));
    expect(await screen.findByText(/^Stopped\. /)).toBeInTheDocument();
    expect(screen.queryByRole('alert')).toBeNull();
  });
});

describe('where it is', () => {
  const entry = () => within(screen.getByRole('navigation')).queryByRole('link', { name: 'Who can see my record' });

  it('in the top bar when sharing is on, also after a reload on another page', async () => {
    open({}, 'en', '/portal/access');
    await waitFor(() => expect(entry()).not.toBeNull());
    expect(entry()).toHaveAttribute('href', '/portal/sharing');
    // Openings at a clinic that isn't linked are only there.
    expect(screen.getByText(/a clinic that isn't linked to your account/)).toBeInTheDocument();
  });

  it('nowhere when it is off', async () => {
    const off = { ...PROFILE, record_sharing: undefined };
    const { fetchMock } = open({ [ME]: () => json(200, off) }, 'en', '/portal/access');
    await waitFor(() => expect(requestsTo(fetchMock, ME)).toHaveLength(1));
    await screen.findByText(/^Nothing to show/);
    expect(entry()).toBeNull();
    expect(screen.queryByText(/a clinic that isn't linked to your account/)).toBeNull();
  });

  it('its address leads home when sharing is off', async () => {
    const { view } = open({ [SHARES]: refused(404, 'NOT_FOUND'), [ME]: () => json(200, { ...PROFILE, record_sharing: undefined }) });
    await waitFor(() => expect(view.path()).toBe('/portal'));
  });
});
