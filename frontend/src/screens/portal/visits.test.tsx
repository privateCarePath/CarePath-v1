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
    '/api/v1/portal/allergies': () => json(200, []),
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

const CONFIRM = `${VISITS}/9/confirm`;
const DISPUTE = `${VISITS}/9/dispute`;
const CONFIRMED = { state: 'CONFIRMED', reviewed_at: '2026-12-23T09:00:00Z', answers: [] };
const DISPUTED = {
  state: 'DISPUTED',
  reason: 'ATTENDED_BUT_CONTENT_WRONG',
  detail: 'The dose is wrong.\nIt is one a day.',
  reviewed_at: '2026-12-21T09:00:00Z',
  answers: [],
};
const answer = (kind: string, body: string) => ({ kind, body, created_at: '2026-12-22T10:00:00Z' });
/** The page's visit with a review on its newest version. */
const reviewed = (review: object) => ({ ...FLU_FULL, corrections: [{ ...FLU_FULL.corrections[0], review }] });
const RIGHT = 'This is right';
const WRONG = "Something's wrong";
const SEND = 'Send the report';

const button = (name: string) => screen.findByRole('button', { name });
const dialog = () => within(screen.getByRole('dialog'));
const noButtons = () => {
  expect(screen.queryByRole('button', { name: RIGHT })).not.toBeInTheDocument();
  expect(screen.queryByRole('button', { name: WRONG })).not.toBeInTheDocument();
};

/** Serves the visit page from a value a test can change, as the server's record changes. */
function visitThatChanges(first: object) {
  let now = first;
  return { read: () => json(200, now), becomes: (next: object) => (now = next) };
}

describe('checking a visit', () => {
  it('the newest version waits for a check', async () => {
    const { fetchMock } = open('/portal/visits/8', { [CONFIRM]: () => json(200, CONFIRMED) });
    const correction = within(await screen.findByRole('group', { name: 'Correction' }));
    expect(correction.getByRole('button', { name: WRONG })).toBeInTheDocument();
    expect(screen.getAllByRole('button', { name: RIGHT })).toHaveLength(1);

    await userEvent.click(correction.getByRole('button', { name: RIGHT }));
    await userEvent.click(dialog().getByRole('button', { name: RIGHT }));

    const saved = await screen.findByText('You confirmed this');
    expect(requestsTo(fetchMock, CONFIRM)).toHaveLength(1);
    expect(requestsTo(fetchMock, `${VISITS}/8/confirm`)).toEqual([]);
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
    noButtons();
    // The button that opened the dialog is gone, so the keyboard lands on what replaced it.
    await waitFor(() => expect(saved.closest('.visit-review')).toHaveFocus());
  });

  it('a visit with no corrections is checked by its own id', async () => {
    const { fetchMock } = open('/portal/visits/8', {
      [`${VISITS}/8`]: () => json(200, { ...FLU_FULL, corrections: [] }),
      [`${VISITS}/8/confirm`]: () => json(200, CONFIRMED),
    });
    await userEvent.click(await button(RIGHT));
    await userEvent.click(dialog().getByRole('button', { name: RIGHT }));
    expect(await screen.findByText('You confirmed this')).toBeInTheDocument();
    expect(requestsTo(fetchMock, `${VISITS}/8/confirm`)).toHaveLength(1);
  });

  it.each([
    ['a reviewed visit', reviewed(CONFIRMED), 'You confirmed this'],
    [
      'a withdrawn visit',
      { ...FLU_FULL, corrections: [], withdrawn: true, review: DISPUTED },
      'The clinic withdrew this visit',
    ],
  ])('no buttons on %s', async (_, visit, shows) => {
    open('/portal/visits/8', { [`${VISITS}/8`]: () => json(200, visit) });
    expect(await screen.findByText(shows)).toBeInTheDocument();
    noButtons();
  });

  it('confirming asks first', async () => {
    let send: (res: Response) => void = () => {};
    const { fetchMock } = open('/portal/visits/8', { [CONFIRM]: () => new Promise<Response>((r) => (send = r)) });
    await userEvent.click(await button(RIGHT));
    expect(dialog().getByText("You can't change this later.")).toBeInTheDocument();
    expect(requestsTo(fetchMock, CONFIRM)).toEqual([]);

    await userEvent.click(dialog().getByRole('button', { name: 'Back' }));
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
    expect(requestsTo(fetchMock, CONFIRM)).toEqual([]);

    await userEvent.click(await button(RIGHT));
    await userEvent.dblClick(dialog().getByRole('button', { name: RIGHT }));
    expect(dialog().getByRole('button', { name: 'Sending…' })).toBeDisabled();
    await userEvent.keyboard('{Escape}');
    expect(screen.getByRole('dialog')).toBeInTheDocument();
    send(json(200, CONFIRMED));
    expect(await screen.findByText('You confirmed this')).toBeInTheDocument();
    expect(requestsTo(fetchMock, CONFIRM)).toHaveLength(1);
  });

  it('a report needs a reason, and words for "Something else"', async () => {
    const sent: unknown[] = [];
    open('/portal/visits/8', {
      [DISPUTE]: (body) => {
        sent.push(body);
        return json(200, { ...DISPUTED, reason: 'OTHER', detail: 'Wrong arm' });
      },
    });
    await userEvent.click(await button(WRONG));
    expect(dialog().getByText("You can't change this later.")).toBeInTheDocument();
    expect(dialog().getAllByRole('radio').map((r) => r.closest('label')?.textContent)).toEqual([
      "I wasn't at the clinic that day",
      "I was there, but what's written is wrong",
      'I saw a different doctor',
      'Something else',
    ]);
    const send = dialog().getByRole('button', { name: SEND });
    const words = dialog().getByRole('textbox', { name: 'What should the clinic know?' });
    expect(words).toHaveAttribute('maxlength', '1000');
    expect(send).toBeDisabled();
    await userEvent.click(dialog().getByRole('radio', { name: 'I saw a different doctor' }));
    expect(send).toBeEnabled();
    await userEvent.click(dialog().getByRole('radio', { name: 'Something else' }));
    expect(send).toBeDisabled();
    await userEvent.type(words, '  {Enter} ');
    expect(send).toBeDisabled();
    await userEvent.type(words, 'Wrong arm ');
    await userEvent.click(send);

    expect(await screen.findByText('You reported a problem')).toBeInTheDocument();
    expect(sent).toEqual([{ reason: 'OTHER', detail: 'Wrong arm' }]);
    expect(screen.getByText('Something else')).toBeInTheDocument();
    expect(screen.getByText('Wrong arm').tagName).toBe('BDI');
    noButtons();
  });

  it('a report with only spaces for words sends none', async () => {
    const sent: unknown[] = [];
    open('/portal/visits/8', {
      [DISPUTE]: (body) => {
        sent.push(body);
        return json(200, { ...DISPUTED, reason: 'I_DID_NOT_ATTEND', detail: undefined });
      },
    });
    await userEvent.click(await button(WRONG));
    await userEvent.click(dialog().getByRole('radio', { name: "I wasn't at the clinic that day" }));
    await userEvent.type(dialog().getByRole('textbox'), '   ');
    await userEvent.click(dialog().getByRole('button', { name: SEND }));
    expect(await screen.findByText("I wasn't at the clinic that day")).toBeInTheDocument();
    expect(sent).toEqual([{ reason: 'I_DID_NOT_ATTEND' }]);
  });

  it('a visit corrected meanwhile', async () => {
    const record = visitThatChanges(FLU_FULL);
    const newer = { ...FLU_FULL.corrections[0], id: 10, diagnosis: 'Pneumonia', reason: 'Second X-ray' };
    open('/portal/visits/8', {
      [`${VISITS}/8`]: record.read,
      [CONFIRM]: () => {
        record.becomes({ ...FLU_FULL, corrections: [...FLU_FULL.corrections, newer] });
        return refusal(409, 'VISIT_CHANGED');
      },
    });
    await userEvent.click(await button(RIGHT));
    await userEvent.click(dialog().getByRole('button', { name: RIGHT }));

    expect(await screen.findByText('Pneumonia')).toBeInTheDocument();
    const notice = screen.getByRole('alert');
    expect(notice).toHaveTextContent('The doctor corrected this visit. Read the new version, then check it.');
    await waitFor(() => expect(notice).toHaveFocus());
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
    expect(screen.getAllByRole('button', { name: RIGHT })).toHaveLength(1);
  });

  it('already reviewed in another tab', async () => {
    const record = visitThatChanges(FLU_FULL);
    open('/portal/visits/8', {
      [`${VISITS}/8`]: record.read,
      [DISPUTE]: () => {
        record.becomes(reviewed(CONFIRMED));
        return refusal(409, 'VISIT_ALREADY_REVIEWED');
      },
    });
    await userEvent.click(await button(WRONG));
    await userEvent.click(dialog().getByRole('radio', { name: 'I saw a different doctor' }));
    await userEvent.click(dialog().getByRole('button', { name: SEND }));
    const saved = await screen.findByText('You confirmed this');
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
    noButtons();
    await waitFor(() => expect(saved.closest('.visit-review')).toHaveFocus());
  });

  it('a correction withdrawn while the patient reads it says so', async () => {
    const record = visitThatChanges(FLU_FULL);
    open('/portal/visits/8', {
      [`${VISITS}/8`]: record.read,
      [CONFIRM]: () => {
        record.becomes({ ...FLU_FULL, corrections: [] });
        return refusal(404, 'VISIT_NOT_FOUND');
      },
      [`${VISITS}/8/confirm`]: () => json(200, CONFIRMED),
    });
    await userEvent.click(await button(RIGHT));
    await userEvent.click(dialog().getByRole('button', { name: RIGHT }));

    const notice = await screen.findByRole('alert');
    expect(notice).toHaveTextContent('The clinic withdrew the version you were reading. This is what stands now.');
    await waitFor(() => expect(notice).toHaveFocus());
    expect(screen.queryByText('Bronchitis')).not.toBeInTheDocument();
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();

    await userEvent.click(await button(RIGHT));
    await userEvent.click(dialog().getByRole('button', { name: RIGHT }));
    expect(await screen.findByText('You confirmed this')).toBeInTheDocument();
    expect(screen.queryByRole('alert')).not.toBeInTheDocument();
  });

  it('a visit withdrawn while sending shows what is left', async () => {
    const record = visitThatChanges(FLU_FULL);
    open('/portal/visits/8', {
      [`${VISITS}/8`]: record.read,
      [CONFIRM]: () => {
        record.becomes({ ...FLU_FULL, corrections: [], withdrawn: true, review: DISPUTED });
        return refusal(404, 'VISIT_NOT_FOUND');
      },
    });
    await userEvent.click(await button(RIGHT));
    await userEvent.click(dialog().getByRole('button', { name: RIGHT }));
    expect(await screen.findByText('The clinic withdrew this visit')).toBeInTheDocument();
    expect(screen.queryByRole('alert')).not.toBeInTheDocument();
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
    expect(document.body).not.toHaveFocus();
  });

  it('a visit gone while sending says so', async () => {
    let calls = 0;
    open('/portal/visits/8', {
      [`${VISITS}/8`]: () => (++calls === 1 ? json(200, FLU_FULL) : refusal(404, 'VISIT_NOT_FOUND')),
      [CONFIRM]: () => refusal(404, 'VISIT_NOT_FOUND'),
    });
    await userEvent.click(await button(RIGHT));
    await userEvent.click(dialog().getByRole('button', { name: RIGHT }));
    expect(await screen.findByText("This visit isn't available.")).toBeInTheDocument();
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
    expect(document.body).not.toHaveFocus();
  });

  it.each([
    ['a network error', () => Promise.reject(new TypeError('offline')), "We couldn't reach the server."],
    ['too many requests', () => refusal(429, 'PORTAL_VISITS_RATE_LIMITED'), 'Wait a minute and try again.'],
    ['missing words', () => refusal(400, 'DISPUTE_DETAIL_REQUIRED'), 'Write a few words about what is wrong.'],
    ['a server fault', () => refusal(500, 'INTERNAL_ERROR'), 'Something went wrong.'],
  ])("the patient's words stay when sending fails: %s", async (_, fail, message) => {
    open('/portal/visits/8', { [DISPUTE]: fail });
    await userEvent.click(await button(WRONG));
    await userEvent.click(dialog().getByRole('radio', { name: 'I saw a different doctor' }));
    await userEvent.type(dialog().getByRole('textbox'), 'It was Dr Omar');
    await userEvent.click(dialog().getByRole('button', { name: SEND }));
    expect(await dialog().findByRole('alert')).toHaveTextContent(message);
    expect(dialog().getByRole('textbox')).toHaveValue('It was Dr Omar');
    expect(dialog().getByRole('radio', { name: 'I saw a different doctor' })).toBeChecked();
    expect(dialog().getByRole('button', { name: SEND })).toBeEnabled();
  });

  it('a session ended while sending returns to the sign-in', async () => {
    let refreshes = 0;
    const { view } = open('/portal/visits/8', {
      [REFRESH]: () => (++refreshes === 1 ? json(200, { token: 'pt-1', expires_in: 900 }) : refusal(401, 'INVALID_REFRESH_TOKEN')),
      [CONFIRM]: () => refusal(401, 'UNAUTHENTICATED'),
    });
    await userEvent.click(await button(RIGHT));
    await userEvent.click(dialog().getByRole('button', { name: RIGHT }));
    await waitFor(() => expect(view.path()).toBe('/portal/login'));
  });
});

describe('what each visit is waiting for', () => {
  const REPORTED = {
    ...FLU,
    review: { ...DISPUTED, answers: [answer('REPLY', 'We checked.\nSee the new version.'), answer('CORRECTION', 'Dose fixed')] },
  };
  const WITHDRAWN = {
    ...FLU,
    id: 6,
    withdrawn: true,
    review: { ...DISPUTED, answers: [answer('WITHDRAWAL', 'Recorded in the wrong file')] },
    corrections: [
      { id: 61, doctor_name: 'د. سلمى', has_notes: false, created_at: '2026-12-22T10:00:00Z', review: { ...DISPUTED, detail: 'Still wrong' } },
    ],
  };

  it('the list says what each visit is waiting for', async () => {
    open('/portal', {
      [VISITS]: () => json(200, [REPORTED, { ...NOTES_ONLY, review: CONFIRMED }, WITHDRAWN]),
    });
    const reported = await card(0);
    // The report stays with the version it was made on; the newer one waits.
    const correction = within(reported.getByRole('group', { name: 'Correction' }));
    expect(correction.getByText('Waiting for your check')).toBeInTheDocument();
    expect(correction.queryByText('You reported a problem')).not.toBeInTheDocument();
    expect(reported.getAllByText('Waiting for your check')).toHaveLength(1);
    expect(reported.getByText('You reported a problem')).toBeInTheDocument();
    expect(reported.getByText("I was there, but what's written is wrong")).toBeInTheDocument();
    expect(reported.getByText(/The dose is wrong\.\s+It is one a day\./).tagName).toBe('BDI');
    expect(reported.getAllByText('The clinic answered')).toHaveLength(2);
    expect(reported.getAllByText('22 December 2026 at 12:00').length).toBeGreaterThan(0);
    expect(reported.getByText(/We checked\./).tagName).toBe('BDI');
    expect(reported.getByText('Dose fixed').tagName).toBe('BDI');

    const confirmed = await card(1);
    expect(confirmed.getByText('You confirmed this')).toBeInTheDocument();
    expect(confirmed.queryByText('Waiting for your check')).not.toBeInTheDocument();

    const withdrawn = await card(2);
    expect(withdrawn.getByText('21 December 2026 at 00:30')).toBeInTheDocument();
    expect(withdrawn.getByText('عيادة النيل')).toBeInTheDocument();
    expect(withdrawn.getAllByText('The clinic withdrew this visit')).toHaveLength(2);
    expect(withdrawn.getByText('Recorded in the wrong file')).toBeInTheDocument();
    expect(withdrawn.getByText('Still wrong')).toBeInTheDocument();
    for (const gone of ['د. هاني', 'د. سلمى', 'Cardiology', 'Seasonal flu', 'Correction', 'Waiting for your check']) {
      expect(withdrawn.queryByText(gone)).not.toBeInTheDocument();
    }
    expect(withdrawn.queryByText("Open the visit to read the doctor's notes.")).not.toBeInTheDocument();
    expect(withdrawn.queryByRole('link')).not.toBeInTheDocument();
    noButtons();
  });

  it.each([
    ['en', 'The clinic withdrew this version of the visit', 'The clinic withdrew this visit'],
    ['ar', 'العيادة سحبت النسخة دي من الزيارة', 'العيادة سحبت الزيارة دي'],
  ] as const)('while another version stands, only the version was withdrawn (%s)', async (locale, version, visit) => {
    const gone = { ...WITHDRAWN, version_only: true };
    const list = open('/portal', { [VISITS]: () => json(200, [{ ...FLU, corrections: [] }, gone]) }, locale);
    const line = await card(1);
    // The corrections under it went with it.
    expect(line.getAllByText(version)).toHaveLength(2);
    expect(screen.queryByText(visit)).not.toBeInTheDocument();
    list.view.unmount();

    open('/portal/visits/6', { [`${VISITS}/6`]: () => json(200, gone) }, locale);
    expect(await screen.findAllByText(version)).toHaveLength(2);
    expect(screen.queryByText(visit)).not.toBeInTheDocument();
  });

  it("a withdrawn visit's own address shows the same", async () => {
    open('/portal/visits/6', {
      [`${VISITS}/6`]: () => json(200, { ...WITHDRAWN, department_name: 'Heart unit', notes: 'x', correction_reason: 'y' }),
    });
    expect(await screen.findByRole('heading', { name: '21 December 2026 at 00:30' })).toBeInTheDocument();
    expect(screen.getAllByText('The clinic withdrew this visit')).toHaveLength(2);
    expect(screen.getByText('Recorded in the wrong file')).toBeInTheDocument();
    for (const gone of ['د. هاني', 'Cardiology', 'Seasonal flu', 'Correction', 'y']) {
      expect(screen.queryByText(gone)).not.toBeInTheDocument();
    }
    expect(screen.queryByText('Heart unit')).not.toBeInTheDocument();
    expect(screen.queryByRole('heading', { name: 'Notes' })).not.toBeInTheDocument();
    noButtons();
  });

  it('a report is read in Arabic, and a report is made in Arabic', async () => {
    const record = visitThatChanges(FLU_FULL);
    open(
      '/portal/visits/8',
      {
        [`${VISITS}/8`]: record.read,
        [DISPUTE]: () => json(200, { ...DISPUTED, answers: [answer('REPLY', 'We will check')] }),
      },
      'ar',
    );
    await userEvent.click(await button('فيها حاجة غلط'));
    expect(dialog().getByText('مش هتقدر تغيّر ده بعدين.')).toBeInTheDocument();
    for (const name of ['مكنتش في العيادة اليوم ده', 'كنت هناك، بس المكتوب غلط', 'اللي كشف عليّا دكتور تاني', 'حاجة تانية']) {
      expect(dialog().getByRole('radio', { name })).toBeInTheDocument();
    }
    await userEvent.click(dialog().getByRole('radio', { name: 'كنت هناك، بس المكتوب غلط' }));
    expect(dialog().getByRole('textbox', { name: 'تحب العيادة تعرف إيه؟' })).toBeInTheDocument();
    await userEvent.click(dialog().getByRole('button', { name: 'ابعت البلاغ' }));
    expect(await screen.findByText('انت بلّغت عن مشكلة')).toBeInTheDocument();
    expect(screen.getByText('العيادة ردّت')).toBeInTheDocument();
    expect(screen.getByText('We will check').tagName).toBe('BDI');
    expect(screen.queryByRole('button', { name: 'دي صح' })).not.toBeInTheDocument();
  });

  it('a visit corrected meanwhile says so in Arabic', async () => {
    open('/portal/visits/8', { [CONFIRM]: () => refusal(409, 'VISIT_CHANGED') }, 'ar');
    await userEvent.click(await button('دي صح'));
    await userEvent.click(dialog().getByRole('button', { name: 'دي صح' }));
    expect(await screen.findByRole('alert')).toHaveTextContent('الدكتور صحّح الزيارة دي. اقرا النسخة الجديدة وبعدين راجعها.');
  });

  it('a correction withdrawn while the patient reads it says so in Arabic', async () => {
    open('/portal/visits/8', { [CONFIRM]: () => refusal(404, 'VISIT_NOT_FOUND') }, 'ar');
    await userEvent.click(await button('دي صح'));
    await userEvent.click(dialog().getByRole('button', { name: 'دي صح' }));
    expect(await screen.findByRole('alert')).toHaveTextContent('العيادة سحبت النسخة اللي كنت بتقراها. دي النسخة الموجودة دلوقتي.');
  });
});
