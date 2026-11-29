import { screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { api, ApiError } from '../api';
import { renderAt } from '../test-utils';

afterEach(() => vi.restoreAllMocks());

const field = (name: RegExp | string) => screen.getByLabelText(name);

describe('Login (L1)', () => {
  it('L1c: one uniform message, both fields invalid, identifier kept, password cleared and focused', async () => {
    vi.spyOn(api, 'login').mockRejectedValue(new ApiError(401, 'invalid_credentials'));
    const user = userEvent.setup();
    renderAt('/login');

    await user.type(field('بيانات الدخول'), 'CP-4K7T2MW');
    await user.type(field('كلمة المرور'), 'wrong-pass');
    await user.click(screen.getByRole('button', { name: 'دخول' }));

    expect(await screen.findByRole('alert')).toHaveTextContent('بيانات الدخول أو كلمة المرور غير صحيحة');
    expect(field('بيانات الدخول')).toHaveAttribute('aria-invalid', 'true');
    expect(field('بيانات الدخول')).toHaveValue('CP-4K7T2MW');
    expect(field('كلمة المرور')).toHaveAttribute('aria-invalid', 'true');
    expect(field('كلمة المرور')).toHaveValue('');
    expect(field('كلمة المرور')).toHaveFocus();
    expect(screen.queryByText(/محاولات باقية|attempts/)).not.toBeInTheDocument();
  });

  it('L1b: Arabic digits are previewed and sent normalized', async () => {
    const login = vi.spyOn(api, 'login').mockResolvedValue({ pre_auth_token: 'p', next: 'done' });
    const user = userEvent.setup();
    const { path } = renderAt('/login');

    await user.type(field('بيانات الدخول'), '٠١٠١٢٣٤٥٦٧٨');
    expect(screen.getByText('01012345678')).toBeInTheDocument();
    await user.type(field('كلمة المرور'), 'demo1234');
    await user.click(screen.getByRole('button', { name: 'دخول' }));

    expect(login).toHaveBeenCalledWith('01012345678', 'demo1234', undefined); // Turnstile off: no token
    await waitFor(() => expect(path()).toBe('/app'));
  });

  it('L1d: a 429 shows the countdown, disables sign-in and links to L4', async () => {
    vi.spyOn(api, 'login').mockRejectedValue(new ApiError(429, 'locked', 872));
    const user = userEvent.setup();
    renderAt('/login');

    await user.type(field('بيانات الدخول'), 'm.hassan');
    await user.type(field('كلمة المرور'), 'x');
    await user.click(screen.getByRole('button', { name: 'دخول' }));

    expect(await screen.findByRole('timer')).toHaveTextContent('14:32');
    expect(screen.getByRole('button', { name: 'دخول' })).toBeDisabled();
    expect(screen.getByRole('link', { name: 'مش قادر تدخل؟ إزاي نساعدك' })).toHaveAttribute('href', '/login/locked');
  });

  it('a network failure is never shown as invalid credentials', async () => {
    vi.spyOn(api, 'login').mockRejectedValue(new ApiError(0, 'network'));
    const user = userEvent.setup();
    renderAt('/login');

    await user.type(field('بيانات الدخول'), 'm.hassan');
    await user.type(field('كلمة المرور'), 'demo1234');
    await user.click(screen.getByRole('button', { name: 'دخول' }));

    expect(await screen.findByRole('alert')).toHaveTextContent('معرفناش نوصل للسيرفر');
    expect(field('كلمة المرور')).not.toHaveAttribute('aria-invalid');
  });

  it('switches to English and back', async () => {
    const user = userEvent.setup();
    renderAt('/login');
    await user.click(screen.getByRole('button', { name: 'English' }));
    expect(screen.getByRole('heading', { name: 'Sign in' })).toBeInTheDocument();
    expect(document.documentElement).toHaveAttribute('dir', 'ltr');
    await user.click(screen.getByRole('button', { name: 'عربي' }));
    expect(document.documentElement).toHaveAttribute('dir', 'rtl');
  });
});

describe('Facility picker (L2)', () => {
  it('L2a: preselects the last-used facility and enters it', async () => {
    vi.spyOn(api, 'facilities').mockResolvedValue([
      { facility_id: 'a', name: 'عيادة النور', type: 'clinic', role: 'admin', last_used_at: '2026-11-01T00:00:00Z' },
      { facility_id: 'b', name: 'مستشفى النيل', type: 'hospital', role: 'doctor', last_used_at: '2026-11-27T00:00:00Z' },
    ]);
    const select = vi.spyOn(api, 'selectFacility').mockResolvedValue({ next: 'done' });
    const user = userEvent.setup();
    const { path } = renderAt('/login/facility', { flow: { preAuthToken: 'pre' } });

    expect(await screen.findByRole('radio', { name: /مستشفى النيل/ })).toBeChecked();
    expect(screen.getByText('آخر مرة')).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'دخول مستشفى النيل' }));

    expect(select).toHaveBeenCalledWith('pre', 'b');
    await waitFor(() => expect(path()).toBe('/app'));
  });

  it('L2c: load failure offers retry and sign-out', async () => {
    vi.spyOn(api, 'facilities').mockRejectedValue(new ApiError(503, 'server'));
    renderAt('/login/facility', { flow: { preAuthToken: 'pre' } });
    expect(await screen.findByRole('alert')).toHaveTextContent('معرفناش نحمّل أماكن الشغل');
    expect(screen.getByRole('button', { name: 'حاول تاني' })).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'خروج' })).toBeInTheDocument();
  });

  it('without a pre-auth token it returns to sign-in', async () => {
    const { path } = renderAt('/login/facility');
    await waitFor(() => expect(path()).toBe('/login'));
  });
});

describe('Recovery (R1–R3)', () => {
  it('runs request → wrong code → right code → new password → done', async () => {
    const request = vi.spyOn(api, 'recoveryRequest').mockResolvedValue({ reset_id: 'r1', resend_after: 60 });
    vi.spyOn(api, 'recoveryVerify').mockImplementation(async (_id, code) => {
      if (code !== '123456') throw new ApiError(401, 'code_invalid');
      return { reset_token: 't1' };
    });
    const complete = vi.spyOn(api, 'recoveryComplete').mockResolvedValue({ sessions_revoked: true });
    const user = userEvent.setup();
    const { path } = renderAt('/recover');

    await user.type(field('الموبايل أو الإيميل أو الكود'), '٠١٠ ١٢٣٤ ٥٦٧٨');
    await user.click(screen.getByRole('button', { name: 'ابعت الرمز' }));
    expect(request).toHaveBeenCalledWith('01012345678', undefined);

    // No masked destination is ever shown.
    expect(await screen.findByText(/لو البيانات دي مسجّلة عندنا/)).toBeInTheDocument();
    expect(screen.queryByText(/•/)).not.toBeInTheDocument();

    await user.type(field('الرمز'), '٤٨٣٩١٠'); // auto-submits at 6 digits
    expect(await screen.findByRole('alert')).toHaveTextContent('الرمز ده مش صح أو انتهى');
    expect(field('الرمز')).toHaveAttribute('aria-invalid', 'true');

    await user.clear(field('الرمز'));
    await user.type(field('الرمز'), '123456');
    await waitFor(() => expect(path()).toBe('/recover/password'));

    await user.type(field('كلمة المرور الجديدة'), 'newpass123');
    await user.type(field('اكتبها تاني'), 'different1');
    await user.click(screen.getByRole('button', { name: 'احفظ كلمة المرور' }));
    expect(screen.getByText('الكلمتين مش زي بعض.')).toBeInTheDocument();
    expect(complete).not.toHaveBeenCalled();

    await user.clear(field('اكتبها تاني'));
    await user.type(field('اكتبها تاني'), 'newpass123');
    await user.click(screen.getByRole('button', { name: 'احفظ كلمة المرور' }));
    expect(complete).toHaveBeenCalledWith('t1', 'newpass123');
    expect(await screen.findByText('خرّجناك من كل الأجهزة التانية')).toBeInTheDocument();
  });

  it('R2c: a 429 locks the code screen with a countdown', async () => {
    vi.spyOn(api, 'recoveryVerify').mockRejectedValue(new ApiError(429, 'locked', 872));
    const user = userEvent.setup();
    renderAt('/recover/code', { flow: { resetId: 'r1' } });
    await user.type(field('الرمز'), '111111');
    expect(await screen.findByRole('heading', { name: 'استنى شوية' })).toBeInTheDocument();
    expect(screen.getByText('14:32')).toBeInTheDocument();
  });
});

describe('Signup (S1)', () => {
  it('S1b: validates on submit, summarises the count and focuses the first invalid field', async () => {
    const start = vi.spyOn(api, 'signupStart');
    const user = userEvent.setup();
    renderAt('/signup');

    await user.type(field('الرقم القومي'), '2980315012345');
    await user.type(field('رقم الموبايل'), '0221234567');
    await user.type(field(/الإيميل/), 'mona.h@gmail');
    await user.type(field('كلمة مرور جديدة'), 'goodpass1');
    await user.click(screen.getByRole('button', { name: 'التالي' }));

    expect(screen.getByRole('alert')).toHaveTextContent('في 3 خانات محتاجة تتصلّح.');
    expect(screen.getByText(/الرقم ناقص: كتبت/)).toHaveTextContent('13');
    expect(field('الرقم القومي')).toHaveFocus();
    expect(field('رقم الموبايل')).toHaveAttribute('aria-invalid', 'true');
    expect(screen.getByText('تمام ✓')).toBeInTheDocument();
    expect(start).not.toHaveBeenCalled();
  });

  it('S1c → S1d: review shows normalized values, then sends them', async () => {
    const start = vi
      .spyOn(api, 'signupStart')
      .mockResolvedValue({ signup_id: 's1', otp: { expires_in: 600, resend_after: 60 } });
    const user = userEvent.setup();
    const { path } = renderAt('/signup');

    await user.type(field('الرقم القومي'), '٢٩٨٠٣١٥٠١٢٣٤٥٦');
    await user.type(field('رقم الموبايل'), '010 1234 5678');
    await user.type(field('كلمة مرور جديدة'), 'goodpass1');
    await user.click(screen.getByRole('button', { name: 'التالي' }));

    expect(screen.getByRole('heading', { name: 'راجع بياناتك' })).toBeInTheDocument();
    expect(screen.getByText('29803150123456')).toBeInTheDocument();
    expect(screen.getByText('01012345678')).toBeInTheDocument();
    expect(screen.getByText(/كتبته:/)).toHaveTextContent('010 1234 5678');

    await user.click(screen.getByRole('button', { name: 'صح، ابعت الرمز' }));
    expect(start).toHaveBeenCalledWith({ national_id: '29803150123456', phone: '01012345678', password: 'goodpass1' }, undefined);
    await waitFor(() => expect(path()).toBe('/signup/verify'));
    // S1e never shows phone digits, masked or otherwise.
    expect(screen.queryByText(/5678|•/)).not.toBeInTheDocument();
  });
});

describe('Flow hand-offs (spent tokens are cleared by the next screen, not before navigating)', () => {
  it('S1e: a correct code moves on to consent instead of bouncing back to S1', async () => {
    vi.spyOn(api, 'signupVerify').mockResolvedValue({ signup_token: 'tok' });
    vi.spyOn(api, 'platformConsent').mockResolvedValue({ version: 'v1', locale: 'ar', summary_items: [], full_text_ref: null });
    const user = userEvent.setup();
    const { path } = renderAt('/signup/verify', { flow: { signupId: 's1' } });
    await user.type(field('الرمز'), '123456');
    await waitFor(() => expect(path()).toBe('/signup/consent'));
    expect(await screen.findByRole('button', { name: 'أوافق' })).toBeInTheDocument();
  });

  it('S6: "go to your account" lands on sign-in with the flow cleared', async () => {
    const user = userEvent.setup();
    const { path } = renderAt('/signup/pending', { flow: { userCode: 'CP-4K7T2MW', signupToken: 'tok' } });
    await user.click(screen.getByRole('button', { name: 'ادخل حسابك' }));
    await waitFor(() => expect(path()).toBe('/login'));
    expect(screen.getByRole('heading', { name: 'تسجيل الدخول' })).toBeInTheDocument();
  });
});

describe('Signup (S2–S6)', () => {
  it('records consent, shows the user code, requires the saved confirmation, then S6', async () => {
    vi.spyOn(api, 'platformConsent').mockResolvedValue({
      version: 'platform-consent v—',
      locale: 'ar',
      summary_items: [],
      full_text_ref: null,
    });
    const record = vi.spyOn(api, 'recordConsent').mockResolvedValue({
      consent_record_id: 'c1',
      receipt_ref: 'CN-20261018-7Q4R',
      recorded_at: '2026-10-18T14:07:00Z',
    });
    vi.spyOn(api, 'signupComplete').mockResolvedValue({ user_code: 'CP-4K7T2MW', account_state: 'pending_verification' });
    const ack = vi.spyOn(api, 'ackUserCode').mockResolvedValue();
    const user = userEvent.setup();
    const { path } = renderAt('/signup/consent', { flow: { signupToken: 'tok' } });

    await user.click(await screen.findByRole('button', { name: 'أوافق' }));
    expect(record).toHaveBeenCalledWith(expect.objectContaining({ signup_token: 'tok', decision: 'accept', locale: 'ar' }));
    expect(await screen.findByText('CN-20261018-7Q4R')).toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: 'التالي' }));
    await waitFor(() => expect(path()).toBe('/signup/code'));
    expect(screen.getByText('CP-4K7T2MW')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'التالي' })).toBeDisabled();

    await user.click(screen.getByRole('checkbox', { name: /كتبت الكود/ }));
    await user.click(screen.getByRole('button', { name: 'التالي' }));
    expect(ack).toHaveBeenCalledWith('tok');
    expect(await screen.findByRole('heading', { name: 'حسابك اتعمل. باقي خطوة واحدة.' })).toBeInTheDocument();
  });

  it('S2c: declining is recorded too, and offers re-reading', async () => {
    vi.spyOn(api, 'platformConsent').mockResolvedValue({ version: 'v1', locale: 'ar', summary_items: [], full_text_ref: null });
    const record = vi
      .spyOn(api, 'recordConsent')
      .mockResolvedValue({ consent_record_id: 'c2', receipt_ref: 'x', recorded_at: '2026-10-18T14:07:00Z' });
    const user = userEvent.setup();
    renderAt('/signup/consent', { flow: { signupToken: 'tok' } });

    await user.click(await screen.findByRole('button', { name: 'مش موافق' }));
    expect(record).toHaveBeenCalledWith(expect.objectContaining({ decision: 'decline' }));
    expect(await screen.findByRole('heading', { name: 'اخترت إنك مش موافق' })).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'ارجع واقرا تاني' }));
    expect(screen.getByRole('button', { name: 'أوافق' })).toBeInTheDocument();
  });
});
