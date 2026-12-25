import { fireEvent, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { platformApi } from '../../api/platform';
import type { Locale } from '../../i18n/I18n';
import { backend, json, requestsTo, type Handler } from '../../test-backend';
import { renderAt } from '../../test-utils';

// LIC-9 to 14: the operator's Doctors page: who waits, one doctor, and the decisions.

const DOCTORS = '/api/v1/platform/doctors';
const list = (status: string, cursor?: string) => `${DOCTORS}?status=${status}${cursor ? `&cursor=${cursor}` : ''}`;
const ONE = `${DOCTORS}/5`;
const SEARCH = 'https://www.ems.org.eg/services/inquiry?type=specialties';

const row = (id: number, name: string, more: object = {}) => ({
  id, full_name: name, clinic_id: 3, clinic_name: 'عيادة النيل', specialty: 'Neurology', syndicate: 'DOCTORS', number: `20441${id}`,
  // 22:30 UTC is already the next day in Cairo.
  sent_at: '2026-12-24T22:30:00Z', ...more,
});
const PENDING = {
  id: 5,
  state: 'PENDING',
  full_name: 'Dr Hana Adel',
  email: 'hana@example.com',
  specialty: 'Neurology',
  clinic: { id: 3, name: 'عيادة النيل', phone: '0862345561', status: 'VERIFIED' },
  syndicate: 'DOCTORS',
  number: '204417',
  sent_at: '2026-12-24T22:30:00Z',
  same_number: [] as object[],
  history: [{ action: 'SENT', at: '2026-12-24T22:30:00Z', syndicate: 'DOCTORS', number: '204417' }],
};
const VERIFIED = {
  ...PENDING,
  state: 'VERIFIED',
  decided_at: '2026-12-25T10:00:00Z',
  history: [
    { action: 'DOCTOR_VERIFY', at: '2026-12-25T10:00:00Z', syndicate: 'DOCTORS', number: '204417', reason: 'checks:REGISTER,CARD' },
    ...PENDING.history,
  ],
};
const REASON = 'The card is not theirs';
const REJECTED = {
  ...PENDING,
  state: 'REJECTED',
  reason: REASON,
  history: [{ action: 'DOCTOR_REJECT', at: '2026-12-25T10:00:00Z', syndicate: 'DOCTORS', number: '204417', reason: REASON }, ...PENDING.history],
};

async function open(path: string, handlers: Record<string, Handler> = {}, locale: Locale = 'en') {
  const spy = vi.spyOn(globalThis, 'fetch').mockResolvedValueOnce(json(200, { token: 'p-token', expires_in: 900 }));
  await platformApi.login('ops@carepath.test', 'pw', undefined);
  spy.mockRestore();
  const fetchMock = backend({
    [list('PENDING')]: () => json(200, { items: [row(5, 'Dr Hana Adel'), row(6, 'د. سامي فؤاد', { specialty: undefined })], waiting: 2 }),
    [ONE]: () => json(200, PENDING),
    ...handlers,
  });
  return { fetchMock, view: renderAt(path, { locale }) };
}
const detail = (label: string) => screen.getByText(label, { selector: 'dt' }).nextElementSibling!;
const bodies = (fetchMock: ReturnType<typeof backend>, path: string) => requestsTo(fetchMock, path).map((r) => JSON.parse(r.body as string));
const tick = (name: RegExp) => userEvent.click(screen.getByRole('checkbox', { name }));
const verify = () => screen.getByRole('button', { name: 'Verify doctor' });

beforeEach(() => {
  platformApi.signOut();
  localStorage.clear();
});
afterEach(() => vi.restoreAllMocks());

describe('the list', () => {
  it('opens on who waits, from the top bar, with the number there too', async () => {
    const { view } = await open('/platform', { '/api/v1/platform/facilities': () => json(200, []) });
    const nav = within(await screen.findByRole('navigation'));
    const link = await nav.findByRole('link', { name: 'Doctors, 2 waiting' });
    expect(nav.getByRole('link', { name: 'Clinics' })).toHaveAttribute('aria-current', 'page');
    await userEvent.click(link);

    expect(view.path()).toBe('/platform/doctors');
    expect(await screen.findByRole('heading', { name: 'Doctors' })).toBeInTheDocument();
    expect(within(screen.getByRole('navigation')).getByRole('link', { name: 'Clinics' })).not.toHaveAttribute('aria-current');
    expect(screen.getAllByRole('tab').map((tab) => tab.textContent)).toEqual(['Waiting2', 'Verified', 'Rejected', 'Withdrawn']);
    const cells = within(await screen.findByRole('row', { name: /Hana/ })).getAllByRole('cell').map((c) => c.textContent);
    expect(cells).toEqual(['Dr Hana Adel', 'عيادة النيل', 'Neurology', 'Doctors', '204415', '25 December 2026']);
    expect(screen.getByRole('link', { name: 'Dr Hana Adel' })).toHaveAttribute('href', '/platform/doctors/5');
    expect(screen.getByText('عيادة النيل', { selector: 'tr:first-child bdi' })).toBeInTheDocument();
  });

  it('has the Clinics tab lit on a clinic, and Doctors on a doctor', async () => {
    const { view } = await open('/platform/doctors/5', { '/api/v1/platform/facilities/3': () => json(500, {}) });
    await screen.findByRole('heading', { name: 'Dr Hana Adel' });
    expect(screen.getByRole('link', { name: /^Doctors,/ })).toHaveAttribute('aria-current', 'page');
    await view.go('/platform/clinics/3');
    expect(screen.getByRole('link', { name: 'Clinics' })).toHaveAttribute('aria-current', 'page');
    expect(screen.getByRole('link', { name: /^Doctors/ })).not.toHaveAttribute('aria-current');
  });

  it.each([
    ['PENDING', 'Waiting', 'No doctors are waiting.', 'مستني', 'مفيش أطباء مستنيين.'],
    ['VERIFIED', 'Verified', 'No verified doctors yet.', 'موثّق', 'لسه مفيش أطباء موثّقين.'],
    ['REJECTED', 'Rejected', 'No rejected doctors.', 'مرفوض', 'مفيش أطباء مرفوضين.'],
    ['WITHDRAWN', 'Withdrawn', 'No withdrawn verifications.', 'مسحوب', 'مفيش توثيق مسحوب.'],
  ])('reads %s by its own tab, and says when it is empty', async (status, en, emptyEn, ar, emptyAr) => {
    const empty = Object.fromEntries(['PENDING', 'VERIFIED', 'REJECTED', 'WITHDRAWN'].map((s) => [list(s), () => json(200, { items: [], waiting: 0 })]));
    const { view } = await open('/platform/doctors', empty);
    await userEvent.click(await screen.findByRole('tab', { name: new RegExp(`^${en}`) }));
    expect(await screen.findByText(emptyEn)).toBeInTheDocument();
    expect(view.search()).toBe(status === 'PENDING' ? '' : `?status=${status}`);
    view.unmount();

    await open(`/platform/doctors?status=${status}`, empty, 'ar');
    expect(await screen.findByText(emptyAr)).toBeInTheDocument();
    expect(screen.getByRole('tab', { selected: true })).toHaveTextContent(ar);
    expect(screen.getByRole('heading', { name: 'الأطباء' })).toBeInTheDocument();
  });

  it('"Show more" adds the next page, and can be tried again', async () => {
    let down = true;
    await open('/platform/doctors', {
      [list('PENDING')]: () => json(200, { items: [row(5, 'Dr Hana Adel')], waiting: 2, next_cursor: 'c1' }),
      // The first one moved while the operator read: it shows once.
      [list('PENDING', 'c1')]: () => (down ? json(500, {}) : json(200, { items: [row(5, 'Dr Hana Adel'), row(7, 'Dr Ali Samy')], waiting: 2 })),
    });
    await userEvent.click(await screen.findByRole('button', { name: 'Show more' }));
    const again = await screen.findByRole('button', { name: 'Try again' });
    expect(screen.getByRole('link', { name: 'Dr Hana Adel' })).toBeInTheDocument();
    down = false;
    await userEvent.click(again);
    expect(await screen.findByRole('link', { name: 'Dr Ali Samy' })).toBeInTheDocument();
    expect(screen.getAllByRole('link', { name: 'Dr Hana Adel' })).toHaveLength(1);
    expect(screen.queryByRole('button', { name: 'Show more' })).not.toBeInTheDocument();
  });

  it('drops an answer for the tab before', async () => {
    let release = () => undefined as void;
    await open('/platform/doctors', {
      [list('VERIFIED')]: () => new Promise((resolve) => (release = () => resolve(json(200, { items: [row(8, 'Dr Late')], waiting: 2 })))),
      [list('REJECTED')]: () => json(200, { items: [row(9, 'Dr Rejected')], waiting: 2 }),
    });
    await userEvent.click(await screen.findByRole('tab', { name: 'Verified' }));
    await userEvent.click(screen.getByRole('tab', { name: 'Rejected' }));
    await screen.findByText('Dr Rejected');
    release();
    await new Promise((done) => setTimeout(done, 20));
    expect(screen.queryByText('Dr Late')).not.toBeInTheDocument();
  });

  it('signs out on a 401 that a refresh cannot fix', async () => {
    const { view } = await open('/platform/doctors', {
      [list('PENDING')]: () => json(401, { code: 'UNAUTHORIZED' }),
      '/api/v1/platform/auth/refresh': () => json(401, { code: 'INVALID_REFRESH_TOKEN' }),
      '/api/v1/platform/auth/logout': () => json(200, {}),
    });
    await screen.findByRole('heading', { name: 'Platform sign-in' });
    expect(view.path()).toBe('/platform/login');
  });
});

describe('one doctor', () => {
  it('shows who they are and where to check them', async () => {
    await open('/platform/doctors/5');
    expect(await screen.findByRole('heading', { name: 'Dr Hana Adel' })).toBeInTheDocument();
    expect(screen.getByText('Waiting', { selector: '.tag-status' })).toBeInTheDocument();
    expect(detail('Clinic')).toHaveTextContent('عيادة النيل (Verified), 0862345561');
    expect(within(detail('Clinic') as HTMLElement).getByRole('link', { name: 'عيادة النيل' })).toHaveAttribute('href', '/platform/clinics/3');
    expect(detail('Email').querySelector('bdi[dir="ltr"]')).toHaveTextContent('hana@example.com');
    expect(detail('Specialty')).toHaveTextContent('Neurology');
    expect(detail('Syndicate')).toHaveTextContent('Doctors');
    expect(detail('Registration number').querySelector('bdi[dir="ltr"]')).toHaveTextContent('204417');
    expect(detail('Sent')).toHaveTextContent('25 December 2026');

    const search = screen.getByRole('link', { name: "Open the syndicate's search" });
    expect(search).toHaveAttribute('href', SEARCH);
    expect(search).toHaveAttribute('target', '_blank');
    expect(search).toHaveAttribute('rel', 'noopener noreferrer');
  });

  it.each(['DENTISTS', 'PHYSIOTHERAPISTS'])('has no search to open for %s', async (syndicate) => {
    await open('/platform/doctors/5', { [ONE]: () => json(200, { ...PENDING, syndicate }) });
    await screen.findByRole('heading', { name: 'Dr Hana Adel' });
    expect(screen.queryByRole('link', { name: "Open the syndicate's search" })).not.toBeInTheDocument();
  });

  it('copies the number', async () => {
    const user = userEvent.setup();
    const write = vi.spyOn(navigator.clipboard, 'writeText').mockResolvedValue();
    await open('/platform/doctors/5');
    await user.click(await screen.findByRole('button', { name: 'Copy' }));
    expect(write).toHaveBeenCalledWith('204417');
    expect(await screen.findByText('Copied.')).toHaveAttribute('role', 'status');
    write.mockRejectedValueOnce(new Error('no'));
    await user.click(screen.getByRole('button', { name: 'Copy' }));
    expect(await screen.findByText("We couldn't copy it. Select the number and copy it yourself.")).toBeInTheDocument();
  });

  it('verifies only with both ticks', async () => {
    let state: object = PENDING;
    let waiting = 2;
    const { fetchMock } = await open('/platform/doctors/5', {
      [list('PENDING')]: () => json(200, { items: [], waiting }),
      [ONE]: () => json(200, state),
      [`${ONE}/verify`]: () => {
        state = VERIFIED;
        waiting = 1;
        return json(200, VERIFIED);
      },
    });
    await screen.findByRole('heading', { name: 'Before you verify' });
    expect(screen.getByText('Your ticks are recorded with the verification.')).toBeInTheDocument();
    expect(verify()).toBeDisabled();
    await tick(/^The syndicate lists this name, and the specialty fits$/);
    expect(verify()).toBeDisabled();
    await tick(/^I saw the syndicate card, and the name and number match$/);
    await userEvent.click(verify());

    expect(await screen.findByText('Verified', { selector: '.tag-status' })).toBeInTheDocument();
    expect(bodies(fetchMock, `${ONE}/verify`)).toEqual([{ checks: ['REGISTER', 'CARD'] }]);
    expect(screen.queryByRole('checkbox')).not.toBeInTheDocument();
    expect(await screen.findByRole('link', { name: 'Doctors, 1 waiting' })).toBeInTheDocument();
  });

  it('warns about the same number elsewhere, one line for each login', async () => {
    const same_number = [
      { id: 9, full_name: 'د. هناء عادل', clinic_name: 'Delta Clinic', status: 'VERIFIED' },
      { id: 11, full_name: 'Dr Other', clinic_name: 'Cairo Clinic', status: 'REJECTED' },
    ];
    const { view } = await open('/platform/doctors/5', { [ONE]: () => json(200, { ...PENDING, same_number }) });
    expect(await screen.findByText(/at Delta Clinic|Delta Clinic/, { selector: 'bdi' })).toBeInTheDocument();
    const lines = screen.getAllByText((_, el) => el?.tagName === 'P' && !!el.textContent?.startsWith('The same number'));
    expect(lines.map((l) => l.textContent)).toEqual([
      'The same number was sent by د. هناء عادل at Delta Clinic (Verified).',
      'The same number was sent by Dr Other at Cairo Clinic (Rejected).',
    ]);
    expect(screen.getByRole('link', { name: 'Dr Other' })).toHaveAttribute('href', '/platform/doctors/11');
    view.unmount();
    await open('/platform/doctors/5', { [ONE]: () => json(200, { ...PENDING, same_number: same_number.slice(1) }) }, 'ar');
    await screen.findByRole('link', { name: 'Dr Other' });
    expect(screen.getByRole('link', { name: 'Dr Other' }).closest('p')).toHaveTextContent('نفس الرقم بعته Dr Other في Cairo Clinic (مرفوض).');
  });

  it.each([
    ['Reject', 'reject', PENDING, REJECTED, 'Rejected'],
    ['Withdraw verification', 'withdraw', VERIFIED, { ...REJECTED, state: 'WITHDRAWN' }, 'Withdrawn'],
  ])('%s needs a reason, and says who reads it', async (name, path, from, to, status) => {
    const { fetchMock } = await open('/platform/doctors/5', { [ONE]: () => json(200, from), [`${ONE}/${path}`]: () => json(200, to) });
    await userEvent.click(await screen.findByRole('button', { name }));
    const dialog = within(screen.getByRole('dialog'));
    const confirm = dialog.getByRole('button', { name });
    const box = dialog.getByLabelText('Reason');
    expect(box).toHaveAccessibleDescription('The doctor will read this reason.');
    expect(box).toHaveAttribute('maxlength', '500');
    expect(confirm).toBeDisabled();
    fireEvent.change(box, { target: { value: '   ' } });
    expect(confirm).toBeDisabled();
    fireEvent.change(box, { target: { value: ` ${REASON} ` } });
    await userEvent.click(confirm);

    expect(await screen.findByText(status, { selector: '.tag-status' })).toBeInTheDocument();
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
    expect(bodies(fetchMock, `${ONE}/${path}`)).toEqual([{ reason: REASON }]);
  });

  it('keeps the reason when the answer does not come', async () => {
    await open('/platform/doctors/5', { [`${ONE}/reject`]: () => json(500, { code: 'INTERNAL' }) });
    await userEvent.click(await screen.findByRole('button', { name: 'Reject' }));
    const dialog = within(screen.getByRole('dialog'));
    fireEvent.change(dialog.getByLabelText('Reason'), { target: { value: REASON } });
    await userEvent.click(dialog.getByRole('button', { name: 'Reject' }));
    expect(await dialog.findByRole('alert')).toBeInTheDocument();
    expect(dialog.getByLabelText('Reason')).toHaveValue(REASON);
  });

  // Review Focus 1: the doctor sends another number while the page is open.
  it('says the request changed, loads it again and clears the ticks', async () => {
    let state: object = PENDING;
    const { fetchMock } = await open('/platform/doctors/5', { [ONE]: () => json(200, state), [`${ONE}/verify`]: () => json(409, { code: 'LICENCE_CHANGED' }) });
    await screen.findByRole('heading', { name: 'Dr Hana Adel' });
    await tick(/^The syndicate/);
    await tick(/^I saw/);
    state = { ...PENDING, specialty: 'Changed' };
    await userEvent.click(verify());

    expect(await screen.findByRole('alert')).toHaveTextContent('This request has changed. Load the page again.');
    await waitFor(() => expect(detail('Specialty')).toHaveTextContent('Changed'));
    expect(requestsTo(fetchMock, ONE)).toHaveLength(2);
    for (const box of screen.getAllByRole('checkbox')) expect(box).not.toBeChecked();
    expect(verify()).toBeDisabled();
  });

  it.each([
    ['en', 'Number changed', 'The doctor sent another number after this one. Open it from the Doctors list.'],
    ['ar', 'الرقم اتغيّر', 'الطبيب بعت رقم تاني بعد ده. افتحه من صفحة الأطباء.'],
  ] as const)('a number the doctor replaced takes no decision, in %s', async (locale, tag, line) => {
    await open('/platform/doctors/5', { [ONE]: () => json(200, { ...PENDING, state: 'REPLACED' }) }, locale);
    expect(await screen.findByText(line)).toBeInTheDocument();
    expect(screen.getByText(tag, { selector: '.tag-status' })).toBeInTheDocument();
    expect(screen.queryByRole('checkbox')).not.toBeInTheDocument();
    for (const name of ['Verify doctor', 'Reject', 'Withdraw verification', 'توثيق الطبيب', 'رفض', 'سحب التوثيق']) {
      expect(screen.queryByRole('button', { name })).not.toBeInTheDocument();
    }
  });

  it('tells the history in words, in both languages', async () => {
    const history = [
      { action: 'DOCTOR_WITHDRAW', at: '2026-12-25T10:00:00Z', syndicate: 'DOCTORS', number: '204417', reason: REASON },
      ...VERIFIED.history,
      { action: 'DOCTOR_REJECT', at: '2026-12-20T10:00:00Z', syndicate: 'DENTISTS', number: '9001', reason: 'Not listed' },
      { action: 'SENT', at: '2026-12-19T10:00:00Z', syndicate: 'DENTISTS', number: '9001' },
    ];
    const answer = { [ONE]: () => json(200, { ...VERIFIED, state: 'WITHDRAWN', reason: REASON, history }) };
    const { view } = await open('/platform/doctors/5', answer);
    const items = (name: string) => within(screen.getByRole('list', { name })).getAllByRole('listitem').map((li) => li.textContent);
    await screen.findByRole('heading', { name: 'Dr Hana Adel' });
    expect(items('Decision history')).toEqual([
      `Withdrawn — ${REASON}Doctors 204417 · 25 December 2026`,
      'Verified — The syndicate lists this name, and the specialty fits, I saw the syndicate card, and the name and number matchDoctors 204417 · 25 December 2026',
      'Number sentDoctors 204417 · 25 December 2026',
      'Rejected — Not listedDentists 9001 · 20 December 2026',
      'Number sentDentists 9001 · 19 December 2026',
    ]);
    view.unmount();
    await open('/platform/doctors/5', answer, 'ar');
    await screen.findByRole('heading', { name: 'Dr Hana Adel' });
    const arabic = items('سجل القرارات');
    expect(arabic[1]).toContain('الاسم موجود في النقابة، والتخصص مناسب، شفت كارنيه النقابة، والاسم والرقم مطابقين');
    expect(arabic[2]).toBe('اتبعت رقمنقابة الأطباء 204417 · 25 ديسمبر 2026');
    expect(arabic.join()).not.toMatch(/DOCTOR|SENT|checks|DENTIST/);
  });

  it.each([['/platform/doctors/99'], ['/platform/doctors/abc'], ['/platform/doctors/0']])('says so when %s is no request', async (path) => {
    await open(path, { [`${DOCTORS}/99`]: () => json(404, { code: 'LICENCE_NOT_FOUND' }) });
    expect(await screen.findByRole('heading', { name: 'This request does not exist.' })).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'All doctors' })).toHaveAttribute('href', '/platform/doctors');
  });

  it('offers to try again when it cannot be read', async () => {
    let down = true;
    await open('/platform/doctors/5', { [ONE]: () => (down ? json(500, {}) : json(200, PENDING)) });
    const again = await screen.findByRole('button', { name: 'Try again' });
    down = false;
    await userEvent.click(again);
    expect(await screen.findByRole('heading', { name: 'Dr Hana Adel' })).toBeInTheDocument();
  });

  it('signs out on a 401 that a refresh cannot fix', async () => {
    const { view } = await open('/platform/doctors/5', {
      [`${ONE}/reject`]: () => json(401, { code: 'UNAUTHORIZED' }),
      '/api/v1/platform/auth/refresh': () => json(401, { code: 'INVALID_REFRESH_TOKEN' }),
      '/api/v1/platform/auth/logout': () => json(200, {}),
    });
    await userEvent.click(await screen.findByRole('button', { name: 'Reject' }));
    fireEvent.change(screen.getByLabelText('Reason'), { target: { value: REASON } });
    await userEvent.click(within(screen.getByRole('dialog')).getByRole('button', { name: 'Reject' }));
    await screen.findByRole('heading', { name: 'Platform sign-in' });
    expect(view.path()).toBe('/platform/login');
  });
});
