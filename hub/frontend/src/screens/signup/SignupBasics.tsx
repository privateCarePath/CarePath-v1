import { useRef, useState, type FormEvent, type ReactNode } from 'react';
import { Link, useNavigate } from 'react-router-dom';
import { api, ApiError, type SignupStartRequest } from '../../api';
import {
  Alert,
  AuthFrame,
  BackLink,
  BRAND,
  Field,
  PasswordField,
  PrimaryButton,
  SecondaryButton,
  StepBar,
  Title,
} from '../../components/auth';
import { useTurnstile } from '../../components/Turnstile';
import { T, useI18n } from '../../i18n/I18n';
import {
  checkEmail,
  checkMobile,
  checkNationalId,
  checkPassword,
  normalizeDigitsField,
  normalizeEmail,
  normalizePhone,
  toWesternDigits,
  type SignupFieldCode,
} from '../../lib/normalize';
import { useFlow } from '../../state/flow';

type FieldName = 'national_id' | 'phone' | 'email' | 'password';
type Errors = Partial<Record<FieldName, SignupFieldCode>>;
const ORDER: FieldName[] = ['national_id', 'phone', 'email', 'password'];

function validate(values: Record<FieldName, string>): Errors {
  const errors: Errors = {};
  const nid = checkNationalId(values.national_id);
  if (nid) errors.national_id = nid;
  const phone = checkMobile(values.phone);
  if (phone) errors.phone = phone;
  const email = checkEmail(values.email);
  if (email) errors.email = email;
  const pw = checkPassword(values.password);
  if (pw) errors.password = pw;
  return errors;
}

/** S1a default · S1b validation · S1c review · S1d submitting. No live existence lookup, ever. */
export function SignupBasics() {
  const { t, locale } = useI18n();
  const { flow, update } = useFlow();
  const navigate = useNavigate();
  const draft = flow.signupDraft;
  const [values, setValues] = useState<Record<FieldName, string>>({
    national_id: draft?.national_id ?? '',
    phone: draft?.phone ?? '',
    email: draft?.email ?? '',
    password: draft?.password ?? '',
  });
  const [touched, setTouched] = useState<Partial<Record<FieldName, boolean>>>({});
  const [submitted, setSubmitted] = useState(false);
  const [serverErrors, setServerErrors] = useState<Errors>({});
  const [reviewing, setReviewing] = useState(false);
  const [busy, setBusy] = useState(false);
  const [networkError, setNetworkError] = useState(false);
  const turnstile = useTurnstile('signup');
  const refs = {
    national_id: useRef<HTMLInputElement>(null),
    phone: useRef<HTMLInputElement>(null),
    email: useRef<HTMLInputElement>(null),
    password: useRef<HTMLInputElement>(null),
  };

  const clientErrors = validate(values);
  const shown: Errors = {};
  for (const f of ORDER) {
    const code = serverErrors[f] ?? clientErrors[f];
    if (code && (submitted || touched[f])) shown[f] = code;
  }
  const shownCount = Object.keys(shown).length;

  const set = (f: FieldName) => (e: React.ChangeEvent<HTMLInputElement>) => {
    setValues((v) => ({ ...v, [f]: e.target.value }));
    setServerErrors((s) => ({ ...s, [f]: undefined }));
  };
  const blur = (f: FieldName) => () => setTouched((t) => ({ ...t, [f]: true }));

  function errorText(f: FieldName): ReactNode {
    const code = shown[f];
    if (!code) return undefined;
    if (code === 'NID_LENGTH') {
      const typed = normalizeDigitsField(values.national_id).replace(/\D/g, '').length;
      return <T k={typed > 14 ? 'signup.err.NID_LENGTH_LONG' : 'signup.err.NID_LENGTH'} vars={{ typed }} />;
    }
    if (code === 'PHONE_NOT_MOBILE') return <T k="signup.err.PHONE_NOT_MOBILE" vars={{ prefix: '01' }} />;
    if (code === 'EMAIL_FORMAT') return <T k="signup.err.EMAIL_FORMAT" vars={{ at: '@', example: 'gmail.com' }} />;
    return t(`signup.err.${code}`);
  }

  const request: SignupStartRequest = {
    national_id: normalizeDigitsField(values.national_id),
    phone: normalizePhone(values.phone),
    ...(normalizeEmail(values.email) ? { email: normalizeEmail(values.email) } : {}),
    password: values.password,
  };

  function next(e: FormEvent) {
    e.preventDefault();
    setSubmitted(true);
    const first = ORDER.find((f) => clientErrors[f]);
    if (first) {
      refs[first].current?.focus();
      return;
    }
    update({ signupDraft: values });
    setReviewing(true);
  }

  async function send() {
    if (busy || !turnstile.ready) return;
    setBusy(true);
    setNetworkError(false);
    try {
      const res = await api.signupStart(request, turnstile.token);
      update({
        signupDraft: values,
        signupRequest: request,
        signupId: res.signup_id,
        resendAfter: { seconds: res.otp.resend_after, at: Date.now() },
      });
      navigate('/signup/verify');
    } catch (err) {
      if (err instanceof ApiError && err.code === 'validation') {
        const next: Errors = {};
        for (const fe of err.fieldErrors) if (ORDER.includes(fe.field as FieldName)) next[fe.field as FieldName] = fe.code;
        setServerErrors(next);
        setSubmitted(true);
        setReviewing(false);
      } else {
        setNetworkError(true);
      }
    } finally {
      turnstile.reset();
      setBusy(false);
    }
  }

  if (reviewing) {
    const typedPhone = toWesternDigits(values.phone).trim();
    return (
      <AuthFrame busy={busy}>
        <StepBar
          step={1}
          back={
            <button type="button" className="auth-linkbtn auth-linkbtn--lg" onClick={() => setReviewing(false)} disabled={busy}>
              <span aria-hidden="true">{locale === 'ar' ? '→' : '←'}</span> {t('signup.edit')}
            </button>
          }
        />
        <Title k="signup.review.title" />
        {networkError ? (
          <Alert>{t('auth.error.network')}</Alert>
        ) : turnstile.failed ? (
          <Alert>{t('auth.error.turnstile')}</Alert>
        ) : null}
        {busy ? (
          <div className="auth-skel" aria-hidden="true" />
        ) : (
          <>
            <p className="auth-p auth-p--sm">{t('signup.review.body')}</p>
            <dl className="auth-dl">
              <div>
                <dt>{t('signup.basics.nidLabel')}</dt>
                <dd>
                  <bdi dir="ltr" className="auth-dl__value">{request.national_id}</bdi>
                </dd>
              </div>
              <div>
                <dt>{t('signup.basics.phoneLabel')}</dt>
                <dd>
                  <bdi dir="ltr" className="auth-dl__value">{request.phone}</bdi>
                  {typedPhone !== request.phone && (
                    <span className="auth-dl__typed">
                      <T k="signup.review.typedAs" vars={{ value: typedPhone }} />
                    </span>
                  )}
                </dd>
              </div>
              {request.email && (
                <div>
                  <dt>{t('signup.basics.emailLabel')}</dt>
                  <dd>
                    <bdi dir="ltr" className="auth-dl__value auth-dl__value--email">{request.email}</bdi>
                  </dd>
                </div>
              )}
            </dl>
            <p className="auth-p auth-p--sm">{t('signup.review.smsNote')}</p>
          </>
        )}
        <div className="auth-form auth-end">
          {turnstile.widget}
          <PrimaryButton type="button" busy={busy} disabled={!turnstile.ready} onClick={send}>
            {busy ? t('signup.review.sending') : t('signup.review.confirm')}
          </PrimaryButton>
          {!busy && <SecondaryButton onClick={() => setReviewing(false)}>{t('signup.review.edit')}</SecondaryButton>}
        </div>
      </AuthFrame>
    );
  }

  const summaryKey =
    shownCount === 1 ? 'signup.basics.errSummary.one' : shownCount === 2 ? 'signup.basics.errSummary.two' : 'signup.basics.errSummary.few';

  return (
    <AuthFrame>
      <StepBar step={1} back={<BackLink to="/login" />} />
      <Title k="signup.basics.title" />
      {submitted && shownCount > 0 ? (
        <Alert small>
          <T k={summaryKey} vars={{ count: shownCount }} />
        </Alert>
      ) : (
        <p className="auth-p auth-p--sm">
          <T k="signup.basics.claimNote" vars={{ brand: BRAND }} />
        </p>
      )}
      <form onSubmit={next} noValidate className="auth-form">
        <Field
          label={t('signup.basics.nidLabel')}
          help={shown.national_id ? undefined : t('signup.basics.nidHelp')}
          error={errorText('national_id')}
          inputClassName="auth-input--digits"
          input={{
            ref: refs.national_id,
            name: 'national_id',
            value: values.national_id,
            onChange: set('national_id'),
            onBlur: blur('national_id'),
            dir: 'ltr',
            inputMode: 'numeric',
            autoComplete: 'off',
          }}
        />
        <Field
          label={t('signup.basics.phoneLabel')}
          error={errorText('phone')}
          inputClassName="auth-input--digits"
          input={{
            ref: refs.phone,
            name: 'phone',
            type: 'tel',
            value: values.phone,
            onChange: set('phone'),
            onBlur: blur('phone'),
            dir: 'ltr',
            inputMode: 'tel',
            autoComplete: 'tel',
            placeholder: '01012345678',
          }}
        />
        <Field
          label={
            <>
              {t('signup.basics.emailLabel')} <span className="auth-field__optional">{t('signup.basics.optional')}</span>
            </>
          }
          error={errorText('email')}
          input={{
            ref: refs.email,
            name: 'email',
            type: 'email',
            value: values.email,
            onChange: set('email'),
            onBlur: blur('email'),
            dir: 'ltr',
            inputMode: 'email',
            autoComplete: 'email',
            autoCapitalize: 'off',
          }}
        />
        <PasswordField
          label={t('signup.basics.passwordLabel')}
          help={shown.password || (submitted && shownCount > 0) ? undefined : t('signup.basics.passwordHelp')}
          error={errorText('password')}
          ok={submitted && shownCount > 0 && !shown.password ? t('signup.basics.ok') : undefined}
          input={{
            ref: refs.password,
            name: 'password',
            value: values.password,
            onChange: set('password'),
            onBlur: blur('password'),
            autoComplete: 'new-password',
          }}
        />
        <PrimaryButton>{t('signup.basics.next')}</PrimaryButton>
      </form>
      <div className="auth-p--xs">
        {t('signup.basics.haveAccount')} <Link to="/login">{t('signup.basics.signIn')}</Link>
      </div>
    </AuthFrame>
  );
}
