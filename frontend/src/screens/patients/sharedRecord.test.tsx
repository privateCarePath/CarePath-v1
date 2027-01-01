import { act, fireEvent, screen, within } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { json, requestsTo, type Handler } from '../../test-backend';
import { openAs } from './testKit';

// The record a patient shared, on the doctor's screen: what it says, and every way it leaves the screen.

const SHARE = '/api/v1/patients/41/record-share';
const RECORD = `${SHARE}/record`;
const PAGE = '/staff/patients/41/other-clinics';
const UNTIL = '2026-12-31T18:15:00Z';
const SENTENCE = 'This is what the patient agreed to share. It may not be their whole medical history.';
const ENDED = 'The sharing has ended, and the record is closed.';

const SHARED = {
  until: UNTIL,
  clinics: [
    {
      clinic: 'Nile Clinic',
      allergies: { state: 'LISTED', lines: [{ substance: 'Penicillin', reaction: 'rash', recorded_at: '2026-12-03T10:00:00Z' }] },
      visits: [
        {
          doctor_name: 'Mona Adel',
          doctor_specialty: 'Neurology',
          department_name: 'Clinic 2',
          visit_datetime: '2026-12-12T10:00:00Z',
          diagnosis: 'Migraine',
          notes: 'Headache for a week',
          created_at: '2026-12-12T10:10:00Z',
          corrections: [
            {
              doctor_name: 'Mona Adel',
              diagnosis: 'Tension headache',
              notes: 'No aura',
              reason: 'The picture changed',
              created_at: '2026-12-14T09:00:00Z',
              report: {
                reason: 'ATTENDED_BUT_CONTENT_WRONG',
                detail: 'It was two weeks',
                reported_at: '2026-12-15T09:00:00Z',
                answers: [{ kind: 'REPLY', body: 'We will look at it', created_at: '2026-12-16T09:00:00Z' }],
              },
            },
          ],
        },
      ],
    },
    { clinic: 'عيادة الدلتا', allergies: { state: 'NOT_RECORDED', lines: [] }, visits: [] },
    { clinic: 'Giza Clinic', allergies: { state: 'NONE_KNOWN', lines: [], none_known_at: '2026-12-05T10:00:00Z' }, visits: [] },
  ],
};

const openState = (more = {}) => () => json(200, { state: 'OPEN', until: UNTIL, ...more });
const refused = (status: number, code: string) => () => json(status, { status, error: 'x', message: 'x', code });
const openPage = (handlers: Record<string, Handler> = {}, locale: 'ar' | 'en' = 'en') =>
  openAs(['DOCTOR'], PAGE, { [SHARE]: openState(), [RECORD]: () => json(200, SHARED), ...handlers }, locale);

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
/** Nothing a clinic wrote is anywhere in the page, seen or not. */
const gone = () => {
  for (const words of ['Migraine', 'Penicillin', 'Nile Clinic', 'It was two weeks']) expect(document.documentElement.innerHTML).not.toContain(words);
};

beforeEach(() => {
  vi.useFakeTimers();
  vi.setSystemTime(new Date('2026-12-31T10:00:00Z'));
  localStorage.clear();
});
afterEach(() => {
  vi.useRealTimers();
  vi.restoreAllMocks();
});

describe('what it says', () => {
  it('whose it is, that it comes from other clinics, until when, and the sentence that is always there', async () => {
    openPage();
    await shown(() => screen.getByRole('heading', { level: 1, name: 'Mona Ali: from other clinics' }));
    expect(screen.getByText('Open until 31 December 2026 at 20:15')).toBeInTheDocument();
    expect(screen.getByText(SENTENCE)).toBeInTheDocument();
    expect(screen.getByRole('link', { name: "Back to the patient's file" })).toHaveAttribute('href', '/staff/patients/41');
    expect(document.title).not.toContain('Mona');
  });

  it('each clinic on its own, with visits, notes, corrections, and the report with its answer', async () => {
    openPage();
    const nile = within(await shown(() => screen.getByRole('region', { name: 'Nile Clinic' })));
    for (const words of ['Penicillin', 'rash', 'Migraine', 'Headache for a week', 'Mona Adel', 'Neurology', 'Clinic 2']) {
      expect(nile.getAllByText(words).length).toBeGreaterThan(0);
    }
    const correction = within(nile.getByRole('group', { name: 'Correction' }));
    for (const words of ['Tension headache', 'No aura', 'The picture changed', 'Patient reported a problem', 'It was two weeks', 'The clinic answered', 'We will look at it']) {
      expect(correction.getByText(words)).toBeInTheDocument();
    }
    expect(nile.queryByText('عيادة الدلتا')).toBeNull();
  });

  it('a clinic that wrote nothing never reads as "none"', async () => {
    openPage();
    const delta = within(await shown(() => screen.getByRole('region', { name: 'عيادة الدلتا' })));
    expect(delta.getByText("No allergies written here. That doesn't mean the patient has none.")).toBeInTheDocument();
    expect(delta.getByText("No visits to show from this clinic. That doesn't mean there were none.")).toBeInTheDocument();
    const giza = within(screen.getByRole('region', { name: 'Giza Clinic' }));
    expect(giza.getByText('No known allergies')).toBeInTheDocument();
    expect(giza.getByText('written 5 December 2026')).toBeInTheDocument();
  });

  it('keeps its sentence when no clinic is left', async () => {
    openPage({ [RECORD]: () => json(200, { until: UNTIL, clinics: [] }) });
    await shown(() => screen.getByText('No clinic is left in what the patient shared.'));
    expect(screen.getByText(SENTENCE)).toBeInTheDocument();
  });

  it('a correction whose first version is gone says that it is one', async () => {
    const visit = { ...SHARED.clinics[0].visits[0], corrections: [], correction_reason: 'Wrong patient written' };
    openPage({ [RECORD]: () => json(200, { until: UNTIL, clinics: [{ ...SHARED.clinics[0], visits: [visit] }] }) });
    await shown(() => screen.getByText('Wrong patient written'));
    expect(screen.getByText('Correction')).toBeInTheDocument();
  });

  it('only reads: one read, no button but those of the page, and a printout is one line', async () => {
    const { fetchMock } = openPage();
    await shown(() => screen.getByRole('region', { name: 'Nile Clinic' }));
    await wait(40);
    expect(requestsTo(fetchMock, RECORD)).toHaveLength(1);
    const main = within(screen.getByRole('main'));
    expect(main.queryAllByRole('button')).toHaveLength(0);
    expect(screen.getByText("This page can't be printed.")).toHaveClass('print-refused');
    expect(screen.getByRole('region', { name: 'Nile Clinic' }).closest('.shared-record')).not.toBeNull();
  });

  it('a trial says so', async () => {
    openPage({ [SHARE]: openState({ trial: true }) });
    await shown(() => screen.getByText('Trial. Made-up data only.'));
  });

  it('in Arabic', async () => {
    openPage({}, 'ar');
    await shown(() => screen.getByRole('heading', { level: 1, name: 'Mona Ali: ملفه من العيادات التانية' }));
    expect(screen.getByText('ده اللي المريض وافق يشاركه، وممكن ميكونش كل تاريخه المرضي.')).toBeInTheDocument();
    expect(screen.getByText(/^مفتوح لحد 31 ديسمبر 2026/)).toBeInTheDocument();
    expect(screen.getByText('الصفحة دي مش للطباعة.')).toBeInTheDocument();
  });
});

describe('how it leaves the screen', () => {
  it.each(['NONE', 'WAITING'])('the patient stopped it while it was open (%s): gone at the next question', async (after) => {
    let now = 'OPEN';
    const { fetchMock } = openPage({ [SHARE]: () => json(200, { state: now, until: UNTIL }) });
    await shown(() => screen.getByRole('region', { name: 'Nile Clinic' }));
    now = after;
    await wait(15);
    expect(screen.getByText(ENDED)).toBeInTheDocument();
    gone();
    expect(screen.queryByRole('button', { name: 'Open it again' })).toBeNull();
    const asked = requestsTo(fetchMock, SHARE).length;
    await wait(120);
    expect(requestsTo(fetchMock, SHARE)).toHaveLength(asked);
  });

  it('the patient agreed to a newer request, which may have fewer clinics: it says so, and opens that only on a press', async () => {
    let until = UNTIL;
    const { fetchMock } = openPage({
      [SHARE]: () => json(200, { state: 'OPEN', until }),
      [RECORD]: () => json(200, until === UNTIL ? SHARED : { until, clinics: [SHARED.clinics[2]] }),
    });
    await shown(() => screen.getByRole('region', { name: 'Nile Clinic' }));
    until = '2026-12-31T20:00:00Z';
    await wait(15);
    expect(screen.getByText('The patient agreed to a newer request, so this record is closed.')).toBeInTheDocument();
    expect(screen.queryByText(ENDED)).toBeNull();
    gone();
    await wait(30);
    expect(requestsTo(fetchMock, RECORD)).toHaveLength(1);

    fireEvent.click(screen.getByRole('button', { name: 'Open what they share now' }));
    await shown(() => screen.getByRole('region', { name: 'Giza Clinic' }));
    expect(requestsTo(fetchMock, RECORD)).toHaveLength(2);
    gone();
  });

  it('the address stopped answering (sharing switched off)', async () => {
    let off = false;
    openPage({ [SHARE]: () => (off ? refused(404, 'NOT_FOUND')() : openState()()) });
    await shown(() => screen.getByRole('region', { name: 'Nile Clinic' }));
    off = true;
    await wait(15);
    expect(screen.getByText(ENDED)).toBeInTheDocument();
    gone();
  });

  it('no answer for 60 seconds; a shorter cut changes nothing', async () => {
    let down = false;
    openPage({
      [SHARE]: () => {
        if (down) throw new TypeError('offline');
        return openState()();
      },
    });
    await shown(() => screen.getByRole('region', { name: 'Nile Clinic' }));
    down = true;
    await wait(40);
    expect(screen.getByRole('region', { name: 'Nile Clinic' })).toBeInTheDocument();
    down = false;
    await wait(8);
    down = true;
    await wait(50);
    expect(screen.getByRole('region', { name: 'Nile Clinic' })).toBeInTheDocument();
    await wait(11);
    expect(screen.getByText("We can't check that the sharing is still open, so the record is closed.")).toBeInTheDocument();
    gone();
  });

  it('nobody touched the screen for 5 minutes; opening it again is a new read', async () => {
    const { fetchMock } = openPage();
    await shown(() => screen.getByRole('region', { name: 'Nile Clinic' }));
    await wait(290);
    fireEvent.keyDown(document.body, { key: 'ArrowDown' });
    await wait(290);
    expect(screen.getByRole('region', { name: 'Nile Clinic' })).toBeInTheDocument();
    await wait(11);
    expect(screen.getByText('The record was closed because nobody was using the screen.')).toBeInTheDocument();
    gone();
    expect(requestsTo(fetchMock, RECORD)).toHaveLength(1);
    fireEvent.click(screen.getByRole('button', { name: 'Open it again' }));
    await shown(() => screen.getByRole('region', { name: 'Nile Clinic' }));
    expect(requestsTo(fetchMock, RECORD)).toHaveLength(2);
  });

  // The clock of a laptop that ran fast is corrected, or somebody sets it by hand.
  it('the clock goes back an hour: a stopped record still closes within 15 seconds', async () => {
    let state = openState();
    openPage({ [SHARE]: () => state() });
    await shown(() => screen.getByRole('region', { name: 'Nile Clinic' }));
    vi.setSystemTime(Date.now() - 60 * 60_000);
    state = () => json(200, { state: 'NONE' });
    await wait(16);
    expect(screen.getByText(ENDED)).toBeInTheDocument();
    gone();
  });

  it('the clock goes back an hour: silence and an empty chair still close it', async () => {
    let down = false;
    openPage({
      [SHARE]: () => {
        if (down) throw new TypeError('offline');
        return openState()();
      },
    });
    await shown(() => screen.getByRole('region', { name: 'Nile Clinic' }));
    down = true;
    vi.setSystemTime(Date.now() - 60 * 60_000);
    await wait(61);
    gone();
    down = false;
    fireEvent.click(screen.getByRole('button', { name: 'Open it again' }));
    await shown(() => screen.getByRole('region', { name: 'Nile Clinic' }));
    vi.setSystemTime(Date.now() - 60 * 60_000);
    await wait(301);
    expect(screen.getByText('The record was closed because nobody was using the screen.')).toBeInTheDocument();
    gone();
  });

  it('a laptop that slept closes it as soon as it wakes', async () => {
    openPage();
    await shown(() => screen.getByRole('region', { name: 'Nile Clinic' }));
    vi.setSystemTime(new Date('2026-12-31T12:00:00Z'));
    fireEvent(document, new Event('visibilitychange'));
    await settle();
    gone();
  });
});

describe('when it does not open', () => {
  it('nothing is shared: it says so, and no record is read', async () => {
    const { fetchMock } = openPage({ [SHARE]: () => json(200, { state: 'NONE' }) });
    await shown(() => screen.getByText(ENDED));
    expect(requestsTo(fetchMock, RECORD)).toHaveLength(0);
  });

  it('it ended between the question and the read', async () => {
    openPage({ [RECORD]: refused(404, 'RECORD_SHARE_NOT_FOUND') });
    await shown(() => screen.getByText(ENDED));
  });

  it('a read that failed never looks like an empty record', async () => {
    let tries = 0;
    openPage({ [RECORD]: () => (++tries === 1 ? json(500, { code: 'INTERNAL_ERROR' }) : json(200, SHARED)) });
    await shown(() => screen.getByText("The record couldn't be loaded. That doesn't mean it is empty."));
    fireEvent.click(screen.getByRole('button', { name: 'Try again' }));
    await shown(() => screen.getByRole('region', { name: 'Nile Clinic' }));
  });

  it('too many reads says how long to wait', async () => {
    openPage({ [RECORD]: refused(429, 'RATE_LIMITED') });
    await shown(() => screen.getByText("You've opened many records in a short time. Wait 10 minutes and try again."));
  });
});
