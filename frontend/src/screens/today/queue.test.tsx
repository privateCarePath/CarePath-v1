import { act, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { json, requestsTo, type Handler } from '../../test-backend';
import { MONA_SUMMARY } from '../patients/testKit';
import { AHMED, BOOK, bodyOf, card, day, DOCTORS, KARIM, line, list, MONA_DOC, OMAR, open, row, said, SARA, step, TODAY } from './testKit';

const ARRIVALS = '/api/v1/appointments/arrivals';
const CALL_NEXT = '/api/v1/appointments/call-next';
const SEARCH = '/api/v1/patients/search?file_no=12';
/** In Cairo, two hours ahead in winter: 17:40 and 18:12. */
const WAITS = { ...SARA, arrived_at: '2026-12-29T15:40:00Z' };
const INSIDE = { ...AHMED, arrived_at: '2026-12-29T15:20:00Z', called_at: '2026-12-29T16:12:00Z' };
/** No answer, until the page gives the request up. */
const hangs: Handler = (_, init) =>
  new Promise<Response>((_answer, reject) => init.signal?.addEventListener('abort', () => reject(new DOMException('aborted', 'AbortError'))));
const later = (ms: number) => act(() => vi.advanceTimersByTimeAsync(ms));
/** Dr. Omar, user 7, on their own list. */
const OWN = { ...MONA_DOC, id: 7 };
const own = (rows: unknown[], more: Record<string, Handler> = {}) => open({ [DOCTORS]: () => json(200, [OWN]), [day(7)]: list(rows), ...more }, ['DOCTOR']);

beforeEach(() => localStorage.clear());
afterEach(() => {
  vi.useRealTimers();
  vi.restoreAllMocks();
});

describe('who is inside and who is next', () => {
  it('tells a doctor both, without reading the list', async () => {
    own([INSIDE, WAITS, OMAR]);
    const inside = await card('With you now');
    expect(inside).toHaveTextContent('Ahmed Ali');
    expect(inside).toHaveTextContent('Called at 18:12');
    expect(within(inside).getByRole('link', { name: 'Open the file Ahmed Ali' })).toHaveAttribute('href', '/staff/patients/41');
    const next = await card('Next patient');
    expect(next).toHaveTextContent('Sara Hassan');
    expect(next).toHaveTextContent('Waiting since 17:40');
    // One at a time.
    expect(within(next).getByRole('button', { name: 'Call Sara Hassan' })).toBeDisabled();
  });

  it('names whom the server names, not the first who waits: that one was sent back', async () => {
    own([], { [day(7)]: () => json(200, { day: TODAY, today: TODAY, next: 4, appointments: [WAITS, row({ id: 4, number: 4, status: 'WAITING', full_name: 'Laila Nour' })] }) });
    expect(await card('Next patient')).toHaveTextContent('Laila Nour');
  });

  it("doesn't say that nobody waits when somebody does and the server named nobody", async () => {
    own([], { [day(7)]: () => json(200, { day: TODAY, today: TODAY, appointments: [WAITS] }) });
    expect(await card('Next patient')).toHaveTextContent("We can't tell right now.");
  });

  it('calls whoever the server says is next, and says who that was', async () => {
    let called = false;
    const { fetchMock } = own([], {
      [day(7)]: () => list(called ? [SARA, { ...OMAR, status: 'WITH_DOCTOR', patient_id: 43 }] : [WAITS])(),
      // Somebody with a lower number arrived since the list was read.
      [CALL_NEXT]: () => ((called = true), json(200, { ...OMAR, status: 'WITH_DOCTOR', patient_id: 43 })),
    });
    await userEvent.click(within(await card('Next patient')).getByRole('button', { name: 'Call Sara Hassan' }));
    await said('Omar Adel: With doctor');
    expect(bodyOf(requestsTo(fetchMock, CALL_NEXT)[0])).toEqual({ doctor_id: 7 });
    await waitFor(async () => expect(await card('With you now')).toHaveTextContent('Omar Adel'));
  });

  it.each([
    ['Done without a visit', 'DONE'],
    ['Back to the list', 'WAITING'],
    ['Left', 'CANCELLED'],
  ])('lets the doctor press: %s', async (button, to) => {
    const { fetchMock } = own([INSIDE], { [step(1)]: () => json(200, { ...INSIDE, status: to, version: 2 }) });
    await userEvent.click(within(await card('With you now')).getByRole('button', { name: `${button} Ahmed Ali` }));
    await waitFor(() => expect(requestsTo(fetchMock, step(1)).map(bodyOf)).toEqual([{ version: 1, to }]));
    if (to === 'CANCELLED') await said('Ahmed Ali: Left');
  });

  it('does the same for reception, in its words', async () => {
    open({ [day()]: list([INSIDE, WAITS]) });
    const inside = await card('With doctor');
    expect(within(inside).getByRole('button', { name: 'Done Ahmed Ali' })).toBeInTheDocument();
    expect(inside).not.toHaveTextContent('visit');
    expect(await card('Next patient')).toHaveTextContent('Sara Hassan');
  });

  it('says that nobody is inside, or waiting', async () => {
    own([OMAR]);
    expect(await card('With you now')).toHaveTextContent('Nobody is with the doctor.');
    const next = await card('Next patient');
    expect(next).toHaveTextContent('Nobody is waiting now.');
    expect(within(next).queryByRole('button')).toBeNull();
  });

  it('leaves out times from before they were kept', async () => {
    own([AHMED, SARA]);
    expect(await card('With you now')).not.toHaveTextContent('Called');
    expect(await card('Next patient')).not.toHaveTextContent('since');
  });

  it('is not on the list of another day', async () => {
    open({ [day(5, '2026-12-28')]: list([{ ...AHMED, day: '2026-12-28' }, { ...SARA, day: '2026-12-28' }], '2026-12-28') });
    await card('Next patient');
    const picker = screen.getByLabelText('Day');
    await userEvent.clear(picker);
    await userEvent.type(picker, '2026-12-28');
    await screen.findByRole('heading', { name: 'Appointments' });
    await line('Sara Hassan');
    expect(screen.queryByRole('region', { name: 'Next patient' })).toBeNull();
    expect(screen.queryByText(/^Waiting \d/)).toBeNull();
    // There is no card there, so whoever was left inside is closed from their line.
    expect(within(await line('Ahmed Ali')).getByRole('button', { name: 'Done Ahmed Ali' })).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Patient arrived' })).toBeNull();
  });

  it('takes a double press on "Done" as one: nobody is called by the second', async () => {
    let now = [INSIDE, WAITS];
    const { fetchMock } = own([], {
      [day(7)]: () => list(now)(),
      [step(1)]: () => ((now = [{ ...INSIDE, status: 'DONE' }, WAITS]), json(200, { ...INSIDE, status: 'DONE' })),
      [CALL_NEXT]: () => json(200, { ...WAITS, status: 'WITH_DOCTOR' }),
    });
    await userEvent.click(await screen.findByRole('button', { name: 'Done without a visit Ahmed Ali' }));
    const call = await screen.findByRole('button', { name: 'Call Sara Hassan' });
    await waitFor(() => expect(call).toBeEnabled());
    await userEvent.click(call);
    expect(requestsTo(fetchMock, CALL_NEXT)).toHaveLength(0);
    await act(() => new Promise((resolve) => setTimeout(resolve, 900)));
    await userEvent.click(call);
    await waitFor(() => expect(requestsTo(fetchMock, CALL_NEXT)).toHaveLength(1));
  });
});

describe('a press while something else is going on', () => {
  it("doesn't take a second press for a line that moved under the finger", async () => {
    let now = [row({}), WAITS];
    const { fetchMock } = open({
      [day()]: () => list(now)(),
      [CALL_NEXT]: () => ((now = [row({}), { ...WAITS, status: 'WITH_DOCTOR' }]), json(200, now[1])),
      [step(1)]: () => json(200, row({ status: 'WAITING' })),
    });
    await userEvent.click(await screen.findByRole('button', { name: 'Call Sara Hassan' }));
    const arrived = screen.getByRole('button', { name: 'Arrived Ahmed Ali' });
    await waitFor(() => expect(arrived).toBeEnabled());
    await userEvent.click(arrived);
    expect(requestsTo(fetchMock, step(1))).toHaveLength(0);
    await act(() => new Promise((resolve) => setTimeout(resolve, 900)));
    await userEvent.click(arrived);
    await waitFor(() => expect(requestsTo(fetchMock, step(1))).toHaveLength(1));
  });

  it('leaves alone a form that was opened before the answer came', async () => {
    let answer = (_: Response) => {};
    open({ [day()]: list([WAITS]), [CALL_NEXT]: () => new Promise<Response>((resolve) => (answer = resolve)) });
    await userEvent.click(await screen.findByRole('button', { name: 'Call Sara Hassan' }));
    await userEvent.click(screen.getByRole('button', { name: 'Patient arrived' }));
    await userEvent.click(await screen.findByRole('button', { name: 'Register a new patient' }));
    const form = await screen.findByRole('dialog', { name: 'New patient' });
    await userEvent.type(within(form).getByLabelText('Full name'), 'Laila Nour');
    await act(async () => answer(json(200, { ...WAITS, status: 'WITH_DOCTOR' })));
    await said('Sara Hassan: With doctor');
    expect(within(screen.getByRole('dialog', { name: 'New patient' })).getByLabelText('Full name')).toHaveValue('Laila Nour');
  });
});

describe('when calling is refused', () => {
  it('tells whoever comes second, and shows who is in', async () => {
    let reads = 0;
    own([], {
      [day(7)]: () => list(++reads === 1 ? [WAITS] : [{ ...WAITS, status: 'WITH_DOCTOR' }])(),
      [CALL_NEXT]: () => json(409, { code: 'APPOINTMENT_DOCTOR_BUSY' }),
    });
    await userEvent.click(await screen.findByRole('button', { name: 'Call Sara Hassan' }));
    expect(await screen.findByRole('alert')).toHaveTextContent('The doctor has a patient. Finish or send them back first.');
    await waitFor(async () => expect(await card('With you now')).toHaveTextContent('Sara Hassan'));
  });

  it("says that the doctor's own licence isn't verified, and still lets them close a turn", async () => {
    own([INSIDE, WAITS], { '/api/v1/me/licence': () => json(200, { status: 'WITHDRAWN' }) });
    const next = await card('Next patient');
    expect(next).toHaveTextContent("The doctor's licence isn't verified, so they can't take patients now.");
    expect(within(next).queryByRole('button')).toBeNull();
    expect(within(await card('With you now')).getByRole('button', { name: 'Left Ahmed Ali' })).toBeEnabled();
  });

  it('lets a doctor call as soon as their licence is verified, without leaving the page', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true });
    let status = 'PENDING';
    own([WAITS], { '/api/v1/me/licence': () => json(200, { status }) });
    expect(await card('Next patient')).toHaveTextContent("The doctor's licence isn't verified");
    status = 'VERIFIED';
    await later(20_000);
    expect(await screen.findByRole('button', { name: 'Call Sara Hassan' })).toBeEnabled();
  });

  it("doesn't hold a doctor's own licence against another doctor's list", async () => {
    open({ '/api/v1/me/licence': () => json(200, { status: 'PENDING' }) }, ['DOCTOR', 'RECEPTIONIST']);
    expect(within(await card('Next patient')).getByRole('button', { name: 'Call Sara Hassan' })).toBeInTheDocument();
  });

  it("tells reception when they press, and doesn't guess before", async () => {
    open({ [day()]: list([WAITS]), [CALL_NEXT]: () => json(409, { code: 'APPOINTMENT_DOCTOR_UNVERIFIED' }) });
    await userEvent.click(await screen.findByRole('button', { name: 'Call Sara Hassan' }));
    expect(await screen.findByRole('alert')).toHaveTextContent("The doctor's licence isn't verified");
  });
});

describe('the counts', () => {
  const left = row({ id: 4, number: 4, status: 'CANCELLED', full_name: 'Laila Nour', arrived_at: '2026-12-29T15:00:00Z' });
  const cancelled = row({ id: 5, number: 5, status: 'CANCELLED', full_name: 'Hoda Nabil' });
  const done = row({ id: 6, number: 6, status: 'DONE', full_name: 'Karim Fathy', without_visit: true });

  it('counts who waits, is inside, is done and left', async () => {
    open({ [day()]: list([INSIDE, WAITS, OMAR, left, cancelled, done]) });
    expect(await screen.findByText('Waiting 1 · With doctor 1 · Done 1 · Left 1')).toBeInTheDocument();
    expect(await line('Laila Nour')).toHaveTextContent('Left');
    expect(await line('Hoda Nabil')).toHaveTextContent('Cancelled');
    expect(await line('Sara Hassan')).toHaveTextContent('since 17:40');
  });

  it('stays when everybody is done, and shows a turn without a visit', async () => {
    own([done, row({ id: 8, number: 8, status: 'DONE', full_name: 'Nadia Samy', without_visit: false })]);
    expect(await screen.findByText('Waiting 0 · With doctor 0 · Done 2 · Left 0')).toBeInTheDocument();
    expect(await line('Karim Fathy')).toHaveTextContent('Without a visit');
    expect(await line('Nadia Samy')).not.toHaveTextContent('Without a visit');
  });
});

describe('reading the list', () => {
  it('shows that it is loading, and then that nobody is on it', async () => {
    let answer = (_: Response) => {};
    open({ [day()]: () => new Promise<Response>((resolve) => (answer = resolve)) });
    await screen.findByRole('heading', { name: 'Today' });
    await waitFor(() => expect(document.querySelector('.skeleton-bar')).not.toBeNull());
    expect(screen.queryByText('Nobody is on the list')).toBeNull();
    await act(async () => answer(list([])()));
    expect(await screen.findByText('Nobody is on the list')).toBeInTheDocument();
    expect(document.querySelector('.skeleton-bar')).toBeNull();
  });

  it('says from when it is once a refresh fails, and never that nobody waits', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true, now: new Date('2026-12-29T16:05:00Z') });
    let reads = 0;
    own([], { [day(7)]: () => (++reads === 1 ? list([WAITS])() : json(500, {})) });
    await card('Next patient');
    await act(() => vi.advanceTimersByTimeAsync(61_000));
    // The time it was read, not the time it failed.
    expect(await screen.findByText("This is the list from 18:05. We couldn't refresh it.")).toBeInTheDocument();
    expect(await card('Next patient')).toHaveTextContent('Sara Hassan');
  });

  it("doesn't say that nobody waits, or is inside, from an old list", async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true });
    let reads = 0;
    own([], { [day(7)]: () => (++reads === 1 ? list([OMAR])() : json(500, {})) });
    expect(await card('Next patient')).toHaveTextContent('Nobody is waiting now.');
    await later(20_000);
    await screen.findByText(/This is the list from/);
    expect(await card('Next patient')).toHaveTextContent("We can't tell right now.");
    expect(await card('With you now')).toHaveTextContent("We can't tell right now.");
    expect(screen.queryByText(/^Waiting \d/)).toBeNull();
  });

  it("doesn't say that the list is empty from an old one", async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true });
    let reads = 0;
    own([], { [day(7)]: () => (++reads === 1 ? list([])() : json(500, {})) });
    await screen.findByText('Nobody is on the list');
    await later(20_000);
    await screen.findByText(/This is the list from/);
    expect(screen.queryByText('Nobody is on the list')).toBeNull();
  });

  it('says that the list is old when the server never answers', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true });
    let reads = 0;
    own([], { [day(7)]: (_, init) => (++reads === 1 ? list([WAITS])() : reads < 4 ? hangs(_, init) : list([WAITS])()) });
    await card('Next patient');
    await later(55_000);
    expect(await screen.findByText(/This is the list from/)).toBeInTheDocument();
    await later(60_000);
    await waitFor(() => expect(screen.queryByText(/This is the list from/)).toBeNull());
  });

  it('calls the list old soon after somebody comes back to it, if no answer comes', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true });
    let reads = 0;
    own([], { [day(7)]: (_, init) => (++reads === 1 ? list([WAITS])() : hangs(_, init)) });
    await card('Next patient');
    const seen = vi.spyOn(document, 'visibilityState', 'get').mockReturnValue('hidden');
    await later(3_600_000);
    seen.mockReturnValue('visible');
    act(() => void document.dispatchEvent(new Event('visibilitychange')));
    // Not at once: the answer is usually there in a moment.
    expect(screen.queryByText(/This is the list from/)).toBeNull();
    await later(3_500);
    expect(await screen.findByText(/This is the list from/)).toBeInTheDocument();
  });

  it('offers to try again when the first read is never answered', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true });
    own([], { [day(7)]: hangs });
    await waitFor(() => expect(document.querySelector('.skeleton-bar')).not.toBeNull());
    await later(35_000);
    expect(await screen.findByRole('button', { name: 'Try again' })).toBeInTheDocument();
  });

  it('shows a list that takes longer to come than the time between two reads', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true });
    let reads = 0;
    const slowly = () => {
      const rows = ++reads === 1 ? [WAITS] : [WAITS, OMAR];
      return new Promise<Response>((resolve) => setTimeout(() => resolve(list(rows)()), 25_000));
    };
    own([], { [day(7)]: slowly });
    await waitFor(() => expect(reads).toBe(1));
    await later(26_000);
    await line('Sara Hassan');
    await later(41_000);
    await line('Omar Adel');
  });

  it('names the day of a list that was left open overnight', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true, now: new Date('2026-12-29T21:50:00Z') });
    let reads = 0;
    own([], { [day(7)]: () => (++reads === 1 ? list([WAITS])() : json(500, {})) });
    await card('Next patient');
    vi.setSystemTime(new Date('2026-12-30T08:00:00Z'));
    await later(20_000);
    expect(await screen.findByText("This is the list from 29 December 2026 at 23:50. We couldn't refresh it.")).toBeInTheDocument();
  });

  it("says that it couldn't be read when there never was one", async () => {
    own([], { [day(7)]: () => json(500, {}) });
    expect(await screen.findByRole('button', { name: 'Try again' })).toBeInTheDocument();
    expect(screen.queryByText('Nobody is waiting now.')).toBeNull();
    expect(screen.queryByText('Nobody is on the list')).toBeNull();
  });
});

describe('a patient arrives', () => {
  const ARRIVED = { ...row({ id: 9, number: 5, status: 'WAITING', full_name: 'Mona Ali' }), arrived_at: '2026-12-29T16:00:00Z' };
  const found = () => json(200, { items: [MONA_SUMMARY], truncated: false });

  async function choose() {
    await userEvent.click(await screen.findByRole('button', { name: 'Patient arrived' }));
    const dialog = await screen.findByRole('dialog', { name: 'Patient arrived' });
    await userEvent.type(within(dialog).getByLabelText('National ID, file number or name'), '12{Enter}');
    await userEvent.click(await within(dialog).findByRole('button', { name: 'Choose Mona Ali' }));
    return dialog;
  }

  it('gives them a number in large type, with the doctor', async () => {
    const { fetchMock } = open({ [SEARCH]: found, [ARRIVALS]: () => json(200, ARRIVED) });
    const dialog = await choose();
    const before = requestsTo(fetchMock, day()).length;
    await userEvent.click(within(dialog).getByRole('button', { name: 'Patient arrived' }));
    expect(await within(dialog).findByRole('status')).toHaveTextContent('Mona AliDr. Mona Adel · 5');
    expect(requestsTo(fetchMock, ARRIVALS).map(bodyOf)).toEqual([{ doctor_id: 5, patient_id: 41 }]);
    await waitFor(() => expect(requestsTo(fetchMock, day()).length).toBeGreaterThan(before));
    const close = within(dialog).getByRole('button', { name: 'Close' });
    await waitFor(() => expect(close).toHaveFocus());
    // A second Enter closes it at once, so the page says it too.
    await userEvent.keyboard('{Enter}');
    expect(screen.queryByRole('dialog')).toBeNull();
    await said('Mona Ali: Dr. Mona Adel, number 5');
  });

  it('starts with the doctor on screen, and takes another', async () => {
    const { fetchMock } = open({
      [DOCTORS]: () => json(200, [MONA_DOC, KARIM, { id: 8, name: 'Dr. Left', active: false }]),
      [SEARCH]: found,
      [ARRIVALS]: () => json(200, { ...ARRIVED, doctor_id: 6, number: 2 }),
    });
    const dialog = await choose();
    expect(within(dialog).getByLabelText('Doctor')).toHaveValue('5');
    expect(within(dialog).queryByRole('option', { name: /Dr. Left/ })).toBeNull();
    await userEvent.selectOptions(within(dialog).getByLabelText('Doctor'), 'Dr. Karim Wahba');
    await userEvent.click(within(dialog).getByRole('button', { name: 'Patient arrived' }));
    expect(await within(dialog).findByRole('status')).toHaveTextContent('Dr. Karim Wahba · 2');
    expect(bodyOf(requestsTo(fetchMock, ARRIVALS)[0])).toEqual({ doctor_id: 6, patient_id: 41 });
  });

  it('registers someone new, who then only needs the doctor', async () => {
    const { fetchMock } = open({
      '/api/v1/patients': () => json(201, { id: 77, file_no: 31, full_name: 'Laila Nour', identifier_type: 'NATIONAL_ID', created_at: '2026-12-29T16:00:00Z' }),
      [ARRIVALS]: () => json(200, { ...ARRIVED, patient_id: 77, full_name: 'Laila Nour' }),
    });
    await userEvent.click(await screen.findByRole('button', { name: 'Patient arrived' }));
    await userEvent.click(await screen.findByRole('button', { name: 'Register a new patient' }));
    const form = await screen.findByRole('dialog', { name: 'New patient' });
    await userEvent.type(within(form).getByLabelText('National ID number'), '29001150100018');
    await userEvent.type(within(form).getByLabelText('Full name'), 'Laila Nour');
    await userEvent.type(within(form).getByLabelText('Mobile'), '01001234569');
    await userEvent.click(within(form).getByRole('button', { name: 'Register' }));
    const dialog = await screen.findByRole('dialog', { name: 'Patient arrived' });
    expect(dialog).toHaveTextContent('Laila Nour, file 31');
    await userEvent.click(within(dialog).getByRole('button', { name: 'Patient arrived' }));
    await within(dialog).findByRole('status');
    expect(bodyOf(requestsTo(fetchMock, ARRIVALS)[0])).toEqual({ doctor_id: 5, patient_id: 77 });
  });

  it.each([
    [409, 'APPOINTMENT_ELSEWHERE', 'This patient is with or waiting for another doctor.'],
    [409, 'APPOINTMENT_EXISTS', "This patient is already on this doctor's list. Their number is there."],
    [409, 'APPOINTMENT_LIST_FULL', "This doctor's list is full for today."],
    [409, 'APPOINTMENT_DOCTOR_UNVERIFIED', "The doctor's licence isn't verified, so they can't take patients now."],
  ])('says why it was refused, and keeps the patient chosen: %i %s', async (status, code, text) => {
    const { fetchMock } = open({ [SEARCH]: found, [ARRIVALS]: () => json(status, { code }) });
    const dialog = await choose();
    const before = requestsTo(fetchMock, day()).length;
    await userEvent.click(within(dialog).getByRole('button', { name: 'Patient arrived' }));
    expect(await within(dialog).findByRole('alert')).toHaveTextContent(text);
    expect(dialog).toHaveTextContent('Mona Ali, file 12');
    // The first press may have worked, and only its answer got lost.
    await waitFor(() => expect(requestsTo(fetchMock, day()).length).toBeGreaterThan(before));
  });

  it('asks for the doctor when the one on screen has left', async () => {
    open({ [DOCTORS]: () => json(200, [{ ...MONA_DOC, active: false }, KARIM]), [SEARCH]: found, [day(6)]: list([]) });
    const dialog = await choose();
    expect(within(dialog).getByLabelText('Doctor')).toHaveValue('');
    await waitFor(() => expect(within(dialog).getByRole('button', { name: 'Choose someone else' })).toHaveFocus());
    await userEvent.click(within(dialog).getByRole('button', { name: 'Patient arrived' }));
    expect(within(dialog).getByRole('alert')).toHaveTextContent('Choose a doctor');
  });

  it('asks for the patient first', async () => {
    const { fetchMock } = open();
    await userEvent.click(await screen.findByRole('button', { name: 'Patient arrived' }));
    const dialog = await screen.findByRole('dialog', { name: 'Patient arrived' });
    await userEvent.click(within(dialog).getByRole('button', { name: 'Patient arrived' }));
    expect(within(dialog).getByRole('alert')).toHaveTextContent('Choose the patient first');
    expect(requestsTo(fetchMock, ARRIVALS)).toHaveLength(0);
  });
});

it('asks for no medical words in the note', async () => {
  open({ [BOOK]: () => json(201, OMAR) });
  await userEvent.click(await screen.findByRole('button', { name: 'Book' }));
  expect(screen.getByLabelText('Note (optional)')).toHaveAccessibleDescription('Not for symptoms or diagnoses.');
});

it('reads right in Arabic', async () => {
  open({ [DOCTORS]: () => json(200, [OWN]), [day(7)]: list([INSIDE, WAITS]) }, ['DOCTOR'], 'ar');
  const inside = await card('معاك دلوقتي');
  expect(within(inside).getAllByRole('button').map((b) => b.textContent)).toEqual(['رجّعه للقايمة', 'مشي', 'خلص من غير زيارة']);
  expect(within(await card('المريض الجاي')).getByRole('button', { name: 'نادي Sara Hassan' })).toBeInTheDocument();
  expect(screen.getByText('مستني 1 · عند الدكتور 1 · خلص 0 · مشي 0')).toBeInTheDocument();
});
