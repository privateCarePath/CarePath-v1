import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import type { Locale } from '../../i18n/I18n';
import { json, requestsTo, type Handler } from '../../test-backend';
import { openAs } from '../patients/testKit';

// The administrator's access log: finding a file by its number, what a line says, and what happens
// when an address, an answer or a page goes wrong.

const log = (params: string) => `/api/v1/clinic/access-log?${params}`;
const FILE_12 = log('file_no=12&everything=false');
const FILE_15 = log('file_no=15&everything=false');
const FILE_12_ALL = log('file_no=12&everything=true');
const ON_DAY = log('file_no=12&day=2026-12-23&everything=false');

const line = (over: Record<string, unknown> = {}) => ({
  at: '2026-12-22T23:12:00Z',
  actor_type: 'STAFF',
  action: 'VIEW_PROFILE',
  actor_name: 'Mona Adel',
  actor_staff_types: 'RECEPTIONIST',
  ...over,
});
const answer = (fileNo: number, items: unknown[], over: Record<string, unknown> = {}) =>
  json(200, { file_no: fileNo, linked_files: [], items, ...over });
const notFound = () => json(404, { status: 404, code: 'PATIENT_NOT_FOUND', message: 'Patient not found' });

const open = (path: string, handlers: Record<string, Handler> = {}, locale: Locale = 'en', roles = ['ADMIN']) =>
  openAs(roles, path, handlers, locale);

const lines = () => screen.findAllByRole('article');
const asked = (fetchMock: ReturnType<typeof open>['fetchMock']) =>
  fetchMock.mock.calls.map(([url]) => String(url)).filter((url) => url.includes('access-log'));
const fileBox = () => screen.findByRole('textbox', { name: 'File number' });
const show = () => userEvent.click(screen.getByRole('button', { name: 'Show' }));

beforeEach(() => localStorage.clear());
afterEach(() => vi.restoreAllMocks());

describe('the menu', () => {
  const hrefs = () =>
    within(screen.getByRole('navigation'))
      .getAllByRole('link')
      .map((l) => l.getAttribute('href'));

  it('has the access log between Reports and Staff', async () => {
    open('/staff/access');
    expect(await screen.findByRole('link', { name: 'Access log' })).toHaveAttribute('aria-current', 'page');
    expect(hrefs()).toEqual(['/staff/reports', '/staff/access', '/staff/team']);
  });

  it('has it after Today, Patients and Reports for an administrator who is a doctor too', async () => {
    open('/staff/access', {}, 'en', ['ADMIN', 'DOCTOR']);
    await screen.findByRole('link', { name: 'Access log' });
    expect(hrefs()).toEqual(['/staff/today', '/staff/patients', '/staff/reports', '/staff/access', '/staff/team']);
  });

  it('leaves it out for a doctor, and sends them to their own page', async () => {
    const { view, fetchMock } = open('/staff/access?file=12', {}, 'en', ['DOCTOR']);
    await waitFor(() => expect(view.path()).toBe('/staff/today'));
    expect(screen.queryByRole('link', { name: 'Access log' })).not.toBeInTheDocument();
    expect(asked(fetchMock)).toEqual([]);
  });

  it('leaves it out while the clinic waits for review', async () => {
    open('/staff', {
      '/api/v1/clinic/status': () => json(200, { verification_status: 'PENDING', created_at: '2026-11-01T09:00:00Z' }),
      '/api/v1/clinic/staff': () => json(200, []),
      '/api/v1/clinic/staff/pending': () => json(200, []),
    });
    expect(await screen.findByRole('link', { name: 'Staff' })).toBeInTheDocument();
    await waitFor(() => expect(screen.queryByRole('link', { name: 'Access log' })).not.toBeInTheDocument());
  });
});

describe('finding a file', () => {
  it('asks for a number first', async () => {
    const { fetchMock } = open('/staff/access');
    expect(await screen.findByRole('heading', { name: 'Who opened a file' })).toBeInTheDocument();
    expect(await fileBox()).toHaveValue('');
    expect(screen.queryByRole('tablist')).not.toBeInTheDocument();
    expect(asked(fetchMock)).toEqual([]);
  });

  it('reads the log of the number and the day, and keeps both in the address', async () => {
    const { view, fetchMock } = open('/staff/access', { [ON_DAY]: () => answer(12, [line()]) });
    await userEvent.type(await fileBox(), '12');
    await userEvent.type(screen.getByLabelText('That day and earlier (optional)'), '2026-12-23');
    await show();

    expect(await screen.findByRole('heading', { name: 'File 12' })).toBeInTheDocument();
    expect(await lines()).toHaveLength(1);
    expect(asked(fetchMock)).toEqual([ON_DAY]);
    expect(view.search()).toBe('?file=12&day=2026-12-23');
  });

  it('shows the same after a reload at that address', async () => {
    open('/staff/access?file=12&day=2026-12-23', { [ON_DAY]: () => answer(12, [line()]) });
    expect(await screen.findByRole('heading', { name: 'File 12' })).toBeInTheDocument();
    expect(await fileBox()).toHaveValue('12');
    expect(screen.getByLabelText('That day and earlier (optional)')).toHaveValue('2026-12-23');
  });

  it('goes back to the search before', async () => {
    const { view } = open('/staff/access?file=12', {
      [FILE_12]: () => answer(12, [line()]),
      [FILE_15]: () => answer(15, [line()]),
    });
    await screen.findByRole('heading', { name: 'File 12' });
    await userEvent.clear(await fileBox());
    await userEvent.type(await fileBox(), '15');
    await show();
    await screen.findByRole('heading', { name: 'File 15' });

    await view.go(-1);
    expect(await screen.findByRole('heading', { name: 'File 12' })).toBeInTheDocument();
    expect(await fileBox()).toHaveValue('12');
  });

  it('reads the list again when the same search is sent again', async () => {
    const { fetchMock } = open('/staff/access?file=12', { [FILE_12]: () => answer(12, [line()]) });
    await lines();
    await show();
    await waitFor(() => expect(requestsTo(fetchMock, FILE_12)).toHaveLength(2));
  });

  it.each(['١٢ ', ' 1 2', '012'])('finds file 12 typed as "%s"', async (typed) => {
    const { view, fetchMock } = open('/staff/access', { [FILE_12]: () => answer(12, [line()]) });
    await userEvent.type(await fileBox(), typed);
    await show();
    expect(await screen.findByRole('heading', { name: 'File 12' })).toBeInTheDocument();
    expect(asked(fetchMock)).toEqual([FILE_12]);
    expect(view.search()).toBe('?file=12');
  });

  // The last two are a mobile and a national ID: neither may reach an address.
  it.each(['', 'abc', '0', '1234567890', '01001234567', '29001150101234'])(
    'asks for the file number when it is "%s", and sends nothing',
    async (typed) => {
      const { view, fetchMock } = open('/staff/access');
      const box = await fileBox();
      if (typed) await userEvent.type(box, typed);
      await show();
      expect(box).toHaveAccessibleDescription('Enter the file number in digits.');
      expect(box).toBeInvalid();
      expect(box).toHaveFocus();
      expect(view.search()).toBe('');
      expect(asked(fetchMock)).toEqual([]);
    },
  );

  it.each(['2  9  0  0  1  1  5  0  1  0  1  2  3  4', '0 1 0 0 1 2 3 4 5 6 7'])(
    'never cuts a pasted ID or mobile down to a file number: "%s"',
    async (pasted) => {
      const { view, fetchMock } = open('/staff/access');
      await userEvent.click(await fileBox());
      await userEvent.paste(pasted);
      await show();
      expect(await fileBox()).toBeInvalid();
      expect(view.search()).toBe('');
      expect(asked(fetchMock)).toEqual([]);
    },
  );

  it('stops at a half-typed day, and sends nothing', async () => {
    // jsdom has no half-typed day: the browser reports one as an invalid field with an empty value.
    vi.spyOn(HTMLInputElement.prototype, 'reportValidity').mockReturnValue(false);
    const { view, fetchMock } = open('/staff/access');
    await userEvent.type(await fileBox(), '12');
    await show();
    expect(view.search()).toBe('');
    expect(asked(fetchMock)).toEqual([]);
  });

  it('goes back past a search that was sent again', async () => {
    const { view } = open('/staff/access?file=15', {
      [FILE_12]: () => answer(12, [line()]),
      [FILE_15]: () => answer(15, [line()]),
    });
    await userEvent.clear(await fileBox());
    await userEvent.type(await fileBox(), '12');
    await show();
    await screen.findByRole('heading', { name: 'File 12' });
    await show();
    await show();
    await view.go(-1);
    expect(await screen.findByRole('heading', { name: 'File 15' })).toBeInTheDocument();
  });

  it.each(['abc', '0', '29001150101234'])('shows an empty form for ?file=%s, and sends nothing', async (file) => {
    const { fetchMock } = open(`/staff/access?file=${file}`);
    expect(await fileBox()).toHaveValue('');
    expect(screen.queryByRole('tablist')).not.toBeInTheDocument();
    expect(asked(fetchMock)).toEqual([]);
  });

  it.each(['nonsense', '2026-02-30', '0026-12-23', '2026-12-23T00:00'])('drops ?day=%s', async (day) => {
    const { fetchMock } = open(`/staff/access?file=12&day=${day}`, { [FILE_12]: () => answer(12, [line()]) });
    await lines();
    expect(screen.getByLabelText('That day and earlier (optional)')).toHaveValue('');
    expect(asked(fetchMock)).toEqual([FILE_12]);
  });

  it('never shows a late answer under another number', async () => {
    let late: (r: Response) => void = () => {};
    const { view } = open('/staff/access?file=12', {
      [FILE_12]: () => new Promise<Response>((resolve) => (late = resolve)),
      [FILE_15]: () => answer(15, [line({ actor_name: 'Of file 15' })]),
    });
    await fileBox();
    await view.go('/staff/access?file=15');
    await screen.findByText('Of file 15');
    late(answer(12, [line({ actor_name: 'Of file 12' })]));
    await new Promise((r) => setTimeout(r, 20));

    expect(screen.getByRole('heading', { name: 'File 15' })).toBeInTheDocument();
    expect(screen.queryByText('Of file 12')).not.toBeInTheDocument();
  });
});

describe('a line', () => {
  const ACTIONS: [string, string, string][] = [
    ['REGISTER_PATIENT', 'Registered the patient', 'تسجيل المريض'],
    ['VIEW_PROFILE', 'Opened the file', 'فتح الملف'],
    ['UPDATE_PATIENT', 'Changed the details', 'تعديل البيانات'],
    ['PATIENT_ID_ADDED', 'Added the ID', 'إضافة إثبات الشخصية'],
    ['VIEW_VISIT_HISTORY', 'Opened the visits', 'فتح الزيارات'],
    ['CREATE_VISIT', 'Recorded a visit', 'تسجيل زيارة'],
    ['AMEND_VISIT', 'Corrected a visit', 'تصحيح زيارة'],
    ['VOID_VISIT', 'Withdrew a visit', 'سحب زيارة'],
    ['DISPUTE_LIST_VIEWED', "Opened the patient's report", 'فتح بلاغ المريض'],
    ['CLINIC_ANSWERED_DISPUTE', "Answered the patient's report", 'الرد على بلاغ المريض'],
    ['VIEW_ALLERGIES', 'Opened the allergies', 'فتح الحساسية'],
    ['UPDATE_ALLERGIES', 'Changed the allergies', 'تعديل الحساسية'],
    ['VIEW_SHARED_RECORD', "Opened the patient's record from other clinics", 'فتح ملف المريض من عياداته التانية'],
    ['PATIENT_FILES_LINKED', 'Linked the file to another file', 'ربط الملف بملف تاني'],
    ['PATIENT_FILES_UNLINKED', 'Undid the link to another file', 'فك ربط الملف من ملف تاني'],
    ['LINK_PATIENT_ACCOUNT', 'Gave the patient portal access', 'تفعيل دخول المريض للبوابة'],
    ['UNLINK_PATIENT_ACCOUNT', "Removed the patient's portal access", 'إلغاء دخول المريض للبوابة'],
    ['SEARCH_RESULT_SHOWN', 'The patient came up in a search or a list', 'المريض ظهر في بحث أو قايمة'],
    ['PORTAL_VIEW_HISTORY', 'Opened their list of visits', 'فتح قايمة زياراته'],
    ['PORTAL_EXPORT_HISTORY', 'Downloaded their visits', 'تنزيل زياراته'],
    ['PORTAL_VIEW_VISIT', 'Opened a visit', 'فتح زيارة'],
    ['PORTAL_VIEW_ALLERGIES', 'Opened their allergies', 'فتح الحساسية بتاعته'],
    ['PATIENT_REVIEW_CONFIRMED', 'Confirmed a visit', 'تأكيد زيارة'],
    ['PATIENT_REVIEW_DISPUTED', 'Reported a visit', 'التبليغ عن زيارة'],
  ];
  const everyAction = () => answer(12, ACTIONS.map(([action]) => line({ action })));

  it.each<[Locale, number]>([
    ['en', 1],
    ['ar', 2],
  ])('names each action in %s', async (locale, column) => {
    open('/staff/access?file=12&show=all', { [FILE_12_ALL]: everyAction }, locale);
    const shown = await lines();
    ACTIONS.forEach((action, i) => expect(within(shown[i]).getByText(action[column])).toBeInTheDocument());
  });

  it('shows when, who, which jobs and what', async () => {
    const items = [line({ actor_name: 'Dr Hany', actor_staff_types: 'DOCTOR,ADMIN', at: '2026-12-22T23:30:00Z' })];
    const { view } = open('/staff/access?file=12', { [FILE_12]: () => answer(12, items) });
    let [shown] = await lines();
    expect(within(shown).getByText('23 December 2026 at 01:30')).toHaveAttribute('dateTime', '2026-12-22T23:30:00Z');
    expect(within(shown).getByText('Dr Hany').tagName).toBe('BDI');
    expect(shown).toHaveTextContent('Dr Hany · Doctor, Admin');
    expect(shown).toHaveAccessibleName('23 December 2026 at 01:30 Dr Hany · Doctor, Admin Opened the file');
    view.unmount();
    vi.restoreAllMocks();

    open('/staff/access?file=12', { [FILE_12]: () => answer(12, items) }, 'ar');
    [shown] = await lines();
    expect(shown).toHaveTextContent('Dr Hany · طبيب، مسؤول');
  });

  it('says it was the patient, and names nobody without a name', async () => {
    const items = [
      line({ actor_type: 'PATIENT', action: 'PORTAL_VIEW_VISIT', actor_name: undefined, actor_staff_types: undefined }),
      line({ actor_name: undefined }),
    ];
    open('/staff/access?file=12&show=all', { [FILE_12_ALL]: () => answer(12, items) });
    const [patient, nameless] = await lines();
    expect(within(patient).getByText('The patient, in the portal')).toBeInTheDocument();
    expect(nameless).toHaveTextContent('A staff member · Receptionist');
  });

  it('still shows with an action or a job this page does not know', async () => {
    const items = [line({ action: 'SOMETHING_NEW', actor_staff_types: 'LAB_TECH' })];
    open('/staff/access?file=12', { [FILE_12]: () => answer(12, items) });
    const [shown] = await lines();
    expect(shown).toHaveTextContent('23 December 2026 at 01:12Mona Adel');
    expect(shown).not.toHaveTextContent(/SOMETHING_NEW|LAB_TECH/);
  });
});

describe('the list', () => {
  it('Everything asks for the rest, and keeps the number and the day', async () => {
    const all = log('file_no=12&day=2026-12-23&everything=true');
    const { view, fetchMock } = open('/staff/access?file=12&day=2026-12-23', {
      [ON_DAY]: () => answer(12, [line()]),
      [all]: () => answer(12, [line(), line({ action: 'SEARCH_RESULT_SHOWN' })]),
    });
    await lines();
    await userEvent.click(screen.getByRole('tab', { name: 'Everything' }));
    await waitFor(async () => expect(await lines()).toHaveLength(2));
    expect(asked(fetchMock)).toEqual([ON_DAY, all]);
    expect(new URLSearchParams(view.search()).toString()).toBe('file=12&day=2026-12-23&show=all');
  });

  it('keeps what was typed but not sent when the tab changes', async () => {
    open('/staff/access?file=12', { [FILE_12]: () => answer(12, [line()]), [FILE_12_ALL]: () => answer(12, [line()]) });
    await lines();
    await userEvent.clear(await fileBox());
    await userEvent.type(await fileBox(), '15');
    await userEvent.type(screen.getByLabelText('That day and earlier (optional)'), '2026-12-23');
    await userEvent.click(screen.getByRole('tab', { name: 'Everything' }));
    await lines();
    expect(await fileBox()).toHaveValue('15');
    expect(screen.getByLabelText('That day and earlier (optional)')).toHaveValue('2026-12-23');
  });

  it('leads from a file to its linked file and back, with the day and the tab', async () => {
    const all = (n: number) => log(`file_no=${n}&day=2026-12-23&everything=true`);
    const { view } = open('/staff/access?file=12&day=2026-12-23&show=all', {
      [all(12)]: () => answer(12, [line()], { linked_files: [30] }),
      [all(30)]: () => answer(30, [line()], { linked_to: 12 }),
    });
    expect(
      await screen.findByText('Emergency file 30 is linked to this file. The patient sees both together.'),
    ).toBeInTheDocument();
    await userEvent.click(screen.getByRole('link', { name: 'Show file 30' }));
    expect(
      await screen.findByText('This file is linked to file 12. The patient sees both together.'),
    ).toBeInTheDocument();
    expect(screen.getByRole('heading', { name: 'File 30' }).parentElement).toHaveFocus();
    expect(new URLSearchParams(view.search()).toString()).toBe('file=30&day=2026-12-23&show=all');
    expect(screen.getByRole('link', { name: 'Show file 12' })).toBeInTheDocument();
  });

  it('tells no such file, an empty log and an empty day apart', async () => {
    const { view } = open('/staff/access?file=77', {
      [log('file_no=77&everything=false')]: notFound,
      [FILE_12]: () => answer(12, []),
      [ON_DAY]: () => answer(12, []),
    });
    expect(await screen.findByText('No file with this number at this clinic.')).toBeInTheDocument();
    expect(screen.queryByRole('heading', { name: 'File 77' })).not.toBeInTheDocument();
    await view.go('/staff/access?file=12');
    expect(await screen.findByText('Nothing to show for this file.')).toBeInTheDocument();
    await view.go('/staff/access?file=12&day=2026-12-23');
    expect(await screen.findByText('Nothing on that day or before it.')).toBeInTheDocument();
  });

  it('is told to a screen reader without the lines themselves', async () => {
    const { view } = open('/staff/access?file=77', {
      [log('file_no=77&everything=false')]: notFound,
      [FILE_12]: () => answer(12, [line()]),
    });
    expect((await screen.findByText('No file with this number at this clinic.')).closest('[aria-live]')).not.toBeNull();
    await view.go('/staff/access?file=12');
    expect((await screen.findByRole('heading', { name: 'File 12' })).closest('[aria-live]')).not.toBeNull();
    expect((await lines())[0].closest('[aria-live]')).toBeNull();
  });

  it('says when it could not load, and tries again', async () => {
    let reads = 0;
    open('/staff/access?file=12', {
      [FILE_12]: () => (++reads === 1 ? json(500, { code: 'INTERNAL_ERROR' }) : answer(12, [line()])),
    });
    const alert = await screen.findByRole('alert');
    expect(screen.queryByText('Nothing to show for this file.')).not.toBeInTheDocument();
    await userEvent.click(within(alert).getByRole('button', { name: 'Try again' }));
    expect(await lines()).toHaveLength(1);
    expect(screen.getByRole('heading', { name: 'File 12' }).parentElement).toHaveFocus();
  });

  const MORE = log('file_no=12&everything=false&cursor=c%2B1');
  const first = () => answer(12, [line(), line({ actor_name: 'Second' })], { next_cursor: 'c+1' });

  it('Show earlier adds the next page and moves to its first line, asking once', async () => {
    const { fetchMock } = open('/staff/access?file=12', {
      [FILE_12]: first,
      [MORE]: () => answer(12, [line({ actor_name: 'Third' })]),
    });
    await userEvent.dblClick(await screen.findByRole('button', { name: 'Show earlier' }));
    await waitFor(async () => expect(await lines()).toHaveLength(3));
    expect((await lines())[2]).toHaveFocus();
    expect(requestsTo(fetchMock, MORE)).toHaveLength(1);
    expect(screen.queryByRole('button', { name: 'Show earlier' })).not.toBeInTheDocument();
  });

  it('Show earlier leaves someone who went on typing where they are', async () => {
    let arrive: (r: Response) => void = () => {};
    open('/staff/access?file=12', {
      [FILE_12]: first,
      [MORE]: () => new Promise<Response>((resolve) => (arrive = resolve)),
    });
    await userEvent.click(await screen.findByRole('button', { name: 'Show earlier' }));
    await userEvent.clear(await fileBox());
    await userEvent.type(await fileBox(), '1');
    arrive(answer(12, [line()]));
    await waitFor(async () => expect(await lines()).toHaveLength(3));
    await userEvent.keyboard('5');
    expect(await fileBox()).toHaveValue('15');
  });

  it('a failed Show earlier keeps the lines and the focus', async () => {
    let reads = 0;
    open('/staff/access?file=12', {
      [FILE_12]: first,
      [MORE]: () => (++reads === 1 ? json(500, { code: 'INTERNAL_ERROR' }) : answer(12, [line()])),
    });
    await userEvent.click(await screen.findByRole('button', { name: 'Show earlier' }));
    expect(await screen.findByRole('alert')).toBeInTheDocument();
    expect(await lines()).toHaveLength(2);
    const again = screen.getByRole('button', { name: 'Try again' });
    expect(again).toHaveFocus();
    await userEvent.click(again);
    await waitFor(async () => expect(await lines()).toHaveLength(3));
    expect(screen.queryByRole('alert')).not.toBeInTheDocument();
  });
});

it('reads right in Arabic', async () => {
  open('/staff/access?file=12&day=2026-12-23', { [ON_DAY]: () => answer(12, [], { linked_files: [30] }) }, 'ar');
  expect(await screen.findByText('مفيش حاجة في اليوم ده أو قبله.')).toBeInTheDocument();
  for (const text of [
    'سجل الفتح',
    'مين فتح الملف',
    'مين من الموظفين فتح ملف مريض أو غيّر فيه في العيادة دي. الأحدث الأول.',
    'رقم الملف',
    'اليوم ده وقبله (اختياري)',
    'اعرض',
    'فتح أو تعديل',
    'الكل',
    'ملف 12',
    'ملف الطوارئ 30 مربوط بالملف ده. المريض بيشوف الاتنين مع بعض.',
    'اعرض ملف 30',
    'السطور دي محدش يقدر يغيّرها أو يمسحها. السبب مش بيتسجل، وفتح الصفحة دي مش بيتسجل.',
  ]) {
    expect(screen.getByText(text)).toBeInTheDocument();
  }
});

describe("a patient's file", () => {
  it('links an administrator to its log', async () => {
    open('/staff/patients/41', {}, 'en', ['ADMIN', 'DOCTOR']);
    expect(await screen.findByRole('link', { name: 'Who opened this file' })).toHaveAttribute(
      'href',
      '/staff/access?file=12',
    );
  });

  it('has no such link for anyone else', async () => {
    open('/staff/patients/41', {}, 'en', ['DOCTOR']);
    expect(await screen.findByText(/logged under your name/)).toBeInTheDocument();
    expect(screen.queryByRole('link', { name: 'Who opened this file' })).not.toBeInTheDocument();
  });
});
