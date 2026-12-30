import { act, fireEvent, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { json, requestsTo, type Handler } from '../../test-backend';
import type { Locale } from '../../i18n/I18n';
import { MONA_SUMMARY, openAs } from '../patients/testKit';

const DOCTORS = '/api/v1/appointments/doctors';
const BOOK = '/api/v1/appointments';
const TODAY = '2026-12-29';
const day = (doctor = 5, on?: string) => `/api/v1/appointments?doctor_id=${doctor}${on ? `&day=${on}` : ''}`;
const step = (id: number) => `/api/v1/appointments/${id}/status`;
const move = (id: number) => `/api/v1/appointments/${id}/move`;
const FOUND = '/api/v1/patients/search?q=Omar+Adel&phone=01001234568';

const MONA_DOC = { id: 5, name: 'Dr. Mona Adel', specialty: 'Cardiology', active: true };
const KARIM = { id: 6, name: 'Dr. Karim Wahba', specialty: 'ENT', active: true };

const row = (over: Record<string, unknown>) => ({
  id: 1, doctor_id: 5, day: TODAY, number: 1, status: 'BOOKED', patient_id: 41, file_no: 12, full_name: 'Ahmed Ali',
  phone_last4: '4567', version: 1, ...over,
});
const AHMED = row({ time: '18:00', status: 'WITH_DOCTOR' });
const SARA = row({ id: 2, number: 2, time: '17:20', status: 'WAITING', patient_id: 42, file_no: 13, full_name: 'Sara Hassan', note: 'Bring the scan', version: 4 });
const OMAR = {
  id: 3, doctor_id: 5, day: TODAY, number: 3, status: 'BOOKED', full_name: 'Omar Adel', phone: '01001234568', version: 1,
};

const list = (rows: unknown[], on = TODAY) => () => json(200, { day: on, today: TODAY, appointments: rows });

function open(handlers: Record<string, Handler> = {}, types = ['RECEPTIONIST'], locale: Locale = 'en') {
  return openAs(types, '/staff/today', {
    [DOCTORS]: () => json(200, [MONA_DOC]),
    [day()]: list([AHMED, SARA, OMAR]),
    ...handlers,
  }, locale);
}

const line = async (name: string) => (await screen.findByText(name)).closest('tr')!;
const names = (table: HTMLElement) =>
  within(table).getAllByRole('row').slice(1).map((r) => r.querySelector('bdi.appointment-name')!.textContent);
/** The line that says what happened; its names sit in elements of their own. */
const said = (text: string) => waitFor(() => expect(document.querySelector('.today-said')).toHaveTextContent(text));
const bodyOf = (init: RequestInit) => JSON.parse(init.body as string) as Record<string, unknown>;

beforeEach(() => localStorage.clear());
afterEach(() => {
  vi.useRealTimers();
  vi.restoreAllMocks();
});

describe('the list', () => {
  it('shows who is next, with one button for the next step', async () => {
    open();
    expect(await screen.findByRole('heading', { name: 'Today' })).toBeInTheDocument();
    const ahmed = await line('Ahmed Ali');
    expect(ahmed).toHaveTextContent('18:00');
    expect(ahmed).toHaveTextContent('With doctor');
    expect(within(ahmed).getByRole('link', { name: 'Ahmed Ali' })).toHaveAttribute('href', '/staff/patients/41');
    expect(within(ahmed).getByRole('button', { name: 'Done Ahmed Ali' })).toBeInTheDocument();
    const sara = await line('Sara Hassan');
    expect(sara).toHaveTextContent('Bring the scan');
    expect(sara).toHaveTextContent('•••• 4567');
    expect(within(sara).getByRole('button', { name: 'Call in Sara Hassan' })).toBeInTheDocument();
    const omar = await line('Omar Adel');
    expect(within(omar).queryByRole('link', { name: 'Omar Adel' })).toBeNull();
    // Without a file nobody could call them otherwise.
    expect(within(omar).getByRole('link', { name: '01001234568' })).toHaveAttribute('href', 'tel:01001234568');
    expect(within(omar).getByRole('button', { name: 'Arrived Omar Adel' })).toBeInTheDocument();
  });

  it('keeps those who are finished below, and brings back a cancelled one', async () => {
    const cancelled = row({ status: 'CANCELLED' });
    const { fetchMock } = open({
      [day()]: list([cancelled, row({ id: 4, number: 4, status: 'DONE', full_name: 'Laila Nour' }), SARA]),
      [step(1)]: () => json(200, { ...cancelled, status: 'BOOKED' }),
    });
    const [waiting, over] = await screen.findAllByRole('table');
    expect(names(waiting)).toEqual(['Sara Hassan']);
    expect(names(over)).toEqual(['Ahmed Ali', 'Laila Nour']);
    expect(within(await line('Laila Nour')).getAllByRole('button').map((b) => b.textContent)).toEqual(['Not done yet']);
    await userEvent.click(within(over).getByRole('button', { name: 'Restore Ahmed Ali' }));
    await waitFor(() => expect(requestsTo(fetchMock, step(1))).toHaveLength(1));
    expect(bodyOf(requestsTo(fetchMock, step(1))[0])).toEqual({ version: 1, to: 'BOOKED' });
  });

  it('can be put in the order of the times, and remembers it', async () => {
    const late = row({ id: 4, number: 4, time: '00:30', full_name: 'Laila Nour' });
    const { view } = open({ [day()]: list([AHMED, SARA, OMAR, late]) });
    expect(names(await screen.findByRole('table'))).toEqual(['Ahmed Ali', 'Sara Hassan', 'Omar Adel', 'Laila Nour']);
    await userEvent.selectOptions(screen.getByLabelText('Order'), 'By time');
    // Half past midnight is the end of the evening; whoever has no time comes last.
    const byTime = ['Sara Hassan', 'Ahmed Ali', 'Laila Nour', 'Omar Adel'];
    expect(names(screen.getByRole('table'))).toEqual(byTime);
    view.unmount();
    open({ [day()]: list([AHMED, SARA, OMAR, late]) });
    expect(names(await screen.findByRole('table'))).toEqual(byTime);
  });

  it('lets reception choose the doctor, and remembers who it was', async () => {
    const { view } = open({ [DOCTORS]: () => json(200, [KARIM, MONA_DOC]), [day(6)]: list([]) });
    expect(await screen.findByText('Nobody is booked')).toBeInTheDocument();
    await userEvent.selectOptions(screen.getByLabelText('Doctor'), 'Dr. Mona Adel');
    await line('Sara Hassan');
    view.unmount();
    open({ [DOCTORS]: () => json(200, [KARIM, MONA_DOC]) });
    await line('Sara Hassan');
  });

  it('opens a doctor on their own list, with nobody to choose', async () => {
    open({ [DOCTORS]: () => json(200, [{ ...MONA_DOC, id: 7 }]), [day(7)]: list([SARA]) }, ['DOCTOR']);
    await line('Sara Hassan');
    expect(screen.queryByLabelText('Doctor')).toBeNull();
  });

  it('opens someone who is also at the desk on their own list first', async () => {
    open({ [DOCTORS]: () => json(200, [KARIM, { ...MONA_DOC, id: 7 }]), [day(7)]: list([SARA]) }, ['DOCTOR', 'RECEPTIONIST']);
    await line('Sara Hassan');
    expect(screen.getByLabelText('Doctor')).toHaveValue('7');
  });

  it('marks a doctor who left', async () => {
    open({ [DOCTORS]: () => json(200, [MONA_DOC, { ...KARIM, active: false }]) });
    await line('Sara Hassan');
    expect(screen.getByRole('option', { name: 'Dr. Karim Wahba (left the clinic)' })).toBeInTheDocument();
  });

  it('says so when the clinic has no doctor yet', async () => {
    open({ [DOCTORS]: () => json(200, []) });
    expect(await screen.findByText('No doctors yet')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Book' })).toBeNull();
  });

  it('shows another day, where nobody can arrive', async () => {
    open({ [day(5, '2026-12-30')]: list([{ ...OMAR, day: '2026-12-30' }], '2026-12-30') });
    await line('Sara Hassan');
    const picker = screen.getByLabelText('Day');
    expect(picker).toHaveValue(TODAY);
    await userEvent.clear(picker);
    await userEvent.type(picker, '2026-12-30');
    expect(await screen.findByRole('heading', { name: 'Appointments' })).toBeInTheDocument();
    const omar = await line('Omar Adel');
    expect(within(omar).queryByRole('button', { name: /Arrived/ })).toBeNull();
    await userEvent.click(within(omar).getByRole('button', { name: 'Change Omar Adel' }));
    expect(screen.getByRole('button', { name: 'Cancel the appointment' })).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Did not come' })).toBeNull();
    await userEvent.keyboard('{Escape}');
    await userEvent.click(screen.getByRole('button', { name: 'Back to today' }));
    await line('Sara Hassan');
  });

  it('tries again when the first read fails', async () => {
    let reads = 0;
    open({ [day()]: () => (++reads === 1 ? json(500, {}) : list([SARA])()) });
    await userEvent.click(await screen.findByRole('button', { name: 'Try again' }));
    await line('Sara Hassan');
  });
});

describe('the list stays fresh', () => {
  it('reads it again every half minute, and keeps it when a read fails', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true });
    const answers = [list([SARA]), list([SARA, OMAR]), () => json(500, {}), list([SARA])];
    let read = 0;
    open({ [day()]: () => answers[Math.min(read++, answers.length - 1)]() });
    await line('Sara Hassan');
    await act(() => vi.advanceTimersByTimeAsync(30_000));
    await line('Omar Adel');
    await act(() => vi.advanceTimersByTimeAsync(30_000));
    expect(await screen.findByText(/This list may be out of date/)).toBeInTheDocument();
    expect(screen.getByText('Omar Adel')).toBeInTheDocument();
    await act(() => vi.advanceTimersByTimeAsync(30_000));
    await waitFor(() => expect(screen.queryByText(/This list may be out of date/)).toBeNull());
    expect(screen.queryByText('Omar Adel')).toBeNull();
  });

  it('rests while nobody looks, and reads at once when they come back', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true });
    const { fetchMock } = open();
    await line('Sara Hassan');
    const seen = vi.spyOn(document, 'visibilityState', 'get').mockReturnValue('hidden');
    await act(() => vi.advanceTimersByTimeAsync(90_000));
    expect(requestsTo(fetchMock, day())).toHaveLength(1);
    seen.mockReturnValue('visible');
    act(() => void document.dispatchEvent(new Event('visibilitychange')));
    await waitFor(() => expect(requestsTo(fetchMock, day())).toHaveLength(2));
    seen.mockRestore();
  });

  it('never lets a slow answer for one doctor cover another', async () => {
    let answer = (_: Response) => {};
    open({
      [DOCTORS]: () => json(200, [KARIM, MONA_DOC]),
      [day(6)]: () => new Promise<Response>((resolve) => (answer = resolve)),
    });
    await userEvent.selectOptions(await screen.findByLabelText('Doctor'), 'Dr. Mona Adel');
    await line('Sara Hassan');
    await act(async () => answer(list([row({ full_name: 'Karim patient' })])()));
    expect(screen.queryByText('Karim patient')).toBeNull();
  });
});

describe('the next step', () => {
  it('sends what was seen, says what happened and reads the list again', async () => {
    let called = false;
    const { fetchMock } = open({
      [day()]: () => list([{ ...SARA, status: called ? 'WITH_DOCTOR' : 'WAITING' }])(),
      [step(2)]: () => ((called = true), json(200, { ...SARA, status: 'WITH_DOCTOR' })),
    });
    await userEvent.click(within(await line('Sara Hassan')).getByRole('button', { name: 'Call in Sara Hassan' }));
    await said('Sara Hassan: With doctor');
    expect(bodyOf(requestsTo(fetchMock, step(2))[0])).toEqual({ version: 4, to: 'WITH_DOCTOR' });
    expect(await screen.findByRole('button', { name: 'Done Sara Hassan' })).toBeInTheDocument();
  });

  it('tells whoever comes second, and shows the list as it is now', async () => {
    let reads = 0;
    open({
      [day()]: () => list([{ ...SARA, status: ++reads > 1 ? 'WITH_DOCTOR' : 'WAITING' }])(),
      [step(2)]: () => json(409, { code: 'APPOINTMENT_CHANGED' }),
    });
    await userEvent.click(within(await line('Sara Hassan')).getByRole('button', { name: 'Call in Sara Hassan' }));
    expect(await screen.findByRole('alert')).toHaveTextContent('Someone else just changed this appointment');
    expect(await screen.findByRole('button', { name: 'Done Sara Hassan' })).toBeInTheDocument();
  });

  it.each([
    ['APPOINTMENT_DOCTOR_BUSY', 'The doctor has a patient. Finish or send them back first.'],
    ['APPOINTMENT_DOCTOR_UNVERIFIED', "The doctor's licence isn't verified, so they can't take patients now."],
    ['APPOINTMENT_ELSEWHERE', 'This patient is with or waiting for another doctor.'],
    ['APPOINTMENT_NONE_WAITING', 'Nobody is waiting now.'],
  ])('says why nobody was called: %s', async (code, text) => {
    open({ [step(2)]: () => json(409, { code }) });
    await userEvent.click(within(await line('Sara Hassan')).getByRole('button', { name: 'Call in Sara Hassan' }));
    expect(await screen.findByRole('alert')).toHaveTextContent(text);
  });

  it('marks a patient with a file as arrived straight away', async () => {
    const { fetchMock } = open({
      [day()]: list([row({})]),
      [step(1)]: () => json(200, row({ status: 'WAITING' })),
    });
    await userEvent.click(await screen.findByRole('button', { name: 'Arrived Ahmed Ali' }));
    await waitFor(() => expect(bodyOf(requestsTo(fetchMock, step(1))[0])).toEqual({ version: 1, to: 'WAITING' }));
  });
});

describe('a slip, or an old screen', () => {
  it('can take back a "Done" pressed for the wrong line, on the day itself', async () => {
    const { fetchMock } = open({
      [day()]: list([row({ status: 'DONE' })]),
      [day(5, '2026-12-28')]: list([row({ status: 'DONE', day: '2026-12-28' })], '2026-12-28'),
      [step(1)]: () => json(200, row({ status: 'WITH_DOCTOR' })),
    });
    await userEvent.click(await screen.findByRole('button', { name: 'Not done yet Ahmed Ali' }));
    await waitFor(() => expect(bodyOf(requestsTo(fetchMock, step(1))[0])).toEqual({ version: 1, to: 'WITH_DOCTOR' }));
    const on = screen.getByLabelText('Day');
    fireEvent.change(on, { target: { value: '2026-12-28' } });
    await screen.findByRole('heading', { name: 'Appointments' });
    await line('Ahmed Ali');
    expect(screen.queryByRole('button', { name: /Ahmed Ali/ })).toBeNull();
  });

  it('takes a double press as one: the button that follows is "Done"', async () => {
    let now = SARA;
    const { fetchMock } = open({
      [day()]: () => list([now])(),
      [step(2)]: () => json(200, (now = { ...SARA, status: 'WITH_DOCTOR', version: 5 })),
    });
    await userEvent.click(await screen.findByRole('button', { name: 'Call in Sara Hassan' }));
    const done = await screen.findByRole('button', { name: 'Done Sara Hassan' });
    await userEvent.click(done);
    expect(requestsTo(fetchMock, step(2))).toHaveLength(1);
    await act(() => new Promise((resolve) => setTimeout(resolve, 900)));
    await userEvent.click(done);
    await waitFor(() => expect(requestsTo(fetchMock, step(2))).toHaveLength(2));
  });

  it('keeps showing the doctor chosen while a step was on its way', async () => {
    let answer = (_: Response) => {};
    const { fetchMock } = open({
      [DOCTORS]: () => json(200, [MONA_DOC, KARIM]),
      [day(6)]: list([row({ id: 9, doctor_id: 6, full_name: 'Nadia Samy' })]),
      [step(2)]: () => new Promise<Response>((resolve) => (answer = resolve)),
    });
    await userEvent.click(await screen.findByRole('button', { name: 'Call in Sara Hassan' }));
    await userEvent.selectOptions(screen.getByLabelText('Doctor'), 'Dr. Karim Wahba');
    await line('Nadia Samy');
    await act(async () => answer(json(200, { ...SARA, status: 'WITH_DOCTOR' })));
    await waitFor(() => expect(requestsTo(fetchMock, day(6)).length).toBeGreaterThan(1));
    expect(await screen.findByText('Nadia Samy')).toBeInTheDocument();
  });

  it('takes the names off the screen of someone who may no longer see them', async () => {
    let reads = 0;
    open({ [day()]: () => (++reads === 1 ? list([AHMED])() : json(403, { code: 'DESK_GRANT_REQUIRED' })) });
    await line('Ahmed Ali');
    act(() => void document.dispatchEvent(new Event('visibilitychange')));
    expect(await screen.findByText('Your role at this clinic no longer allows this. Ask an administrator.')).toBeInTheDocument();
    expect(screen.queryByText('Ahmed Ali')).toBeNull();
  });

  it('says that a move went through even if the doctors can not be read again', async () => {
    let reads = 0;
    open({
      [DOCTORS]: () => (++reads === 1 ? json(200, [MONA_DOC]) : json(500, { code: 'INTERNAL' })),
      [move(2)]: () => json(200, { ...SARA, time: '19:00' }),
    });
    await userEvent.click(await screen.findByRole('button', { name: 'Change Sara Hassan' }));
    await userEvent.click(screen.getByRole('button', { name: 'Move' }));
    await waitFor(() => expect(reads).toBe(2));
    await said('Sara Hassan is moved: number 2, Tuesday 29 December');
    expect(await line('Ahmed Ali')).toBeInTheDocument();
  });

  it('puts a wrong file right, and keeps the turn', async () => {
    let version = 4;
    const { fetchMock } = open({
      '/api/v1/patients/search?file_no=12': () => json(200, { items: [{ ...MONA_SUMMARY, id: 61, full_name: 'Sara Hassan Omar' }], truncated: false }),
      [step(2)]: () => json(200, { ...SARA, version: ++version }),
    });
    await userEvent.click(await screen.findByRole('button', { name: 'Change Sara Hassan' }));
    await userEvent.click(screen.getByRole('button', { name: 'Wrong file' }));
    const dialog = within(screen.getByRole('dialog', { name: 'Another file for Sara Hassan' }));
    await userEvent.type(dialog.getByLabelText('National ID, file number or name'), '12{Enter}');
    await userEvent.click(await dialog.findByRole('button', { name: 'Use this file Sara Hassan Omar' }));
    await waitFor(() => expect(requestsTo(fetchMock, step(2))).toHaveLength(1));
    // One request: a refusal must leave them on the waiting list.
    expect(requestsTo(fetchMock, step(2)).map(bodyOf)).toEqual([{ version: 4, to: 'WAITING', patient_id: 61 }]);
  });
});

describe('someone without a file arrives', () => {
  const NID = '29001150100018';
  const arrived = () => json(200, { ...OMAR, status: 'WAITING', patient_id: 41, file_no: 12, full_name: 'Omar Adel' });

  it('looks for a file by what they gave, and uses it', async () => {
    const { fetchMock } = open({
      [FOUND]: () => json(200, { items: [{ ...MONA_SUMMARY, full_name: 'Omar Adel Nabil' }], truncated: false }),
      [step(3)]: arrived,
    });
    await userEvent.click(await screen.findByRole('button', { name: 'Arrived Omar Adel' }));
    const dialog = await screen.findByRole('dialog', { name: 'Omar Adel has arrived' });
    await userEvent.click(await within(dialog).findByRole('button', { name: 'Use this file Omar Adel Nabil' }));
    await waitFor(() => expect(bodyOf(requestsTo(fetchMock, step(3))[0])).toEqual({ version: 1, to: 'WAITING', patient_id: 41 }));
    await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull());
  });

  it('registers them with their ID, with the name and mobile already typed', async () => {
    const { fetchMock, view } = open({
      [FOUND]: () => json(200, { items: [], truncated: false }),
      '/api/v1/patients': () => json(201, { id: 77, file_no: 31, full_name: 'Omar Adel', identifier_type: 'NATIONAL_ID', created_at: '2026-12-29T16:00:00Z' }),
      [step(3)]: arrived,
    });
    await userEvent.click(await screen.findByRole('button', { name: 'Arrived Omar Adel' }));
    await userEvent.click(await screen.findByRole('button', { name: 'Register a new patient' }));
    const form = await screen.findByRole('dialog', { name: 'New patient' });
    expect(within(form).getByLabelText('Full name')).toHaveValue('Omar Adel');
    expect(within(form).getByLabelText('Mobile')).toHaveValue('01001234568');
    await userEvent.type(within(form).getByLabelText('National ID number'), NID);
    await userEvent.click(within(form).getByRole('button', { name: 'Register' }));
    await waitFor(() => expect(bodyOf(requestsTo(fetchMock, step(3))[0])).toMatchObject({ patient_id: 77 }));
    expect(view.path()).toBe('/staff/today');
  });

  it('uses the file the ID already has here', async () => {
    const { fetchMock } = open({
      [FOUND]: () => json(200, { items: [], truncated: false }),
      '/api/v1/patients': () => json(409, { code: 'PATIENT_EXISTS', match: MONA_SUMMARY }),
      [step(3)]: arrived,
    });
    await userEvent.click(await screen.findByRole('button', { name: 'Arrived Omar Adel' }));
    await userEvent.click(await screen.findByRole('button', { name: 'Register a new patient' }));
    const form = await screen.findByRole('dialog', { name: 'New patient' });
    await userEvent.type(within(form).getByLabelText('National ID number'), NID);
    await userEvent.click(within(form).getByRole('button', { name: 'Register' }));
    await userEvent.click(await within(form).findByRole('button', { name: 'Use this file' }));
    await waitFor(() => expect(bodyOf(requestsTo(fetchMock, step(3))[0])).toMatchObject({ patient_id: 41 }));
  });
});

describe('booking', () => {
  it('books someone new by phone, and says the number to tell them', async () => {
    const { fetchMock } = open({ [BOOK]: () => json(201, { ...OMAR, id: 9, number: 4, full_name: 'Laila Nour' }) });
    await line('Sara Hassan');
    await userEvent.click(screen.getByRole('button', { name: 'Book' }));
    const dialog = screen.getByRole('dialog', { name: 'Book an appointment' });
    await userEvent.click(within(dialog).getByLabelText('New to the clinic'));
    await userEvent.type(within(dialog).getByLabelText('Full name'), 'Laila Nour');
    await userEvent.type(within(dialog).getByLabelText('Mobile'), '٠١٠٠ ١٢٣ ٤٥٦٩');
    await userEvent.type(within(dialog).getByLabelText('Time (optional)'), '18:40');
    await userEvent.type(within(dialog).getByLabelText('Note (optional)'), 'First visit');
    await userEvent.click(within(dialog).getByRole('button', { name: 'Book' }));
    await said('Laila Nour is booked: number 4, Tuesday 29 December');
    expect(bodyOf(requestsTo(fetchMock, BOOK)[0])).toEqual({
      doctor_id: 5, day: TODAY, time: '18:40', full_name: 'Laila Nour', phone: '01001234569', note: 'First visit',
    });
    expect(screen.queryByRole('dialog')).toBeNull();
  });

  it('books a patient who has a file', async () => {
    const { fetchMock } = open({
      '/api/v1/patients/search?file_no=12': () => json(200, { items: [MONA_SUMMARY], truncated: false }),
      [BOOK]: () => json(201, row({ id: 9, number: 4, full_name: 'Mona Ali' })),
    });
    await line('Sara Hassan');
    await userEvent.click(screen.getByRole('button', { name: 'Book' }));
    const dialog = screen.getByRole('dialog');
    await userEvent.type(within(dialog).getByLabelText('National ID, file number or name'), '12{Enter}');
    await userEvent.click(await within(dialog).findByRole('button', { name: 'Choose Mona Ali' }));
    expect(within(dialog).queryByLabelText('National ID, file number or name')).toBeNull();
    await userEvent.click(within(dialog).getByRole('button', { name: 'Book' }));
    await said('Mona Ali is booked: number 4');
    expect(bodyOf(requestsTo(fetchMock, BOOK)[0])).toEqual({ doctor_id: 5, day: TODAY, patient_id: 41 });
  });

  it('asks for what is missing before it sends anything', async () => {
    const { fetchMock } = open();
    await line('Sara Hassan');
    await userEvent.click(screen.getByRole('button', { name: 'Book' }));
    const dialog = screen.getByRole('dialog');
    await userEvent.click(within(dialog).getByRole('button', { name: 'Book' }));
    expect(within(dialog).getByRole('alert')).toHaveTextContent('Choose the patient first');
    await userEvent.click(within(dialog).getByLabelText('New to the clinic'));
    await userEvent.type(within(dialog).getByLabelText('Mobile'), '0862345678');
    await userEvent.type(within(dialog).getByLabelText('Note (optional)'), 'ID 29001150100018');
    await userEvent.click(within(dialog).getByRole('button', { name: 'Book' }));
    expect(within(dialog).getByText('Enter the full name.')).toBeInTheDocument();
    expect(within(dialog).getByText('Enter an Egyptian mobile: 01 and 9 more digits.')).toBeInTheDocument();
    expect(within(dialog).getByText("Don't write an ID or phone number here.")).toBeInTheDocument();
    expect(requestsTo(fetchMock, BOOK)).toHaveLength(0);
  });

  it.each([
    [409, 'APPOINTMENT_EXISTS', 'This patient is already on this list.'],
    [409, 'APPOINTMENT_LIST_FULL', 'This list is full. Choose another day.'],
    [400, 'APPOINTMENT_DAY_INVALID', 'Choose a day from today to a year ahead.'],
    [404, 'APPOINTMENT_DOCTOR_NOT_FOUND', 'This doctor no longer takes patients here. Reload the page.'],
  ])('says why it was refused: %i %s', async (status, code, text) => {
    open({ [BOOK]: () => json(status, { code }) });
    await line('Sara Hassan');
    await userEvent.click(screen.getByRole('button', { name: 'Book' }));
    const dialog = screen.getByRole('dialog');
    await userEvent.click(within(dialog).getByLabelText('New to the clinic'));
    await userEvent.type(within(dialog).getByLabelText('Full name'), 'Laila Nour');
    await userEvent.type(within(dialog).getByLabelText('Mobile'), '01001234569');
    await userEvent.click(within(dialog).getByRole('button', { name: 'Book' }));
    expect(await within(dialog).findByRole('alert')).toHaveTextContent(text);
    // What they typed is still there.
    expect(within(dialog).getByLabelText('Full name')).toHaveValue('Laila Nour');
  });
});

describe('changing an appointment', () => {
  it('moves it, and says the new number', async () => {
    const { fetchMock } = open({
      [DOCTORS]: () => json(200, [MONA_DOC, KARIM, { id: 8, name: 'Dr. Left', active: false }]),
      [move(2)]: () => json(200, { ...SARA, doctor_id: 6, day: '2026-12-30', number: 1 }),
    });
    await userEvent.click(within(await line('Sara Hassan')).getByRole('button', { name: 'Change Sara Hassan' }));
    const dialog = screen.getByRole('dialog', { name: 'Sara Hassan' });
    expect(within(dialog).getByLabelText('Time (optional)')).toHaveValue('17:20');
    expect(within(dialog).queryByRole('option', { name: /Dr. Left/ })).toBeNull();
    await userEvent.selectOptions(within(dialog).getByLabelText('Doctor'), 'Dr. Karim Wahba');
    const on = within(dialog).getByLabelText('Day');
    await userEvent.clear(on);
    await userEvent.type(on, '2026-12-30');
    await userEvent.clear(within(dialog).getByLabelText('Time (optional)'));
    await userEvent.click(within(dialog).getByRole('button', { name: 'Move' }));
    await said('Sara Hassan is moved: number 1, Wednesday 30 December');
    expect(bodyOf(requestsTo(fetchMock, move(2))[0])).toEqual({ version: 4, doctor_id: 6, day: '2026-12-30' });
  });

  it.each([
    ['BOOKED', 'Cancel the appointment', 'CANCELLED'],
    ['BOOKED', 'Did not come', 'NO_SHOW'],
    ['WAITING', 'Not here yet', 'BOOKED'],
    ['WAITING', 'Left without seeing the doctor', 'CANCELLED'],
    ['WITH_DOCTOR', 'Back to waiting', 'WAITING'],
    ['NO_SHOW', 'Undo "did not come"', 'BOOKED'],
  ])('from %s: %s', async (from, button, to) => {
    const { fetchMock } = open({ [day()]: list([row({ status: from })]), [step(1)]: () => json(200, row({ status: to })) });
    await userEvent.click(await screen.findByRole('button', { name: 'Change Ahmed Ali' }));
    await userEvent.click(screen.getByRole('button', { name: button }));
    await waitFor(() => expect(bodyOf(requestsTo(fetchMock, step(1))[0])).toEqual({ version: 1, to }));
    await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull());
  });
});

describe('getting there', () => {
  it.each([['DOCTOR'], ['NURSE'], ['RECEPTIONIST']])('is where a %s lands', async (type) => {
    const { view } = openAs([type], '/staff', { [DOCTORS]: () => json(200, []) });
    await waitFor(() => expect(view.path()).toBe('/staff/today'));
    expect(await screen.findByRole('link', { name: 'Today' })).toHaveAttribute('aria-current', 'page');
  });

  it('is closed to an administrator with no other role', async () => {
    const { view } = openAs(['ADMIN'], '/staff/today', { '/api/v1/clinic/staff': () => json(200, []), '/api/v1/clinic/staff/pending': () => json(200, []), '/api/v1/clinic/staff/former': () => json(200, []) });
    await waitFor(() => expect(view.path()).toBe('/staff/team'));
  });

  it('reads right in Arabic', async () => {
    open({}, ['RECEPTIONIST'], 'ar');
    expect(await screen.findByRole('heading', { name: 'النهاردة' })).toBeInTheDocument();
    expect(within(await line('Sara Hassan')).getByRole('button', { name: 'دخّله Sara Hassan' })).toBeInTheDocument();
  });
});
