import { useEffect, useRef, useState, type FormEvent } from 'react';
import { Link, useNavigate } from 'react-router-dom';
import { StaffApiError, type FacilitySearchResult } from '../../api/staff';
import { Alert, AuthFrame, BRAND, BrandBar, Field, PasswordField, PrimaryButton, Title } from '../../components/auth';
import { useTurnstile } from '../../components/Turnstile';
import { T, useI18n } from '../../i18n/I18n';
import { formatCountdown } from '../../lib/normalize';
import { useCountdown } from '../../lib/useCountdown';
import { usePasswordReset } from '../../lib/usePasswordReset';
import { recallLastClinic, useStaffSession } from '../../state/staffSession';
import { ClinicPicker } from './ClinicPicker';

/*
 * Staff sign-in against the A2 backend (roadmap A9; legacy auth/Login.tsx and
 * onboarding/FacilityLogin.tsx). Facility first: a staff account is a role at a named clinic,
 * POST /auth/login requires facility_id, and the token that comes back is scoped to that one
 * facility. That is why the facility search is public. Track B (B1) replaces this with one
 * identifier field and the facility chosen after the password.
 */

type Failure = 'invalid' | 'notVerified' | 'challenge' | 'validation' | 'network' | 'server' | null;

/** Used when a 429 arrives without Retry-After. */
const DEFAULT_PAUSE_SECONDS = 60;

export function StaffLogin() {
  const { t } = useI18n();
  const navigate = useNavigate();
  const { signIn } = useStaffSession();
  const turnstile = useTurnstile('staff-login');
  const passwordReset = usePasswordReset();

  // Opens with the last clinic used on this device, if any (disadvantage #6).
  const [facility, setFacility] = useState<FacilitySearchResult | null>(recallLastClinic);

  const [email, setEmail] = useState('');
  const [password, setPassword] = useState('');
  const [busy, setBusy] = useState(false);
  const [failure, setFailure] = useState<Failure>(null);
  const [pause, setPause] = useState<{ seconds: number; at: number } | undefined>(undefined);
  const pauseLeft = useCountdown(pause);
  const paused = pauseLeft > 0;
  const passwordRef = useRef<HTMLInputElement>(null);

  useEffect(() => {
    if (failure === 'invalid') passwordRef.current?.focus();
  }, [failure]);

  async function submit(e: FormEvent) {
    e.preventDefault();
    if (busy || paused || !facility || !turnstile.ready || !email.trim() || !password) return;
    setBusy(true);
    setFailure(null);
    try {
      await signIn(email.trim(), password, facility, turnstile.token);
      navigate('/staff', { replace: true });
    } catch (err) {
      const code = err instanceof StaffApiError ? err.code : 'NETWORK';
      if (code === 'INVALID_CREDENTIALS') {
        setPassword('');
        setFailure('invalid');
      } else if (code === 'ACCOUNT_LOCKED' || code === 'RATE_LIMITED') {
        const seconds = err instanceof StaffApiError && err.retryAfter ? err.retryAfter : DEFAULT_PAUSE_SECONDS;
        setPause({ seconds, at: Date.now() });
        setPassword('');
      } else if (code === 'FACILITY_NOT_VERIFIED') {
        setFailure('notVerified');
      } else if (code === 'CHALLENGE_FAILED' || code === 'CHALLENGE_UNAVAILABLE') {
        setFailure('challenge');
      } else if (code === 'VALIDATION_ERROR') {
        setFailure('validation');
      } else if (code === 'NETWORK') {
        setFailure('network');
      } else {
        setFailure('server');
      }
    } finally {
      turnstile.reset(); // single-use: the next attempt needs a fresh token
      setBusy(false);
    }
  }

  function pick(next: FacilitySearchResult | null) {
    setFacility(next);
    if (!next) setFailure(null);
  }

  const invalid = failure === 'invalid';

  return (
    <AuthFrame variant="login" busy={busy}>
      <BrandBar />
      <Title k="staff.login.title" login />
      <p className="auth-p">{t('staff.login.intro')}</p>
      <form onSubmit={submit} noValidate className="auth-form">
        {paused ? (
          <Alert>
            <span>{t('auth.error.lockedTitle')}</span>
            <span role="timer" aria-live="off">
              <T k="auth.error.locked" vars={{ time: formatCountdown(pauseLeft) }} />
            </span>
          </Alert>
        ) : invalid ? (
          <Alert id="staff-login-error">{t('staff.error.invalidCredentials')}</Alert>
        ) : failure === 'notVerified' ? (
          <Alert>{t('staff.error.facilityNotVerified', { brand: BRAND })}</Alert>
        ) : failure === 'challenge' || turnstile.failed ? (
          <Alert>{t('auth.error.turnstile')}</Alert>
        ) : failure === 'validation' ? (
          <Alert>{t('staff.error.validation')}</Alert>
        ) : failure === 'network' ? (
          <Alert>{t('auth.error.network')}</Alert>
        ) : failure === 'server' ? (
          <Alert>{t('staff.error.generic')}</Alert>
        ) : null}

        <ClinicPicker facility={facility} onChange={pick} disabled={busy} />

        <Field
          label={t('staff.login.emailLabel')}
          invalid={invalid}
          input={{
            name: 'email',
            type: 'email',
            value: email,
            onChange: (e) => setEmail(e.target.value),
            autoComplete: 'username',
            dir: 'ltr',
            autoCapitalize: 'off',
            spellCheck: false,
            readOnly: busy,
            'aria-describedby': invalid ? 'staff-login-error' : undefined,
          }}
        />

        <PasswordField
          label={t('auth.login.passwordLabel')}
          invalid={invalid}
          input={{
            ref: passwordRef,
            name: 'password',
            value: password,
            onChange: (e) => setPassword(e.target.value),
            autoComplete: 'current-password',
            readOnly: busy,
            'aria-describedby': invalid ? 'staff-login-error' : undefined,
          }}
        />

        {turnstile.widget}

        <PrimaryButton busy={busy} disabled={paused || !facility || !turnstile.ready}>
          {busy ? t('auth.login.submitting') : t('auth.login.submit')}
        </PrimaryButton>

        {busy ? (
          <div className="auth-note">{t('auth.login.slowNetwork')}</div>
        ) : (
          <p className="auth-note">{t('auth.login.lockNotice')}</p>
        )}
        <p className="auth-note">
          {passwordReset ? (
            // In the page's state, never in the address: an email doesn't belong in a log.
            <Link to="/staff/forgot-password" state={{ facility, email: email.trim() }}>
              {t('staff.forgot.title')}
            </Link>
          ) : (
            t('staff.login.forgot')
          )}
        </p>
      </form>
    </AuthFrame>
  );
}
