import { act, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { json, requestsTo } from '../../test-backend';
import { MONA_SUMMARY } from '../patients/testKit';
import { AHMED, BOOK, bodyOf, card, day, DOCTORS, KARIM, line, list, MONA_DOC, OMAR, open, row, said, SARA, step } from './testKit';

const ARRIVALS = '/api/v1/appointments/arrivals';
const CALL_NEXT = '/api/v1/appointments/call-next';
const SEARCH = '/api/v1/patients/search?file_no=12';
/** In Cairo, two hours ahead in winter: 17:40 and 18:12. */
const WAITS = { ...SARA, arrived_at: '2026-12-29T15:40:00Z' };
const INSIDE = { ...AHMED, arrived_at: '2026-12-29T15:20:00Z', called_at: '2026-12-29T16:12:00Z' };
/** Dr. Omar, user 7, on their own list. */
const OWN = { ...MONA_DOC, id: 7 };
const own = (rows: unknown[], more = {}) => open({ [DOCTORS]: () => json(200, [OWN]), [day(7)]: list(rows), ...more }, ['DOCTOR']);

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
    open({ [day(5, '2026-12-28')]: list([{ ...SARA, day: '2026-12-28' }], '2026-12-28') });
    await card('Next patient');
    const picker = screen.getByLabelText('Day');
    await userEvent.clear(picker);
    await userEvent.type(picker, '2026-12-28');
    await screen.findByRole('heading', { name: 'Appointments' });
    await line('Sara Hassan');
    expect(screen.queryByRole('region', { name: 'Next patient' })).toBeNull();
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
    expect(screen.queryByText('Nobody is booked')).toBeNull();
    await act(async () => answer(list([])()));
    expect(await screen.findByText('Nobody is booked')).toBeInTheDocument();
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

  it("says that it couldn't be read when there never was one", async () => {
    own([], { [day(7)]: () => json(500, {}) });
    expect(await screen.findByRole('button', { name: 'Try again' })).toBeInTheDocument();
    expect(screen.queryByText('Nobody is waiting now.')).toBeNull();
    expect(screen.queryByText('Nobody is booked')).toBeNull();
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
    await userEvent.click(within(dialog).getByRole('button', { name: 'Close' }));
    expect(screen.queryByRole('dialog')).toBeNull();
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
    [409, 'APPOINTMENT_EXISTS', 'This patient is already on this list.'],
    [409, 'APPOINTMENT_DOCTOR_UNVERIFIED', "The doctor's licence isn't verified, so they can't take patients now."],
  ])('says why it was refused, and keeps the patient chosen: %i %s', async (status, code, text) => {
    open({ [SEARCH]: found, [ARRIVALS]: () => json(status, { code }) });
    const dialog = await choose();
    await userEvent.click(within(dialog).getByRole('button', { name: 'Patient arrived' }));
    expect(await within(dialog).findByRole('alert')).toHaveTextContent(text);
    expect(dialog).toHaveTextContent('Mona Ali, file 12');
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
