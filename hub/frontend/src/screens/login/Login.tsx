import { useEffect, useRef, useState, type FormEvent } from 'react';
import { Link, useLocation, useNavigate } from 'react-router-dom';
import { api, ApiError } from '../../api';
import { Alert, AuthFrame, BRAND, BrandBar, Field, PasswordField, PrimaryButton, Title } from '../../components/auth';
import { useTurnstile } from '../../components/Turnstile';
import { T, useI18n } from '../../i18n/I18n';
import { formatCountdown, identifierPreview, normalizeIdentifier } from '../../lib/normalize';
import { useCountdown } from '../../lib/useCountdown';
import { useFlow } from '../../state/flow';

type Failure = 'invalid' | 'network' | 'otp' | null;

/** L1a–L1e: one sign-in for every account type. */
export function Login() {
  const { t } = useI18n();
  const { flow, update, reset } = useFlow();
  const navigate = useNavigate();
  const location = useLocation();
  const [identifier, setIdentifier] = useState('');
  const [password, setPassword] = useState('');
  const [busy, setBusy] = useState(false);
  const [failure, setFailure] = useState<Failure>(null);
  const passwordRef = useRef<HTMLInputElement>(null);
  const turnstile = useTurnstile('login');

  const lockLeft = useCountdown(flow.lock ? { seconds: flow.lock.retryAfter, at: flow.lock.at } : undefined);
  const locked = lockLeft > 0;
  const preview = identifierPreview(identifier);

  useEffect(() => {
    if ((location.state as { signedOut?: boolean } | null)?.signedOut) {
      reset();
      navigate('/login', { replace: true, state: null });
    }
  }, [location.state, reset, navigate]);

  useEffect(() => {
    if (failure === 'invalid') passwordRef.current?.focus();
  }, [failure]);

  async function submit(e: FormEvent) {
    e.preventDefault();
    if (busy || locked || !turnstile.ready || !identifier.trim() || !password) return;
    setBusy(true);
    setFailure(null);
    try {
      const res = await api.login(normalizeIdentifier(identifier), password, turnstile.token);
      update({ preAuthToken: res.pre_auth_token, lock: undefined });
      if (res.next === 'facility') navigate('/login/facility');
      else if (res.next === 'otp') setFailure('otp'); // L3 is BLOCKED on the SMS Sender ID.
      else navigate('/app');
    } catch (err) {
      const code = err instanceof ApiError ? err.code : 'network';
      if (code === 'locked' && err instanceof ApiError) {
        update({ lock: { retryAfter: err.retryAfter ?? 900, at: Date.now() } });
        setPassword('');
      } else if (code === 'invalid_credentials') {
        setPassword('');
        setFailure('invalid');
      } else {
        setFailure('network');
      }
    } finally {
      turnstile.reset(); // single-use: the next attempt needs a fresh token
      setBusy(false);
    }
  }

  const invalid = failure === 'invalid';

  return (
    <AuthFrame variant="login" busy={busy}>
      <BrandBar />
      <Title k="auth.login.title" login />
      <form onSubmit={submit} noValidate className="auth-form">
        {locked ? (
          <Alert>
            <span>{t('auth.error.lockedTitle')}</span>
            <span role="timer" aria-live="off">
              <T k="auth.error.locked" vars={{ time: formatCountdown(lockLeft) }} />
            </span>
          </Alert>
        ) : invalid ? (
          <Alert id="login-error">{t('auth.error.invalidCredentials')}</Alert>
        ) : failure === 'network' ? (
          <Alert>{t('auth.error.network')}</Alert>
        ) : failure === 'otp' ? (
          <Alert>{t('auth.error.otpUnavailable')}</Alert>
        ) : turnstile.failed ? (
          <Alert>{t('auth.error.turnstile')}</Alert>
        ) : null}

        <Field
          label={t('auth.login.identifierLabel')}
          help={
            !preview && !invalid && !locked && !busy ? (
              <T k="auth.login.identifierHelp" vars={{ brand: BRAND, example: 'CP-4K7T2MW' }} />
            ) : undefined
          }
          live={
            preview && !busy ? (
              <div className="auth-preview">
                <T k="auth.login.normalizedPreview" vars={{ value: preview }} />
              </div>
            ) : undefined
          }
          invalid={invalid}
          input={{
            name: 'identifier',
            value: identifier,
            onChange: (e) => setIdentifier(e.target.value),
            placeholder: t('auth.login.identifierPlaceholder'),
            autoComplete: 'username',
            inputMode: 'text',
            dir: 'auto',
            autoCapitalize: 'off',
            spellCheck: false,
            readOnly: busy,
            'aria-describedby': invalid ? 'login-error' : undefined,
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
            'aria-describedby': invalid ? 'login-error' : undefined,
          }}
        />

        {turnstile.widget}

        <PrimaryButton busy={busy} disabled={locked || !turnstile.ready}>
          {busy ? t('auth.login.submitting') : t('auth.login.submit')}
        </PrimaryButton>

        {busy ? (
          <div className="auth-note">{t('auth.login.slowNetwork')}</div>
        ) : (
          <p className="auth-note">{t('auth.login.lockNotice')}</p>
        )}
      </form>

      {!busy && (
        <div className="auth-links auth-end">
          {locked ? (
            <Link to="/login/locked">{t('auth.login.lockedHelp')}</Link>
          ) : (
            <>
              <Link to="/recover">{t('auth.login.forgot')}</Link>
              <div>
                {t('auth.login.newPatientPrompt')} <Link to="/signup">{t('auth.login.newPatientLink')}</Link>
              </div>
            </>
          )}
        </div>
      )}
    </AuthFrame>
  );
}
