import { act, fireEvent, screen, within } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { json, requestsTo, type Handler } from '../../test-backend';
import { MONA, openAs, UNKNOWN } from './testKit';

// The doctor's side, in the patient's file: asking with a QR, and what the screen knows while it waits.

const toCanvas = vi.hoisted(() => vi.fn());
vi.mock('qrcode', () => ({ toCanvas, default: { toCanvas } }));

const SHARE = '/api/v1/patients/41/record-share';
const ASK = `${SHARE}/requests`;
const LINK = 'https://app.carepath.test/portal/share#token=code-1';
const ASK_BUTTON = 'Ask for their record from other clinics';
const OVER = "The code's time is over, and no record was opened. You can make a new one.";

const state = (value: string, more = {}) => () => json(200, { state: value, ...more });
const asked = () => json(201, { share_link: LINK, expires_at: '2026-12-31T10:05:00Z' });
const refused = (status: number, code: string) => () => json(status, { status, error: 'x', message: 'x', code });
const openFile = (handlers: Record<string, Handler>, staffTypes = ['DOCTOR'], path = '/staff/patients/41') =>
  openAs(staffTypes, path, handlers);

/** Lets answers arrive, without moving the clock. */
const settle = () => act(async () => void (await vi.advanceTimersByTimeAsync(0)));
const wait = (seconds: number) => act(async () => void (await vi.advanceTimersByTimeAsync(seconds * 1000)));
const shown = async (find: () => HTMLElement) => {
  for (let i = 0; i < 50; i++) {
    try {
      return find();
    } catch {
      await settle();
    }
  }
  return find();
};
const ask = async () => {
  fireEvent.click(await shown(() => screen.getByRole('button', { name: ASK_BUTTON })));
  await settle();
  await settle();
};

let hidden = false;

beforeEach(() => {
  vi.useFakeTimers();
  vi.setSystemTime(new Date('2026-12-31T10:00:00Z'));
  hidden = false;
  vi.spyOn(document, 'hidden', 'get').mockImplementation(() => hidden);
  localStorage.clear();
  toCanvas.mockReset().mockResolvedValue(undefined);
});
afterEach(() => {
  vi.useRealTimers();
  vi.restoreAllMocks();
});

describe('who sees the panel', () => {
  it('nobody, when sharing is off: the address answers like one that does not exist', async () => {
    const { fetchMock } = openFile({ [SHARE]: refused(404, 'NOT_FOUND') });
    await shown(() => screen.getByRole('heading', { name: 'Mona Ali' }));
    await wait(60);
    expect(requestsTo(fetchMock, SHARE)).toHaveLength(1);
    expect(screen.queryByText('Record from other clinics')).toBeNull();
    expect(screen.queryByRole('button', { name: ASK_BUTTON })).toBeNull();
  });

  it.each([
    ['a nurse', ['NURSE'], {}],
    ['reception', ['RECEPTIONIST'], {}],
    ['a doctor whose licence is not verified', ['DOCTOR'], { '/api/v1/me/licence': () => json(200, { status: 'PENDING' }) }],
    ['a file without a national ID', ['DOCTOR'], { '/api/v1/patients/41': () => json(200, { ...MONA, identifier_type: 'PASSPORT' }) }],
    [
      'a file linked to another',
      ['DOCTOR'],
      { '/api/v1/patients/41': () => json(200, { ...UNKNOWN, id: 41, full_name: 'Mona Ali', identifier_type: 'NATIONAL_ID', linked_to: { id: 9, file_no: 3 } }) },
    ],
  ])('not %s, and nothing is asked', async (_who, staffTypes, handlers) => {
    const { fetchMock } = openFile({ [SHARE]: state('NONE'), ...(handlers as Record<string, Handler>) }, staffTypes as string[]);
    await shown(() => screen.getByRole('heading', { name: 'Mona Ali' }));
    await wait(1);
    expect(requestsTo(fetchMock, SHARE)).toHaveLength(0);
    expect(screen.queryByText('Record from other clinics')).toBeNull();
  });

  it('a state that did not arrive is asked for again, quietly', async () => {
    let tries = 0;
    openFile({ [SHARE]: () => (++tries === 1 ? json(502, {}) : json(200, { state: 'NONE' })) });
    await shown(() => screen.getByRole('heading', { name: 'Mona Ali' }));
    await settle();
    expect(screen.queryByRole('button', { name: ASK_BUTTON })).toBeNull();
    await wait(10);
    await shown(() => screen.getByRole('button', { name: ASK_BUTTON }));
  });
});

describe('asking with a code', () => {
  it('shows the code with its time and what the patient sees, and the link nowhere else', async () => {
    const { fetchMock } = openFile({ [SHARE]: state('WAITING'), [ASK]: asked });
    await shown(() => screen.getByRole('button', { name: ASK_BUTTON }));
    expect(requestsTo(fetchMock, ASK)).toHaveLength(0);
    await ask();
    const dialog = within(screen.getByRole('dialog', { name: 'Record from other clinics' }));
    await shown(() => dialog.getByRole('img', { name: "Ask the patient to scan this with their phone's camera" }));
    await vi.waitFor(() => expect(toCanvas.mock.calls[0]?.[1]).toBe(LINK));
    expect(dialog.getByText('Waiting for the patient…')).toBeInTheDocument();
    expect(dialog.getByText('The patient sees your name and your clinic, and decides.')).toBeInTheDocument();
    expect(dialog.getByTestId('code-time')).toHaveTextContent('Works for 5:00');
    await wait(28);
    expect(dialog.getByTestId('code-time')).toHaveTextContent('Works for 4:32');
    expect(document.body.innerHTML).not.toContain('code-1');
    expect(JSON.stringify({ ...localStorage, ...sessionStorage })).not.toContain('code-1');
  });

  it('counts from the answer, so a laptop with a wrong clock still shows five minutes', async () => {
    vi.setSystemTime(new Date('2026-12-31T13:00:00Z'));
    openFile({ [SHARE]: state('WAITING'), [ASK]: asked });
    await ask();
    expect(screen.getByTestId('code-time')).toHaveTextContent('Works for 5:00');
    await wait(9);
    expect(screen.queryByText(OVER)).toBeNull();
  });

  it('asks every 3 seconds, and opens the record by itself when the patient agrees', async () => {
    let now = 'NONE';
    const { fetchMock, view } = openFile({
      [SHARE]: () => json(200, { state: now, until: '2027-01-01T10:00:00Z' }),
      [ASK]: () => {
        now = 'WAITING';
        return asked();
      },
      [`${SHARE}/record`]: () => json(200, { until: '2027-01-01T10:00:00Z', clinics: [] }),
    });
    await ask();
    const before = requestsTo(fetchMock, SHARE).length;
    await wait(9);
    expect(requestsTo(fetchMock, SHARE).length - before).toBe(3);
    now = 'OPEN';
    await wait(3);
    expect(view.path()).toBe('/staff/patients/41/other-clinics');
    expect(screen.queryByRole('dialog')).toBeNull();
  });

  it('when the time is over it says so, the code goes, and a new one can be made', async () => {
    let now = 'NONE';
    const { fetchMock } = openFile({
      [SHARE]: () => json(200, { state: now }),
      [ASK]: () => {
        now = 'WAITING';
        return asked();
      },
    });
    await ask();
    await shown(() => screen.getByRole('img'));
    now = 'NONE';
    await wait(3);
    expect(screen.getByText(OVER)).toBeInTheDocument();
    expect(screen.queryByRole('img')).toBeNull();
    expect(screen.queryByText('Waiting for the patient…')).toBeNull();
    const polls = requestsTo(fetchMock, SHARE).length;
    await wait(30);
    expect(requestsTo(fetchMock, SHARE)).toHaveLength(polls);

    fireEvent.click(screen.getByRole('button', { name: 'Make a new code' }));
    await settle();
    await shown(() => screen.getByRole('img'));
    expect(requestsTo(fetchMock, ASK)).toHaveLength(2);
    expect(screen.queryByText(OVER)).toBeNull();
  });

  it('never says that the time is over while the server does not answer: the patient may have agreed', async () => {
    let down = false;
    let now = 'NONE';
    const { view } = openFile({
      [SHARE]: () => {
        if (down) throw new TypeError('offline');
        return json(200, { state: now });
      },
      [ASK]: () => {
        now = 'WAITING';
        return asked();
      },
      [`${SHARE}/record`]: () => json(200, { until: '2027-01-01T10:00:00Z', clinics: [] }),
    });
    await ask();
    down = true;
    await wait(301);
    expect(screen.queryByText(OVER)).toBeNull();
    expect(screen.getByText("We can't reach the server. Trying again…")).toBeInTheDocument();
    down = false;
    now = 'OPEN';
    await wait(3);
    expect(view.path()).toBe('/staff/patients/41/other-clinics');
  });

  it('asks nothing while the page is hidden, and at once when it is seen again', async () => {
    let now = 'NONE';
    const { fetchMock } = openFile({
      [SHARE]: () => json(200, { state: now }),
      [ASK]: () => {
        now = 'WAITING';
        return asked();
      },
    });
    await ask();
    hidden = true;
    const before = requestsTo(fetchMock, SHARE).length;
    await wait(30);
    expect(requestsTo(fetchMock, SHARE)).toHaveLength(before);
    hidden = false;
    fireEvent(document, new Event('visibilitychange'));
    await settle();
    expect(requestsTo(fetchMock, SHARE)).toHaveLength(before + 1);
  });

  it('after Cancel the code still works, so a yes that comes later shows in the panel', async () => {
    let now = 'NONE';
    const { view } = openFile({
      [SHARE]: () => json(200, { state: now, ...(now === 'OPEN' ? { until: '2027-01-01T10:00:00Z' } : {}) }),
      [ASK]: () => {
        now = 'WAITING';
        return asked();
      },
    });
    await ask();
    fireEvent.click(screen.getByRole('button', { name: 'Cancel' }));
    expect(screen.queryByRole('dialog')).toBeNull();
    await settle();
    now = 'OPEN';
    await wait(3);
    expect(view.path()).toBe('/staff/patients/41');
    expect(screen.getByRole('link', { name: 'Open their record from other clinics' })).toBeInTheDocument();
  });

  it.each([
    [429, 'RATE_LIMITED', "You've made many codes in the last hour. Try again later."],
    [400, 'PORTAL_NEEDS_NATIONAL_ID', 'Only a file with a national ID can ask.'],
    [500, 'X', 'Something went wrong. Try again in a moment.'],
  ])('a refusal %i %s is said in words, and no code shows', async (status, code, words) => {
    openFile({ [SHARE]: state('NONE'), [ASK]: refused(status, code) });
    await ask();
    expect(within(screen.getByRole('dialog')).getByRole('alert')).toHaveTextContent(words);
    expect(screen.queryByRole('img')).toBeNull();
    expect(screen.queryByText('Waiting for the patient…')).toBeNull();
  });

  it('a code that could not be drawn says so, instead of waiting for nobody', async () => {
    toCanvas.mockRejectedValue(new Error('no canvas'));
    openFile({ [SHARE]: state('WAITING'), [ASK]: asked });
    await ask();
    await shown(() => screen.getByText("The code couldn't be drawn. Close this window and try again."));
  });
});

it('an open share leads to the record, with its end', async () => {
  openFile({ [SHARE]: state('OPEN', { until: '2026-12-31T18:15:00Z' }) });
  const link = await shown(() => screen.getByRole('link', { name: 'Open their record from other clinics' }));
  expect(link).toHaveAttribute('href', '/staff/patients/41/other-clinics');
  expect(screen.getByText('Open until 31 December 2026 at 20:15')).toBeInTheDocument();
  expect(screen.queryByRole('button', { name: ASK_BUTTON })).toBeNull();
});

describe('asking again while a share is open', () => {
  const AGAIN = 'Ask again';
  const OVER_STILL_OPEN = "The code's time is over. What the patient shared before is still open.";
  const FIRST = '2026-12-31T18:15:00Z';
  const SECOND = '2027-01-01T10:00:00Z';
  /** The server: a code can wait beside the open share. */
  const server = (now: Record<string, unknown>) => ({
    [SHARE]: () => json(200, now),
    [ASK]: () => {
      if (now.state === 'OPEN') now.new_code_waiting = true;
      else now.state = 'WAITING';
      return asked();
    },
    [`${SHARE}/record`]: () => json(200, { until: now.until, clinics: [] }),
  });
  const askAgain = async () => {
    fireEvent.click(await shown(() => screen.getByRole('button', { name: AGAIN })));
    await settle();
    await settle();
  };

  it('can be done beside opening the record, and says what a new yes does', async () => {
    openFile(server({ state: 'OPEN', until: FIRST }));
    await shown(() => screen.getByRole('button', { name: AGAIN }));
    expect(screen.getByRole('link', { name: 'Open their record from other clinics' })).toBeInTheDocument();
    expect(screen.getByText('If a clinic is missing, ask again. What the patient agrees to then replaces this.')).toBeInTheDocument();
  });

  it('the code stays while the patient decides, and a yes opens the new share', async () => {
    const now: Record<string, unknown> = { state: 'OPEN', until: FIRST };
    const { view } = openFile(server(now));
    await askAgain();
    await shown(() => screen.getByRole('img'));
    await wait(30);
    expect(view.path()).toBe('/staff/patients/41');
    expect(screen.getByText('Waiting for the patient…')).toBeInTheDocument();
    Object.assign(now, { until: SECOND, new_code_waiting: undefined });
    await wait(3);
    expect(view.path()).toBe('/staff/patients/41/other-clinics');
  });

  it('without a yes it says that the time is over, and that the older share is still open', async () => {
    const now: Record<string, unknown> = { state: 'OPEN', until: FIRST };
    const { view } = openFile(server(now));
    await askAgain();
    now.new_code_waiting = undefined;
    await wait(3);
    expect(screen.getByText(OVER_STILL_OPEN)).toBeInTheDocument();
    expect(screen.queryByText(OVER)).toBeNull();
    expect(view.path()).toBe('/staff/patients/41');
  });

  it('the patient stopped the older share meanwhile: the code goes on, and nothing opens without a yes', async () => {
    const now: Record<string, unknown> = { state: 'OPEN', until: FIRST };
    const { view } = openFile(server(now));
    await askAgain();
    Object.assign(now, { state: 'WAITING', new_code_waiting: undefined });
    await wait(6);
    expect(screen.getByRole('img')).toBeInTheDocument();
    now.state = 'NONE';
    await wait(3);
    expect(screen.getByText(OVER)).toBeInTheDocument();
    expect(view.path()).toBe('/staff/patients/41');
  });

  it('after Cancel the panel follows the code, and shows the new end', async () => {
    const now: Record<string, unknown> = { state: 'OPEN', until: FIRST };
    openFile(server(now));
    await askAgain();
    fireEvent.click(screen.getByRole('button', { name: 'Cancel' }));
    await settle();
    Object.assign(now, { until: SECOND, new_code_waiting: undefined });
    await wait(3);
    expect(screen.getByText('Open until 1 January 2027 at 12:00')).toBeInTheDocument();
  });

  // The panel doesn't ask while nothing waits, so what it shows may be old.
  it('a share that was opened from another window is not taken for the yes to this code', async () => {
    const now: Record<string, unknown> = { state: 'NONE' };
    const { view } = openFile(server(now));
    await shown(() => screen.getByRole('button', { name: ASK_BUTTON }));
    Object.assign(now, { state: 'OPEN', until: FIRST });
    await ask();
    await wait(6);
    expect(view.path()).toBe('/staff/patients/41');
    expect(screen.getByRole('img')).toBeInTheDocument();
  });

  it('no code is made when the state before it is not known', async () => {
    let down = false;
    const now = { state: 'OPEN', until: FIRST };
    const handlers = server(now);
    const { fetchMock } = openFile({
      ...handlers,
      [SHARE]: () => {
        if (down) throw new TypeError('offline');
        return json(200, now);
      },
    });
    await shown(() => screen.getByRole('button', { name: AGAIN }));
    down = true;
    await askAgain();
    expect(within(screen.getByRole('dialog')).getByRole('alert')).toHaveTextContent("We couldn't reach the server. Check your connection and try again.");
    expect(requestsTo(fetchMock, ASK)).toHaveLength(0);
  });

  it('in Arabic', async () => {
    openAs(['DOCTOR'], '/staff/patients/41', server({ state: 'OPEN', until: FIRST }), 'ar');
    await shown(() => screen.getByRole('button', { name: 'اطلب تاني' }));
    expect(screen.getByText('لو فيه عيادة ناقصة، اطلب تاني. اللي المريض هيوافق عليه ساعتها بيحل محل ده.')).toBeInTheDocument();
  });
});

it('a trial says so, in the panel and beside the code', async () => {
  openFile({ [SHARE]: state('NONE', { trial: true }), [ASK]: asked });
  await shown(() => screen.getByText('Trial. Made-up data only.'));
  await ask();
  expect(within(screen.getByRole('dialog')).getByText('Trial. Made-up data only.')).toBeInTheDocument();
});

it('in Arabic', async () => {
  openAs(['DOCTOR'], '/staff/patients/41', { [SHARE]: state('NONE', { trial: true }), [ASK]: asked }, 'ar');
  fireEvent.click(await shown(() => screen.getByRole('button', { name: 'اطلب ملفه من العيادات التانية' })));
  await settle();
  await settle();
  const dialog = within(screen.getByRole('dialog', { name: 'ملفه من العيادات التانية' }));
  expect(dialog.getByText('خلّي المريض يصوّر الكود ده بكاميرا موبايله')).toBeInTheDocument();
  expect(dialog.getByTestId('code-time')).toHaveTextContent('الكود شغّال لمدة 5:00');
  expect(dialog.getByText('مستنيين المريض…')).toBeInTheDocument();
  expect(dialog.getByText('المريض هيشوف اسمك وعيادتك، وهو اللي يقرر.')).toBeInTheDocument();
  expect(dialog.getByText('تجربة. بيانات وهمية بس.')).toBeInTheDocument();
  expect(document.documentElement.dir).toBe('rtl');
});
