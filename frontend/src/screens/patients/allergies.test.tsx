import { act, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, describe, expect, it, vi } from 'vitest';
import type { Locale } from '../../i18n/I18n';
import { json, requestsTo, type Handler } from '../../test-backend';
import { MONA, MONA_SUMMARY, NOTHING_WRITTEN, openAs, UNKNOWN } from './testKit';

vi.mock('qrcode', () => ({ default: { toCanvas: vi.fn(async () => undefined) }, toCanvas: vi.fn(async () => undefined) }));

const FILE = '/staff/patients/41';
const LIST = '/api/v1/patients/41/allergies';
const NONE_KNOWN = `${LIST}/none-known`;
const NOT_LOADED = "Allergies couldn't be loaded. Don't treat this as none.";
const NOT_WRITTEN = "No allergies written here. That doesn't mean the patient has none.";

const line = (id: number, substance: string | undefined, more: object = {}) => ({
  id, substance, recorded_by: 'Hoda Samir', recorded_as: 'NURSE', recorded_at: '2026-12-03T10:00:00Z', ...more,
});
const PENICILLIN = line(5, 'Penicillin', { reaction: 'rash' });
const listed = (...lines: object[]) => ({ state: 'LISTED', allergies: lines, earlier: [], earlier_total: 0 });
const NONE = {
  state: 'NONE_KNOWN', allergies: [], earlier: [], earlier_total: 0,
  none_known: line(6, undefined, { recorded_by: 'Dr. Mona Adel', recorded_as: 'DOCTOR' }),
};
const refusal = (code: string, status = 409) => json(status, { status, error: 'x', message: 'x', code });
/** Answers a reading with one thing and a change with another. */
const readsAndChanges = (reading: () => Response | Promise<Response>, change: Handler): Handler => (body, init) =>
  init.method === 'POST' ? change(body, init) : reading();

const open = (types: string[], handlers: Record<string, Handler> = {}, locale: Locale = 'en', path = FILE) => openAs(types, path, handlers, locale);
const block = (name = 'Allergies') => screen.findByRole('region', { name });
const dialog = () => within(screen.getByRole('dialog'));
const button = (name: string | RegExp) => screen.queryByRole('button', { name });
const press = async (name: string | RegExp) => userEvent.click(await screen.findByRole('button', { name }));
const reads = (fetchMock: ReturnType<typeof open>['fetchMock'], path = LIST) =>
  requestsTo(fetchMock, path).filter((r) => r.method !== 'POST').length;
const sent = (fetchMock: ReturnType<typeof open>['fetchMock'], path: string) =>
  requestsTo(fetchMock, path).filter((r) => r.method === 'POST').map((r) => JSON.parse((r.body as string) ?? 'null') as unknown);

afterEach(() => vi.restoreAllMocks());

describe('what the file says about allergies', () => {
  it.each<[Locale, string, string, RegExp]>([
    ['en', 'Allergies', 'From emergency file 30', /Hoda Samir · Nurse · 3 December 2026/],
    ['ar', 'الحساسية', 'من ملف الطوارئ 30', /Hoda Samir · ممرض · 3 ديسمبر 2026/],
  ])('lists them with who, job, date and the emergency file (%s)', async (locale, title, from, who) => {
    open(['NURSE'], { [LIST]: () => json(200, listed(PENICILLIN, line(8, 'لاتكس', { from_file: { id: 61, file_no: 30 } }))) }, locale);

    const items = await within(await block(title)).findAllByRole('listitem');
    expect(items).toHaveLength(2);
    expect(within(items[0]).getByText('Penicillin').tagName).toBe('BDI');
    expect(within(items[0]).getByText('rash').tagName).toBe('BDI');
    expect(items[0]).toHaveTextContent(who);
    expect(within(items[0]).queryByText(from)).not.toBeInTheDocument();
    expect(within(items[1]).getByText('لاتكس')).toBeInTheDocument();
    expect(within(items[1]).getByText(from)).toBeInTheDocument();
    expect((await block(title)).querySelector('.notice svg')).not.toBeNull();
  });

  it.each<[Locale, string, string, RegExp]>([
    ['en', 'Allergies', 'No known allergies', /Dr\. Mona Adel · Doctor · 3 December 2026/],
    ['ar', 'الحساسية', 'مفيش حساسية معروفة', /Dr\. Mona Adel · طبيب · 3 ديسمبر 2026/],
  ])('says that none is known, and who asked (%s)', async (locale, title, words, who) => {
    open(['NURSE'], { [LIST]: () => json(200, NONE) }, locale);
    const box = await block(title);
    expect(await within(box).findByText(words)).toBeInTheDocument();
    expect(box).toHaveTextContent(who);
    expect(box.querySelector('.notice svg')).not.toBeNull();
  });

  it.each<[Locale, string, string]>([
    ['en', 'Allergies', NOT_WRITTEN],
    ['ar', 'الحساسية', 'مفيش حساسية مكتوبة هنا. ده مش معناه إن المريض معندوش.'],
  ])('says that nothing is written (%s)', async (locale, title, words) => {
    open(['NURSE'], {}, locale);
    const box = await block(title);
    expect(await within(box).findByText(words)).toBeInTheDocument();
    expect(box.querySelector('.notice svg')).not.toBeNull();
  });

  it('opens and closes the earlier entries', async () => {
    const earlier = [
      { ...line(4, 'Penicilin'), kind: 'ALLERGY', ending: 'CORRECTED', ended_by: 'Dr. Mona Adel', ended_at: '2026-12-05T10:00:00Z', reason: 'Spelling' },
      { ...line(2, undefined), kind: 'NONE_KNOWN', ending: 'OUTDATED' },
    ];
    open(['NURSE'], { [LIST]: () => json(200, { ...listed(PENICILLIN), earlier, earlier_total: 2 }) });

    const summary = await screen.findByText('Earlier entries (2)');
    expect(screen.getByText('Penicilin')).not.toBeVisible();
    await userEvent.click(summary);
    const entry = screen.getByText('Penicilin').closest('li')!;
    expect(screen.getByText('Penicilin')).toBeVisible();
    expect(entry).toHaveTextContent('Corrected');
    expect(entry).toHaveTextContent('Dr. Mona Adel · 5 December 2026');
    expect(entry).toHaveTextContent('Reason: Spelling');
    const old = screen.getByText('No longer counts: something else was written').closest('li')!;
    expect(old).toHaveTextContent('No known allergies');
    expect(old).not.toHaveTextContent('Reason');
    expect(screen.queryByText(/These are the newest/)).not.toBeInTheDocument();
    await userEvent.click(summary);
    expect(screen.getByText('Penicilin')).not.toBeVisible();
  });

  it.each<[Locale, string, string]>([
    ['en', 'Earlier entries (103)', 'These are the newest 2.'],
    ['ar', 'المكتوب قبل كده (103)', 'دول أحدث 2 بس.'],
  ])('says how many earlier entries there are when it shows only the newest (%s)', async (locale, summary, newest) => {
    const earlier = [4, 2].map((id) => ({ ...line(id, undefined), kind: 'NONE_KNOWN', ending: 'OUTDATED' }));
    open(['NURSE'], { [LIST]: () => json(200, { ...listed(PENICILLIN), earlier, earlier_total: 103 }) }, locale);
    await userEvent.click(await screen.findByText(summary));
    expect(screen.getByText(newest)).toBeVisible();
  });
});

/** Review Focus 1. */
describe('allergies that cannot be read', () => {
  const failures: [string, () => Response][] = [
    ['a server error', () => json(500, {})],
    ['too many requests', () => refusal('RATE_LIMITED', 429)],
    ['a lost network', () => { throw new TypeError('Failed to fetch'); }],
  ];

  it.each(failures)('warns in the file after %s, and never says none', async (_, fail) => {
    let answer = fail;
    open(['DOCTOR'], { [LIST]: () => answer() });
    const box = await block();
    expect(await within(box).findByRole('alert')).toHaveTextContent(NOT_LOADED);
    expect(screen.queryByText('No known allergies')).not.toBeInTheDocument();
    expect(screen.queryByText(NOT_WRITTEN)).not.toBeInTheDocument();

    answer = () => json(200, listed(PENICILLIN));
    await userEvent.click(within(box).getByRole('button', { name: 'Try again' }));
    expect(await within(box).findByText('Penicillin')).toBeInTheDocument();
    expect(within(box).queryByRole('alert')).not.toBeInTheDocument();
  });

  it('warns in Arabic', async () => {
    open(['DOCTOR'], { [LIST]: () => json(500, {}) }, 'ar');
    expect(await screen.findByText('الحساسية ماتحمّلتش. ده مش معناه إن مفيش.')).toBeInTheDocument();
  });

  it('warns in the visit window, where the visit can still be saved', async () => {
    const visits = '/api/v1/patients/41/visits';
    const { fetchMock } = open(['DOCTOR'], {
      [LIST]: () => json(500, {}),
      [visits]: readsAndChanges(() => json(200, []), () => json(201, { id: 1 })),
    });
    await press('Record visit');
    expect(await dialog().findByText(NOT_LOADED)).toBeInTheDocument();
    expect(dialog().queryByText('No known allergies')).not.toBeInTheDocument();
    await userEvent.type(dialog().getByLabelText('Diagnosis'), 'Flu');
    await userEvent.click(dialog().getByRole('button', { name: 'Save' }));
    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
    expect(sent(fetchMock, visits)).toHaveLength(1);
  });
});

describe('who can do what', () => {
  const withOne = { [LIST]: () => json(200, listed(PENICILLIN)) };

  it('a nurse adds, but does not correct or remove', async () => {
    open(['NURSE'], withOne);
    await screen.findByText('Penicillin');
    expect(button('Add allergy')).toBeInTheDocument();
    expect(button('No known allergies')).not.toBeInTheDocument();
    expect(button(/^Correct/)).not.toBeInTheDocument();
    expect(button(/^Remove/)).not.toBeInTheDocument();
  });

  it('"no known allergies" is offered only while nothing is written', async () => {
    open(['NURSE']);
    await screen.findByText(NOT_WRITTEN);
    expect(button('Add allergy')).toBeInTheDocument();
    expect(button('No known allergies')).toBeInTheDocument();
  });

  it('a verified doctor has all of it, and the buttons name their line', async () => {
    open(['DOCTOR'], withOne);
    await screen.findByText('Penicillin');
    expect(button('Add allergy')).toBeInTheDocument();
    expect(button('Correct Penicillin')).toBeInTheDocument();
    expect(button('Remove Penicillin')).toBeInTheDocument();
  });

  it('"no known allergies" can be removed but not corrected', async () => {
    open(['DOCTOR'], { [LIST]: () => json(200, NONE) });
    expect(await screen.findByRole('button', { name: 'Remove No known allergies' })).toBeInTheDocument();
    expect(button('Add allergy')).toBeInTheDocument();
    expect(button(/^Correct/)).not.toBeInTheDocument();
  });

  it('a doctor whose licence is not verified has what a nurse has', async () => {
    open(['DOCTOR'], { ...withOne, '/api/v1/me/licence': () => json(200, { status: 'PENDING' }) });
    await screen.findByText('Penicillin');
    await waitFor(() => expect(button(/^Correct/)).not.toBeInTheDocument());
    expect(button('Add allergy')).toBeInTheDocument();
    expect(button(/^Remove/)).not.toBeInTheDocument();
  });

  // An administrator who is nothing else can't open a patient's file at all.
  it.each<[Locale, string]>([
    ['en', 'Doctors and nurses keep the allergies. If the patient mentions one, tell them.'],
    ['ar', 'الحساسية بيكتبها الدكاترة والتمريض. لو المريض قالك على حاجة، بلّغهم.'],
  ])('reception sees one line, and nothing is requested (%s)', async (locale, words) => {
    const { fetchMock } = open(['RECEPTIONIST'], withOne, locale);
    expect(await screen.findByText(words)).toBeInTheDocument();
    expect(requestsTo(fetchMock, LIST)).toHaveLength(0);
  });

  it('a linked file shows the list without buttons', async () => {
    open(['DOCTOR'], {
      '/api/v1/patients/61': () => json(200, { ...UNKNOWN, linked_to: { id: 41, file_no: 12 } }),
      '/api/v1/patients/61/allergies': () => json(200, listed(PENICILLIN)),
    }, 'en', '/staff/patients/61');
    await screen.findByText('Penicillin');
    for (const name of ['Add allergy', 'No known allergies', /^Correct/, /^Remove/]) expect(button(name)).not.toBeInTheDocument();
  });
});

describe('adding', () => {
  it.each<[Locale, string, string, string, string, string, string]>([
    ['en', 'Allergies', 'Add allergy', 'Allergic to', 'What happens? (if known)', 'The patient can read what you write here.', 'Save'],
    ['ar', 'الحساسية', 'ضيف حساسية', 'حساسية من إيه؟', 'بيحصله إيه؟ (لو معروف)', 'المريض بيقدر يقرا اللي هتكتبه هنا.', 'حفظ'],
  ])('sends one request, and shows the answer without reading again (%s)', async (locale, title, add, substance, reaction, note, save) => {
    const { fetchMock } = open(['NURSE'], {
      [LIST]: readsAndChanges(() => json(200, NOTHING_WRITTEN), () => json(201, listed(PENICILLIN))),
    }, locale);
    await press(add);
    expect(dialog().getByText(note)).toBeInTheDocument();
    const saving = dialog().getByRole('button', { name: save });
    expect(saving).toBeDisabled();
    await userEvent.type(dialog().getByLabelText(substance), '   ');
    expect(saving).toBeDisabled();
    await userEvent.type(dialog().getByLabelText(substance), 'Penicillin ');
    await userEvent.type(dialog().getByLabelText(reaction), 'rash');
    await userEvent.dblClick(saving);

    expect(await within(await block(title)).findByText('Penicillin')).toBeInTheDocument();
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
    expect(sent(fetchMock, LIST)).toEqual([{ substance: 'Penicillin', reaction: 'rash' }]);
    expect(reads(fetchMock)).toBe(1);
  });

  it.each([
    ['ALLERGY_LISTED', 'This allergy is already on the list.'],
    ['ALLERGY_LIMIT', 'This list is full: 50 allergies.'],
    ['SELF_ALLERGY', "You can't change the allergies in your own file."],
    ['PATIENT_FILE_LINKED', 'Someone changed this file. Check it and try again.'],
    ['SOMETHING_ELSE', 'Something went wrong'],
  ])('%s keeps what was typed and says why', async (code, words) => {
    open(['NURSE'], { [LIST]: readsAndChanges(() => json(200, NOTHING_WRITTEN), () => refusal(code)) });
    await press('Add allergy');
    await userEvent.type(dialog().getByLabelText('Allergic to'), 'Penicillin');
    await userEvent.click(dialog().getByRole('button', { name: 'Save' }));
    expect(await dialog().findByRole('alert')).toHaveTextContent(words);
    expect(dialog().getByLabelText('Allergic to')).toHaveValue('Penicillin');
    expect(dialog().getByRole('button', { name: 'Save' })).toBeEnabled();
  });

  it('already on the list: the block behind the window shows it', async () => {
    const answers = [NOTHING_WRITTEN, listed(PENICILLIN)];
    open(['NURSE'], { [LIST]: readsAndChanges(() => json(200, answers.shift()), () => refusal('ALLERGY_LISTED')) });
    await press('Add allergy');
    await userEvent.type(dialog().getByLabelText('Allergic to'), 'penicillin');
    await userEvent.click(dialog().getByRole('button', { name: 'Save' }));
    await dialog().findByRole('alert');
    expect(await within(await block()).findByText('Penicillin')).toBeInTheDocument();
  });
});

/** Review Focus 2, for the colleague whose page is still open when a doctor links the file. */
it.each(['Add allergy', 'No known allergies'])('%s: the file was linked meanwhile, so the page behind reads it again', async (name) => {
  let linked = false;
  const at61 = '/api/v1/patients/61/allergies';
  const { fetchMock } = open(['NURSE'], {
    '/api/v1/patients/61': () => json(200, linked ? { ...UNKNOWN, linked_to: { id: 41, file_no: 12 } } : UNKNOWN),
    [at61]: readsAndChanges(
      () => json(200, linked ? listed(PENICILLIN) : NOTHING_WRITTEN),
      () => { linked = true; return refusal('PATIENT_FILE_LINKED'); },
    ),
    [`${at61}/none-known`]: () => { linked = true; return refusal('PATIENT_FILE_LINKED'); },
  }, 'en', '/staff/patients/61');
  await press(name);
  if (name === 'Add allergy') await userEvent.type(dialog().getByLabelText('Allergic to'), 'Dust');
  await userEvent.click(dialog().getByRole('button', { name: name === 'Add allergy' ? 'Save' : name }));

  expect(await dialog().findByRole('alert')).toHaveTextContent('Someone changed this file. Check it and try again.');
  expect(await within(await block()).findByText('Penicillin')).toBeInTheDocument();
  expect(screen.queryByText(/No allergies written here/)).not.toBeInTheDocument();
  if (name === 'Add allergy') expect(dialog().getByLabelText('Allergic to')).toHaveValue('Dust');
  expect(reads(fetchMock, at61)).toBe(2);
  await userEvent.click(dialog().getByRole('button', { name: /Cancel|Back/ }));
  expect(button('Add allergy')).not.toBeInTheDocument();
});

describe('"no known allergies"', () => {
  it.each<[Locale, string, string, string]>([
    ['en', 'Allergies', 'No known allergies', 'Did you ask the patient, and they know of none?'],
    ['ar', 'الحساسية', 'مفيش حساسية معروفة', 'سألت المريض وقال إنه ميعرفش إن عنده حساسية؟'],
  ])('asks first, then sends one request (%s)', async (locale, title, words, question) => {
    const { fetchMock } = open(['NURSE'], { [NONE_KNOWN]: () => json(200, NONE) }, locale);
    await press(words);
    expect(dialog().getByText(question)).toBeInTheDocument();
    expect(sent(fetchMock, NONE_KNOWN)).toHaveLength(0);
    await userEvent.dblClick(dialog().getByRole('button', { name: words }));
    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
    expect(await block(title)).toHaveTextContent('Dr. Mona Adel');
    expect(sent(fetchMock, NONE_KNOWN)).toHaveLength(1);
    expect(reads(fetchMock)).toBe(1);
  });

  it('an allergy written meanwhile is shown instead', async () => {
    const answers = [NOTHING_WRITTEN, listed(PENICILLIN)];
    open(['NURSE'], { [LIST]: () => json(200, answers.shift()), [NONE_KNOWN]: () => refusal('ALLERGY_STANDS') });
    await press('No known allergies');
    await userEvent.click(dialog().getByRole('button', { name: 'No known allergies' }));
    expect(await screen.findByText('Someone has just written an allergy. This is the new list.')).toBeInTheDocument();
    expect(screen.getByText('Penicillin')).toBeInTheDocument();
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
  });
});

describe('correcting and removing', () => {
  const doctorWith = (more: Record<string, Handler>, answers: object[] = [listed(PENICILLIN)]) =>
    open(['DOCTOR'], { [LIST]: () => json(200, answers.length > 1 ? answers.shift() : answers[0]), ...more });

  it('a correction starts from the line and needs a reason', async () => {
    const { fetchMock } = doctorWith({
      '/api/v1/allergies/5/correct': () => json(201, listed(line(9, 'Penicillin', { reaction: 'Trouble breathing' }))),
    });
    await press('Correct Penicillin');
    expect(dialog().getByLabelText('Allergic to')).toHaveValue('Penicillin');
    const what = dialog().getByLabelText('What happens? (if known)');
    expect(what).toHaveValue('rash');
    await userEvent.clear(what);
    await userEvent.type(what, 'Trouble breathing');
    expect(dialog().getByRole('button', { name: 'Save' })).toBeDisabled();
    await userEvent.type(dialog().getByLabelText('Reason'), 'The mother told us');
    await userEvent.dblClick(dialog().getByRole('button', { name: 'Save' }));

    expect(await within(await block()).findByText('Trouble breathing')).toBeInTheDocument();
    expect(sent(fetchMock, '/api/v1/allergies/5/correct')).toEqual([
      { substance: 'Penicillin', reaction: 'Trouble breathing', reason: 'The mother told us' },
    ]);
    expect(reads(fetchMock)).toBe(1);
  });

  it('a removal names the line and needs a reason', async () => {
    const { fetchMock } = doctorWith({ '/api/v1/allergies/5/remove': () => json(200, NOTHING_WRITTEN) });
    await press('Remove Penicillin');
    expect(dialog().getByText('Penicillin')).toBeInTheDocument();
    const remove = dialog().getByRole('button', { name: 'Remove' });
    expect(remove).toBeDisabled();
    await userEvent.type(dialog().getByLabelText('Reason'), 'Tested: not allergic');
    await userEvent.dblClick(remove);
    expect(await screen.findByText(NOT_WRITTEN)).toBeInTheDocument();
    expect(sent(fetchMock, '/api/v1/allergies/5/remove')).toEqual([{ reason: 'Tested: not allergic' }]);
  });

  it('a licence withdrawn meanwhile keeps what was typed', async () => {
    doctorWith({ '/api/v1/allergies/5/correct': () => refusal('DOCTOR_NOT_VERIFIED', 403) });
    await press('Correct Penicillin');
    await userEvent.type(dialog().getByLabelText('Reason'), 'Spelling');
    await userEvent.click(dialog().getByRole('button', { name: 'Save' }));
    expect(await dialog().findByRole('alert')).toHaveTextContent("Not saved. Your licence isn't verified now.");
    expect(dialog().getByLabelText('Reason')).toHaveValue('Spelling');
  });

  it.each(['Correct', 'Remove'])('%s: someone was first, so the window closes and the new list shows', async (action) => {
    doctorWith({ [`/api/v1/allergies/5/${action.toLowerCase()}`]: () => refusal('ALLERGY_CHANGED') },
      [listed(PENICILLIN), listed(line(9, 'Amoxicillin'))]);
    await press(`${action} Penicillin`);
    await userEvent.type(dialog().getByLabelText('Reason'), 'Spelling');
    await userEvent.click(dialog().getByRole('button', { name: action === 'Correct' ? 'Save' : 'Remove' }));
    expect(await screen.findByText('Someone else changed this line. This is the new list.')).toBeInTheDocument();
    expect(screen.getByText('Amoxicillin')).toBeInTheDocument();
    expect(screen.queryByText('Penicillin')).not.toBeInTheDocument();
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
  });

  it('does not call a list new that could not be read', async () => {
    const answers = [() => json(200, listed(PENICILLIN)), () => json(500, {})];
    open(['DOCTOR'], { [LIST]: () => answers.shift()!(), '/api/v1/allergies/5/remove': () => refusal('ALLERGY_CHANGED') });
    await press('Remove Penicillin');
    await userEvent.type(dialog().getByLabelText('Reason'), 'Mistake');
    await userEvent.click(dialog().getByRole('button', { name: 'Remove' }));
    expect(await screen.findByText(NOT_LOADED)).toBeInTheDocument();
    expect(screen.queryByText(/This is the new list/)).not.toBeInTheDocument();
    expect(screen.queryByText('Penicillin')).not.toBeInTheDocument();
  });
});

describe('after a change', () => {
  const answerBox = async () => (await block()).querySelector('.allergy-now');

  it('nothing takes the focus when the file opens', async () => {
    open(['DOCTOR'], { [LIST]: () => json(200, listed(PENICILLIN)) });
    await screen.findByText('Penicillin');
    expect(document.body).toHaveFocus();
  });

  it('"no known allergies": its button is gone, so the focus goes to the new answer', async () => {
    open(['NURSE'], { [NONE_KNOWN]: () => json(200, NONE) });
    await press('No known allergies');
    await userEvent.click(dialog().getByRole('button', { name: 'No known allergies' }));
    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
    expect(await answerBox()).toHaveFocus();
    expect(await answerBox()).toHaveTextContent('Dr. Mona Adel');
  });

  it.each(['Correct', 'Remove'])('%s: the line is gone, so the focus goes to the new list', async (action) => {
    open(['DOCTOR'], {
      [LIST]: () => json(200, listed(PENICILLIN)),
      [`/api/v1/allergies/5/${action.toLowerCase()}`]: () => json(200, listed(line(9, 'Amoxicillin'))),
    });
    await press(`${action} Penicillin`);
    await userEvent.type(dialog().getByLabelText('Reason'), 'Spelling');
    await userEvent.click(dialog().getByRole('button', { name: action === 'Correct' ? 'Save' : 'Remove' }));
    await screen.findByText('Amoxicillin');
    expect(await answerBox()).toHaveFocus();
  });

  it('someone was first: the focus waits where the new list will be', async () => {
    const answers = [listed(PENICILLIN), listed(line(9, 'Amoxicillin'))];
    open(['DOCTOR'], { [LIST]: () => json(200, answers.shift()), '/api/v1/allergies/5/remove': () => refusal('ALLERGY_CHANGED') });
    await press('Remove Penicillin');
    await userEvent.type(dialog().getByLabelText('Reason'), 'Mistake');
    await userEvent.click(dialog().getByRole('button', { name: 'Remove' }));
    await screen.findByText('Amoxicillin');
    expect(await answerBox()).toHaveFocus();
  });

  it('adding, or closing without a change: the focus goes back to the button', async () => {
    open(['NURSE'], { [LIST]: readsAndChanges(() => json(200, NOTHING_WRITTEN), () => json(201, listed(PENICILLIN))) });
    await press('No known allergies');
    await userEvent.click(dialog().getByRole('button', { name: 'Back' }));
    expect(button('No known allergies')).toHaveFocus();
    await press('Add allergy');
    await userEvent.type(dialog().getByLabelText('Allergic to'), 'Penicillin');
    await userEvent.click(dialog().getByRole('button', { name: 'Save' }));
    await screen.findByText('Penicillin');
    expect(button('Add allergy')).toHaveFocus();
  });

  it('a screen reader is told what the list says now, and a failed reading only once', async () => {
    const answers = [() => json(200, listed(PENICILLIN)), () => json(500, {})];
    open(['DOCTOR'], { [LIST]: () => answers.shift()!() });
    await screen.findByText('Penicillin');
    const box = await answerBox();
    expect(box).toHaveAttribute('aria-live', 'polite');
    expect(box).toHaveTextContent('Penicillin');
    await press('Record visit');
    await userEvent.click(dialog().getByRole('button', { name: 'Cancel' }));
    expect(await within(await block()).findByRole('alert')).toHaveTextContent(NOT_LOADED);
    expect(await answerBox()).toBe(box);
    expect(box).toHaveAttribute('aria-live', 'off');
  });

  it('"this is the new list" goes away once the list is read again', async () => {
    const answers = [listed(PENICILLIN), listed(line(9, 'Amoxicillin')), listed(line(9, 'Amoxicillin'), line(10, 'Latex'))];
    open(['DOCTOR'], { [LIST]: () => json(200, answers.shift()), '/api/v1/allergies/5/remove': () => refusal('ALLERGY_CHANGED') });
    await press('Remove Penicillin');
    await userEvent.type(dialog().getByLabelText('Reason'), 'Mistake');
    await userEvent.click(dialog().getByRole('button', { name: 'Remove' }));
    await screen.findByText(/This is the new list/);
    await press('Record visit');
    await dialog().findByText('Latex');
    expect(screen.queryByText(/This is the new list/)).not.toBeInTheDocument();
  });

  it('"this is the new list" waits for a list that could be read', async () => {
    const answers = [() => json(200, listed(PENICILLIN)), () => json(500, {}), () => json(200, listed(line(9, 'Amoxicillin')))];
    open(['DOCTOR'], { [LIST]: () => answers.shift()!(), '/api/v1/allergies/5/remove': () => refusal('ALLERGY_CHANGED') });
    await press('Remove Penicillin');
    await userEvent.type(dialog().getByLabelText('Reason'), 'Mistake');
    await userEvent.click(dialog().getByRole('button', { name: 'Remove' }));
    await press('Try again');
    expect(await screen.findByText('Amoxicillin')).toBeInTheDocument();
    expect(screen.getByText(/This is the new list/)).toBeInTheDocument();
    expect(await answerBox()).toHaveFocus();
  });
});

/** Review Focus 2. */
describe('a file that changes while it is open', () => {
  const AT_61 = '/api/v1/patients/61/allergies';
  const linked = { ...UNKNOWN, linked_to: { id: 41, file_no: 12 } };

  it('linking reads the list again', async () => {
    const answers = [listed(line(8, 'Latex')), listed(line(8, 'Latex'), PENICILLIN)];
    const { fetchMock } = open(['DOCTOR'], {
      [AT_61]: () => json(200, answers.shift()),
      '/api/v1/patients/search?file_no=12': () => json(200, { items: [MONA_SUMMARY], has_more: false }),
      '/api/v1/patients/61/link': () => json(200, linked),
    }, 'en', '/staff/patients/61');
    await screen.findByText('Latex');
    await press('Same person as another file?');
    await userEvent.type(dialog().getByLabelText('File number of the patient'), '12');
    await userEvent.click(dialog().getByRole('button', { name: 'Find' }));
    await press('Yes, link them');
    expect(await screen.findByText('Penicillin')).toBeInTheDocument();
    expect(reads(fetchMock, AT_61)).toBe(2);
  });

  it('undoing the link reads it again, and the old list goes at once', async () => {
    let answer: (r: Response) => void = () => undefined;
    const second = new Promise<Response>((resolve) => { answer = resolve; });
    const answers: (Response | Promise<Response>)[] = [json(200, listed(line(8, 'Latex'), PENICILLIN)), second];
    open(['DOCTOR'], {
      '/api/v1/patients/61': () => json(200, linked),
      [AT_61]: () => answers.shift()!,
      '/api/v1/patients/61/unlink': () => json(200, UNKNOWN),
    }, 'en', '/staff/patients/61');
    await screen.findByText('Penicillin');
    await press('Undo link');
    await userEvent.click(dialog().getByRole('button', { name: 'Undo link' }));
    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
    expect(screen.queryByText('Penicillin')).not.toBeInTheDocument();
    await act(async () => answer(json(200, listed(line(8, 'Latex')))));
    expect(await screen.findByText('Latex')).toBeInTheDocument();
    expect(screen.queryByText('Penicillin')).not.toBeInTheDocument();
  });

  it('adding an ID reads it again', async () => {
    const { fetchMock } = open(['DOCTOR'], {
      '/api/v1/patients/61/identity': () => json(200, { ...MONA, id: 61, file_no: 30 }),
      '/api/v1/patients/61/portal-access': () => json(200, { identity_verified: false, access: 'NONE' }),
    }, 'en', '/staff/patients/61');
    await screen.findByText(NOT_WRITTEN);
    await press('Add ID');
    await userEvent.type(dialog().getByLabelText('National ID number'), '29001150100018');
    await userEvent.type(dialog().getByLabelText('Full name'), 'Mona Ali');
    await userEvent.type(dialog().getByLabelText('Mobile'), '01001234567');
    await userEvent.click(dialog().getByRole('button', { name: 'Add ID' }));
    await waitFor(() => expect(reads(fetchMock, AT_61)).toBe(2));
  });
});

describe('the visit window', () => {
  it.each<[Locale, string, string]>([
    ['en', 'Record visit', 'Checking for changes…'],
    ['ar', 'سجّل زيارة', 'بنشوف لو فيه تغيير…'],
  ])('says that the last list is being checked, until the answer comes (%s)', async (locale, record, checking) => {
    let answer: (r: Response) => void = () => undefined;
    const second = new Promise<Response>((resolve) => { answer = resolve; });
    const answers: (Response | Promise<Response>)[] = [json(200, listed(PENICILLIN)), second];
    open(['DOCTOR'], { [LIST]: () => answers.shift()! }, locale);
    await screen.findByText('Penicillin');
    expect(screen.queryByText(checking)).not.toBeInTheDocument();
    await press(record);
    expect(dialog().getByText(checking)).toBeInTheDocument();
    expect(dialog().getByText('Penicillin')).toBeInTheDocument();
    await act(async () => answer(json(200, listed(PENICILLIN))));
    expect(screen.queryByText(checking)).not.toBeInTheDocument();
  });

  it('stops saying so when the reading fails', async () => {
    const answers = [() => json(200, listed(PENICILLIN)), () => json(500, {})];
    open(['DOCTOR'], { [LIST]: () => answers.shift()!() });
    await screen.findByText('Penicillin');
    await press('Record visit');
    await dialog().findByText(NOT_LOADED);
    expect(screen.queryByText('Checking for changes…')).not.toBeInTheDocument();
  });

  it('tells a screen reader what the check found, inside the window', async () => {
    const answers = [listed(PENICILLIN), listed(PENICILLIN, line(9, 'Latex'))];
    open(['DOCTOR'], { [LIST]: () => json(200, answers.shift()) });
    await screen.findByText('Penicillin');
    await press('Record visit');
    expect((await dialog().findByText('Latex')).closest('[aria-live]')).toHaveAttribute('aria-live', 'polite');
  });

  it('"Try again" is gone once pressed, so the focus waits where the list will be', async () => {
    const answers = [() => json(500, {}), () => json(500, {}), () => json(200, listed(PENICILLIN))];
    open(['DOCTOR'], { [LIST]: () => answers.shift()!() });
    await screen.findByText(NOT_LOADED);
    await press('Record visit');
    await waitFor(() => expect(screen.queryByText('Checking for changes…')).not.toBeInTheDocument());
    await userEvent.click(dialog().getByRole('button', { name: 'Try again' }));
    await dialog().findByText('Penicillin');
    expect(screen.getByRole('dialog').querySelector('.allergy-now')).toHaveFocus();
  });

  it('opens on the date, also after a reading that failed', async () => {
    open(['DOCTOR'], { [LIST]: () => json(500, {}) });
    await screen.findByText(NOT_LOADED);
    await press('Record visit');
    expect(dialog().getByRole('button', { name: 'Try again' })).toBeInTheDocument();
    expect(dialog().getByLabelText('Date and time')).toHaveFocus();
  });

  it('reads again when it opens, and shows the last list until then', async () => {
    let answer: (r: Response) => void = () => undefined;
    const second = new Promise<Response>((resolve) => { answer = resolve; });
    const answers: (Response | Promise<Response>)[] = [json(200, listed(PENICILLIN)), second];
    const { fetchMock } = open(['DOCTOR'], { [LIST]: () => answers.shift()! });
    await screen.findByText('Penicillin');
    await press('Record visit');
    expect(dialog().getByText('Allergies')).toBeInTheDocument();
    expect(dialog().getByText('Penicillin')).toBeInTheDocument();
    expect(dialog().queryByRole('button', { name: /^(Correct|Remove|Add)/ })).not.toBeInTheDocument();
    expect(reads(fetchMock)).toBe(2);
    await act(async () => answer(json(200, listed(PENICILLIN, line(9, 'Latex')))));
    expect(await dialog().findByText('Latex')).toBeInTheDocument();
  });

  it('swaps the list for the warning when that reading fails', async () => {
    const answers = [() => json(200, NONE), () => json(500, {})];
    open(['DOCTOR'], { [LIST]: () => answers.shift()!() });
    await screen.findByText('No known allergies');
    await press('Record visit');
    expect(await dialog().findByText(NOT_LOADED)).toBeInTheDocument();
    expect(screen.queryByText('No known allergies')).not.toBeInTheDocument();
  });

  it('a slow reading does not undo a newer change', async () => {
    let answer: (r: Response) => void = () => undefined;
    const slow = new Promise<Response>((resolve) => { answer = resolve; });
    const answers: (Response | Promise<Response>)[] = [json(200, NOTHING_WRITTEN), slow];
    open(['DOCTOR'], { [LIST]: readsAndChanges(() => answers.shift()!, () => json(201, listed(PENICILLIN))) });
    await screen.findByText(NOT_WRITTEN);
    await press('Record visit');
    await userEvent.click(dialog().getByRole('button', { name: 'Cancel' }));
    await press('Add allergy');
    await userEvent.type(dialog().getByLabelText('Allergic to'), 'Penicillin');
    await userEvent.click(dialog().getByRole('button', { name: 'Save' }));
    await screen.findByText('Penicillin');
    await act(async () => answer(json(200, NOTHING_WRITTEN)));
    expect(screen.getByText('Penicillin')).toBeInTheDocument();
  });
});
