import { fireEvent, screen, waitFor, within } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { platformApi } from '../../api/platform';
import { backend, json, requestsTo, type Handler } from '../../test-backend';
import { renderAt } from '../../test-utils';

vi.mock('qrcode', () => ({ default: { toCanvas: vi.fn(async () => undefined) }, toCanvas: vi.fn(async () => undefined) }));

const LIST = '/api/v1/platform/facilities';

function clinic(id: number, name: string, status: string, firstAdmin: string | null = 'INVITED') {
  return {
    id,
    name,
    type: 'CLINIC',
    address: 'Giza',
    phone: '0101234567',
    license_number: `MOH-${id}`,
    verification_status: status,
    verified_at: null,
    verified_by: null,
    rejection_reason: null,
    created_at: '2026-12-01T10:00:00Z',
    first_admin_status: firstAdmin,
  };
}

const CLINICS = [
  clinic(1, 'Nile Family Clinic', 'PENDING', 'INVITED'),
  clinic(2, 'Delta Eye Center', 'PENDING', 'INVITE_EXPIRED'),
  clinic(3, 'Cairo Kids Clinic', 'VERIFIED', 'JOINED'),
  clinic(4, 'Old Town Clinic', 'SUSPENDED', 'JOINED'),
];

function detail(status = 'PENDING', adminStatus = 'INVITED', history: unknown[] = []) {
  return {
    facility: clinic(1, 'Nile Family Clinic', status, adminStatus),
    first_admin: {
      full_name: 'Dr. Mona Adel',
      email: 'mona@nile.test',
      status: adminStatus,
      invite_expires_at: adminStatus === 'INVITED' ? '2026-12-20T10:00:00Z' : null,
    },
    history,
  };
}

/** Signs the platform client in, as a session that already exists before the screen mounts. */
async function signedIn() {
  const spy = vi.spyOn(globalThis, 'fetch').mockResolvedValueOnce(json(200, { token: 'p-token', expires_in: 900 }));
  await platformApi.login('ops@carepath.test', 'pw', undefined);
  spy.mockRestore();
}

beforeEach(() => {
  platformApi.signOut();
  localStorage.clear();
});
afterEach(() => vi.restoreAllMocks());

const REFRESH = '/api/v1/platform/auth/refresh';
const LOGOUT = '/api/v1/platform/auth/logout';

describe('platform session across a reload', () => {
  it('platform: a reload with a live cookie opens the clinics list, not the sign-in', async () => {
    const fetchMock = backend({
      [REFRESH]: () => json(200, { token: 'p-token-2', expires_in: 900, email: 'ops@carepath.test' }),
      [LIST]: () => json(200, CLINICS),
    });
    const view = renderAt('/platform', { locale: 'en' });

    expect(await screen.findByRole('heading', { name: 'Clinic applications' })).toBeInTheDocument();
    expect(screen.queryByRole('heading', { name: 'Platform sign-in' })).not.toBeInTheDocument();
    expect(view.path()).toBe('/platform');
    expect(screen.getByText('ops@carepath.test')).toBeInTheDocument();
    expect(requestsTo(fetchMock, REFRESH)).toHaveLength(1);
  });

  it('platform: a reload with no cookie opens the sign-in', async () => {
    backend({ [REFRESH]: () => json(401, { code: 'INVALID_REFRESH_TOKEN' }) });
    const view = renderAt('/platform', { locale: 'en' });

    expect(await screen.findByRole('heading', { name: 'Platform sign-in' })).toBeInTheDocument();
    expect(view.path()).toBe('/platform/login');
  });

  it('platform: a 401 mid-session refreshes once and retries the call', async () => {
    await signedIn();
    let listCalls = 0;
    const fetchMock = backend({
      [LIST]: () => (++listCalls === 1 ? json(401, { code: 'UNAUTHORIZED' }) : json(200, CLINICS)),
      [REFRESH]: () => json(200, { token: 'p-token-2', expires_in: 900, email: 'ops@carepath.test' }),
    });
    renderAt('/platform', { locale: 'en' });

    expect(await screen.findByText('Nile Family Clinic')).toBeInTheDocument();
    expect(requestsTo(fetchMock, REFRESH)).toHaveLength(1);
    expect(requestsTo(fetchMock, LIST)).toHaveLength(2);
  });

  it('platform: a 401 that refresh cannot fix signs out', async () => {
    await signedIn();
    backend({
      [LIST]: () => json(401, { code: 'UNAUTHORIZED' }),
      [REFRESH]: () => json(401, { code: 'INVALID_REFRESH_TOKEN' }),
    });
    const view = renderAt('/platform', { locale: 'en' });

    expect(await screen.findByRole('heading', { name: 'Platform sign-in' })).toBeInTheDocument();
    expect(view.path()).toBe('/platform/login');
  });

  it('platform: concurrent restores share one refresh', async () => {
    const fetchMock = backend({
      [REFRESH]: () => json(200, { token: 'p-token-2', expires_in: 900, email: 'ops@carepath.test' }),
    });
    const [a, b] = await Promise.all([platformApi.refresh(), platformApi.refresh()]);

    expect(a).toEqual({ email: 'ops@carepath.test' });
    expect(b).toEqual({ email: 'ops@carepath.test' });
    expect(requestsTo(fetchMock, REFRESH)).toHaveLength(1);
  });

  it('platform: sign out calls logout and opens the sign-in', async () => {
    await signedIn();
    const fetchMock = backend({
      [LIST]: () => json(200, CLINICS),
      [LOGOUT]: () => json(200, { status: 'ok' }),
    });
    const view = renderAt('/platform', { locale: 'en' });
    await screen.findByText('Nile Family Clinic');

    fireEvent.click(screen.getByRole('button', { name: 'Sign out' }));

    expect(await screen.findByRole('heading', { name: 'Platform sign-in' })).toBeInTheDocument();
    expect(view.path()).toBe('/platform/login');
    expect(requestsTo(fetchMock, LOGOUT)).toHaveLength(1);
    expect(platformApi.hasSession()).toBe(false);
  });

  it.each([
    ['en', "For your security, you're signed out after 30 minutes without activity, or 8 hours after signing in."],
    ['ar', 'لحمايتك، هنطلّعك من الحساب بعد ٣٠ دقيقة من غير استخدام، أو بعد ٨ ساعات من الدخول.'],
  ] as const)('platform: the sign-in note states the session limits (%s)', async (locale, note) => {
    backend({ [REFRESH]: () => json(401, { code: 'INVALID_REFRESH_TOKEN' }) });
    renderAt('/platform/login', { locale });

    expect(await screen.findByText(note)).toBeInTheDocument();
  });
});

describe('platform sign-in', () => {

  it('signs in and lists pending clinics with counts per tab', async () => {
    const fetchMock = backend({
      '/api/v1/platform/auth/login': () => json(200, { token: 'p-token', expires_in: 900 }),
      [REFRESH]: () => json(401, { code: 'INVALID_REFRESH_TOKEN' }),
      [LIST]: () => json(200, CLINICS),
    });
    const view = renderAt('/platform/login', { locale: 'en' });

    fireEvent.change(await screen.findByLabelText('Email'), { target: { value: 'ops@carepath.test' } });
    fireEvent.change(screen.getByLabelText('Password'), { target: { value: 'secret-pw' } });
    fireEvent.click(screen.getByRole('button', { name: 'Sign in' }));

    expect(await screen.findByRole('heading', { name: 'Clinic applications' })).toBeInTheDocument();
    expect(view.path()).toBe('/platform');
    await screen.findByText('Nile Family Clinic');
    expect(screen.getByRole('tab', { name: /Pending/ })).toHaveTextContent('2');
    expect(screen.getByRole('tab', { name: /Verified/ })).toHaveTextContent('1');
    expect(screen.getByRole('tab', { name: /Rejected/ })).toHaveTextContent('0');
    expect(screen.getByRole('tab', { name: /Suspended/ })).toHaveTextContent('1');
    expect(screen.getByText('Delta Eye Center')).toBeInTheDocument();
    expect(screen.queryByText('Cairo Kids Clinic')).not.toBeInTheDocument();
    expect(requestsTo(fetchMock, LIST)).toHaveLength(1);

    fireEvent.click(screen.getByRole('tab', { name: /Verified/ }));
    expect(screen.getByText('Cairo Kids Clinic')).toBeInTheDocument();
    expect(requestsTo(fetchMock, LIST)).toHaveLength(1);
  });

  it('says so when the password is wrong', async () => {
    backend({
      '/api/v1/platform/auth/login': () => json(401, { code: 'INVALID_CREDENTIALS' }),
      [REFRESH]: () => json(401, { code: 'INVALID_REFRESH_TOKEN' }),
    });
    renderAt('/platform/login', { locale: 'en' });

    fireEvent.change(await screen.findByLabelText('Email'), { target: { value: 'ops@carepath.test' } });
    fireEvent.change(screen.getByLabelText('Password'), { target: { value: 'nope' } });
    fireEvent.click(screen.getByRole('button', { name: 'Sign in' }));

    expect(await screen.findByRole('alert')).toHaveTextContent('The email or password is incorrect');
  });
});

describe('platform clinics', () => {
  it("shows the first admin's status in the list", async () => {
    await signedIn();
    backend({ [LIST]: () => json(200, CLINICS) });
    renderAt('/platform', { locale: 'en' });

    const row = (await screen.findByText('Nile Family Clinic')).closest('tr')!;
    expect(within(row).getByText('Invite sent')).toBeInTheDocument();
    const other = screen.getByText('Delta Eye Center').closest('tr')!;
    expect(within(other).getByText('Invite expired')).toBeInTheDocument();
  });

  it('shows a retry line when the list fails, and retries', async () => {
    await signedIn();
    let calls = 0;
    backend({ [LIST]: () => (++calls === 1 ? json(500, { code: 'INTERNAL' }) : json(200, CLINICS)) });
    renderAt('/platform', { locale: 'en' });

    fireEvent.click(await screen.findByRole('button', { name: 'Try again' }));

    expect(await screen.findByText('Nile Family Clinic')).toBeInTheDocument();
  });

  it('a 401 on the list signs the operator out', async () => {
    await signedIn();
    backend({ [LIST]: () => json(401, { code: 'UNAUTHORIZED' }) });
    const view = renderAt('/platform', { locale: 'en' });

    expect(await screen.findByRole('heading', { name: 'Platform sign-in' })).toBeInTheDocument();
    expect(view.path()).toBe('/platform/login');
    expect(platformApi.hasSession()).toBe(false);
  });
});

describe('add clinic', () => {
  async function openAdd(handlers: Record<string, Handler> = {}) {
    await signedIn();
    const fetchMock = backend({ [LIST]: () => json(200, CLINICS), ...handlers });
    renderAt('/platform', { locale: 'en' });
    fireEvent.click(await screen.findByRole('button', { name: 'Add clinic' }));
    const dialog = await screen.findByRole('dialog', { name: 'Add a clinic' });
    return { fetchMock, dialog: within(dialog) };
  }

  function fillValid(d: ReturnType<typeof within>) {
    fireEvent.change(d.getByLabelText('Clinic name'), { target: { value: 'Nile Family Clinic' } });
    fireEvent.change(d.getByLabelText('Full name'), { target: { value: 'Dr. Mona Adel' } });
    fireEvent.change(d.getByLabelText('Email'), { target: { value: 'mona@nile.test' } });
    fireEvent.change(d.getByLabelText('Clinic phone'), { target: { value: '0101234567' } });
    fireEvent.change(d.getByLabelText('Ministry of Health licence number'), { target: { value: 'MOH-GZ-0' } });
  }

  it('add clinic: licence and phone are required', async () => {
    const { fetchMock, dialog } = await openAdd();
    fireEvent.change(dialog.getByLabelText('Clinic name'), { target: { value: 'Nile Family Clinic' } });
    fireEvent.change(dialog.getByLabelText('Full name'), { target: { value: 'Dr. Mona Adel' } });
    fireEvent.change(dialog.getByLabelText('Email'), { target: { value: 'mona@nile.test' } });
    fireEvent.change(dialog.getByLabelText('Ministry of Health licence number'), { target: { value: '   ' } });
    fireEvent.click(dialog.getByRole('button', { name: 'Add clinic and create invite' }));

    await waitFor(() => expect(dialog.getByLabelText('Clinic phone')).toHaveAccessibleDescription(/Required\./));
    expect(dialog.getByLabelText('Ministry of Health licence number')).toHaveAccessibleDescription('Required.');
    expect(fetchMock.mock.calls.filter(([, init]) => (init as RequestInit).method === 'POST')).toHaveLength(0);
  });

  it('add clinic: a taken licence names the clinic that holds it and links to it', async () => {
    const { fetchMock, dialog } = await openAdd();
    fetchMock.mockImplementation(async (_input, init = {}) =>
      (init as RequestInit).method === 'POST'
        ? json(409, { code: 'FACILITY_LICENSE_EXISTS', existing: { id: 7, name: 'Al Noor Clinic', status: 'VERIFIED' } })
        : json(200, CLINICS),
    );
    fillValid(dialog);
    fireEvent.click(dialog.getByRole('button', { name: 'Add clinic and create invite' }));

    const licence = dialog.getByLabelText('Ministry of Health licence number');
    await waitFor(() => expect(licence).toHaveAccessibleDescription(/Al Noor Clinic/));
    expect(licence).toHaveAccessibleDescription(/Verified/);
    expect(dialog.getByRole('link', { name: 'Open its review' })).toHaveAttribute('href', '/platform/clinics/7');
  });

  it('add clinic: validates phone and requires specialty when also a doctor', async () => {
    const { fetchMock, dialog } = await openAdd();
    fillValid(dialog);
    fireEvent.change(dialog.getByLabelText('Clinic phone'), { target: { value: '12345' } });
    fireEvent.click(dialog.getByLabelText('Also works as a doctor here'));
    fireEvent.click(dialog.getByRole('button', { name: 'Add clinic and create invite' }));

    expect(await dialog.findByText(/starts with 0/)).toBeInTheDocument();
    expect(dialog.getByText('Enter the specialty.')).toBeInTheDocument();
    expect(requestsTo(fetchMock, LIST)).toHaveLength(1); // the list load only
    expect(fetchMock.mock.calls.filter(([, init]) => (init as RequestInit).method === 'POST')).toHaveLength(0);
  });

  it('accepts Arabic-Indic digits in the clinic phone', async () => {
    const { fetchMock, dialog } = await openAdd({});
    fetchMock.mockImplementation(async (_input, init = {}) => {
      if ((init as RequestInit).method === 'POST') {
        return json(201, { facility_id: 9, verification_status: 'PENDING', invite_url: 'https://app.test/invite#token=t9', expires_at: '2026-12-20T10:00:00Z' });
      }
      return json(200, CLINICS);
    });
    fillValid(dialog);
    fireEvent.change(dialog.getByLabelText('Clinic phone'), { target: { value: '٠١٠ ١٢٣٤ ٥٦٧٨' } });
    fireEvent.click(dialog.getByRole('button', { name: 'Add clinic and create invite' }));

    await screen.findByRole('heading', { name: 'The invite link is ready' });
    const post = fetchMock.mock.calls.find(([, init]) => (init as RequestInit).method === 'POST')!;
    expect(JSON.parse((post[1] as RequestInit).body as string).phone).toBe('01012345678');
  });

  it('add clinic: shows the invite link once and says the admin can use it now, before verification', async () => {
    let posted: Record<string, unknown> | undefined;
    const { fetchMock } = await openAdd();
    fetchMock.mockImplementation(async (_input, init = {}) => {
      if ((init as RequestInit).method === 'POST') {
        posted = JSON.parse((init as RequestInit).body as string);
        return json(201, { facility_id: 9, verification_status: 'PENDING', invite_url: 'https://app.test/invite#token=t9', expires_at: '2026-12-20T10:00:00Z' });
      }
      return json(200, CLINICS);
    });
    const d = within(screen.getByRole('dialog'));
    fillValid(d);
    fireEvent.click(d.getByLabelText('Also works as a doctor here'));
    fireEvent.change(d.getByLabelText('Specialty'), { target: { value: 'Pediatrics' } });
    fireEvent.change(d.getByLabelText('Ministry of Health licence number'), { target: { value: 'MOH-GZ-1' } });
    fireEvent.click(d.getByRole('button', { name: 'Add clinic and create invite' }));

    expect(await screen.findByDisplayValue('https://app.test/invite#token=t9')).toBeInTheDocument();
    // Review #7 finding F2: since #44 the owner signs in to a pending clinic and sets up the team.
    expect(screen.getByText(/can use the link now/)).toBeInTheDocument();
    expect(screen.queryByText(/only after you verify/)).not.toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Open the review' })).toHaveAttribute('href', '/platform/clinics/9');
    expect(posted).toMatchObject({
      name: 'Nile Family Clinic',
      license_number: 'MOH-GZ-1',
      first_admin: { full_name: 'Dr. Mona Adel', email: 'mona@nile.test', also_doctor: true, specialty: 'Pediatrics' },
    });

    fireEvent.click(screen.getByRole('button', { name: 'Done' }));
    await waitFor(() => expect(screen.queryByDisplayValue('https://app.test/invite#token=t9')).not.toBeInTheDocument());
    expect(JSON.stringify({ ...localStorage, ...sessionStorage })).not.toContain('t9');
    expect(requestsTo(fetchMock, LIST).length).toBeGreaterThanOrEqual(2); // the list reloads
  });

  it('shows the server refusal for a taken email on the email field', async () => {
    const { fetchMock, dialog } = await openAdd();
    fetchMock.mockImplementation(async (_input, init = {}) =>
      (init as RequestInit).method === 'POST' ? json(409, { code: 'EMAIL_TAKEN' }) : json(200, CLINICS),
    );
    fillValid(dialog);
    fireEvent.click(dialog.getByRole('button', { name: 'Add clinic and create invite' }));

    expect(await dialog.findByText('This email already has a CarePath account.')).toBeInTheDocument();
  });
});

describe('clinic review', () => {
  async function openReview(body: unknown, handlers: Record<string, Handler> = {}) {
    await signedIn();
    const fetchMock = backend({ '/api/v1/platform/facilities/1': () => json(200, body), ...handlers });
    renderAt('/platform/clinics/1', { locale: 'en' });
    await screen.findByRole('heading', { name: 'Nile Family Clinic' });
    return fetchMock;
  }

  it('review: Verify sends the three checks, once all three are ticked', async () => {
    let sent: unknown;
    const fetchMock = await openReview(detail(), {
      '/api/v1/platform/facilities/1/verify': (body) => {
        sent = body;
        return json(200, clinic(1, 'Nile Family Clinic', 'VERIFIED'));
      },
    });
    const verify = screen.getByRole('button', { name: 'Verify clinic' });
    expect(verify).toBeDisabled();

    fireEvent.click(screen.getByLabelText('Licence number checked with the Ministry'));
    fireEvent.click(screen.getByLabelText('Spoke to the owner on the clinic phone'));
    expect(verify).toBeDisabled();
    fireEvent.click(screen.getByLabelText('Address confirmed'));
    expect(verify).toBeEnabled();

    fireEvent.click(verify);
    await waitFor(() => expect(requestsTo(fetchMock, '/api/v1/platform/facilities/1/verify')).toHaveLength(1));
    expect(sent).toEqual({ checks: ['LICENCE', 'PHONE', 'ADDRESS'] });
  });

  function tickAll() {
    fireEvent.click(screen.getByLabelText('Licence number checked with the Ministry'));
    fireEvent.click(screen.getByLabelText('Spoke to the owner on the clinic phone'));
    fireEvent.click(screen.getByLabelText('Address confirmed'));
  }

  it('review: a clinic with no licence or phone cannot be verified, and says why', async () => {
    const body = detail();
    await openReview({ ...body, facility: { ...body.facility, license_number: null } });
    tickAll();

    expect(screen.getByRole('button', { name: 'Verify clinic' })).toBeDisabled();
    expect(screen.getByText(/has no licence number or no clinic phone/)).toBeInTheDocument();
  });

  it('review: a refused verify reloads the clinic and says why', async () => {
    let loads = 0;
    await openReview(detail(), {
      '/api/v1/platform/facilities/1': () => {
        loads += 1;
        return json(200, detail());
      },
      '/api/v1/platform/facilities/1/verify': () => json(400, { code: 'VERIFICATION_CHECKS_REQUIRED' }),
    });
    tickAll();
    fireEvent.click(screen.getByRole('button', { name: 'Verify clinic' }));

    expect(await screen.findByText('Confirm the licence, the clinic phone and the address before verifying.')).toBeInTheDocument();
    await waitFor(() => expect(loads).toBe(2));
  });

  it('review: the history shows the recorded checks', async () => {
    await openReview(
      detail('VERIFIED', 'JOINED', [{ action: 'VERIFY', at: '2026-12-05T10:00:00Z', reason: 'checks:LICENCE,PHONE,ADDRESS' }]),
    );

    const item = within(screen.getByRole('list', { name: 'Decision history' })).getByRole('listitem');
    expect(item).toHaveTextContent('Licence number checked with the Ministry');
    expect(item).toHaveTextContent('Spoke to the owner on the clinic phone');
    expect(item).toHaveTextContent('Address confirmed');
    expect(item).not.toHaveTextContent('checks:');
  });

  it('review: reject needs a reason and offers presets', async () => {
    let reason: unknown;
    await openReview(detail(), {
      '/api/v1/platform/facilities/1/reject': (body) => {
        reason = body?.reason;
        return json(200, clinic(1, 'Nile Family Clinic', 'REJECTED'));
      },
    });
    fireEvent.click(screen.getByRole('button', { name: 'Reject application' }));
    const d = within(await screen.findByRole('dialog', { name: 'Reject this application?' }));
    const confirm = d.getByRole('button', { name: 'Reject application' });
    expect(confirm).toBeDisabled();

    fireEvent.click(d.getByLabelText('Other reason'));
    expect(confirm).toBeDisabled();
    fireEvent.change(d.getByLabelText('Reason'), { target: { value: '   ' } });
    expect(confirm).toBeDisabled();

    fireEvent.click(d.getByLabelText('Licence number could not be confirmed'));
    expect(confirm).toBeEnabled();
    fireEvent.click(confirm);

    await waitFor(() => expect(reason).toBe('Licence number could not be confirmed'));
  });

  it('disables the action while the request is in flight', async () => {
    let release: (r: Response) => void = () => undefined;
    const fetchMock = await openReview(detail('VERIFIED', 'JOINED'), {
      '/api/v1/platform/facilities/1/suspend': () => new Promise<Response>((r) => (release = r)),
    });
    fireEvent.click(screen.getByRole('button', { name: 'Suspend clinic' }));
    const d = within(await screen.findByRole('dialog', { name: 'Suspend this clinic?' }));
    const confirm = d.getByRole('button', { name: 'Suspend clinic' });

    fireEvent.click(confirm);
    fireEvent.click(confirm);

    expect(confirm).toBeDisabled();
    expect(requestsTo(fetchMock, '/api/v1/platform/facilities/1/suspend')).toHaveLength(1);
    release(json(200, clinic(1, 'Nile Family Clinic', 'SUSPENDED')));
  });

  it("review: re-send invite is offered only while the admin hasn't joined", async () => {
    const fetchMock = await openReview(detail('PENDING', 'INVITE_EXPIRED'), {
      '/api/v1/platform/facilities/1/first-admin/invite': () =>
        json(201, { invite_url: 'https://app.test/invite#token=new1', expires_at: '2026-12-21T10:00:00Z' }),
    });
    expect(screen.getByText('Invite expired')).toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: 'Send a new invite link' }));

    expect(await screen.findByDisplayValue('https://app.test/invite#token=new1')).toBeInTheDocument();
    expect(requestsTo(fetchMock, '/api/v1/platform/facilities/1/first-admin/invite')).toHaveLength(1);
  });

  it('review: no re-send once the admin has joined', async () => {
    await openReview(detail('VERIFIED', 'JOINED'));

    expect(screen.queryByRole('button', { name: 'Send a new invite link' })).not.toBeInTheDocument();
    expect(screen.getByText('Joined')).toBeInTheDocument();
  });

  it('shows the decision history', async () => {
    await openReview(
      detail('SUSPENDED', 'JOINED', [
        { action: 'SUSPEND', at: '2026-12-10T10:00:00Z', reason: 'Licence expired' },
        { action: 'VERIFY', at: '2026-12-05T10:00:00Z', reason: null },
        { action: 'ONBOARD', at: '2026-12-01T10:00:00Z', reason: null },
      ]),
    );

    const history = within(screen.getByRole('list', { name: 'Decision history' }));
    const items = history.getAllByRole('listitem');
    expect(items).toHaveLength(3);
    expect(items[0]).toHaveTextContent('Suspended');
    expect(items[0]).toHaveTextContent('Licence expired');
    expect(items[0]).toHaveTextContent('10 December 2026');
    expect(items[2]).toHaveTextContent('Added');
    expect(screen.getByRole('button', { name: 'Reinstate clinic' })).toBeInTheDocument();
  });

  it('a state change by someone else reloads the page and says so', async () => {
    let loads = 0;
    await openReview(detail(), {
      '/api/v1/platform/facilities/1': () => {
        loads += 1;
        return json(200, loads === 1 ? detail() : detail('VERIFIED', 'INVITED'));
      },
      '/api/v1/platform/facilities/1/reject': () => json(409, { code: 'FACILITY_STATE_CHANGED' }),
    });
    fireEvent.click(screen.getByRole('button', { name: 'Reject application' }));
    const d = within(await screen.findByRole('dialog'));
    fireEvent.click(d.getByLabelText('Duplicate of an existing clinic'));
    fireEvent.click(d.getByRole('button', { name: 'Reject application' }));

    expect(await screen.findByText(/changed this clinic/)).toBeInTheDocument();
  });
});
