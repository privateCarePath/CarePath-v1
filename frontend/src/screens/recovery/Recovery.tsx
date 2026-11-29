import { useState, type FormEvent } from 'react';
import { Link, Navigate, useNavigate } from 'react-router-dom';
import { api, ApiError } from '../../api';
import {
  Alert,
  AuthFrame,
  BackLink,
  ButtonLink,
  Field,
  PasswordField,
  PrimaryButton,
  SecondaryButton,
  Title,
} from '../../components/auth';
import { CODE_LENGTH, CodeField } from '../../components/CodeField';
import { useTurnstile } from '../../components/Turnstile';
import { T, useI18n } from '../../i18n/I18n';
import { checkPassword, formatCountdown, normalizeIdentifier } from '../../lib/normalize';
import { useCountdown } from '../../lib/useCountdown';
import { useConsume, useFlow } from '../../state/flow';

/** R1a: always answered with 202 and a reset_id, found or not. */
export function RecoveryRequest() {
  const { t } = useI18n();
  const { update } = useFlow();
  const navigate = useNavigate();
  const [identifier, setIdentifier] = useState('');
  const [busy, setBusy] = useState(false);
  const [networkError, setNetworkError] = useState(false);
  const turnstile = useTurnstile('recovery');

  async function submit(e: FormEvent) {
    e.preventDefault();
    if (busy || !turnstile.ready || !identifier.trim()) return;
    setBusy(true);
    setNetworkError(false);
    try {
      const normalized = normalizeIdentifier(identifier);
      const res = await api.recoveryRequest(normalized, turnstile.token);
      update({ resetIdentifier: normalized, resetId: res.reset_id, resendAfter: { seconds: res.resend_after, at: Date.now() }, lock: undefined });
      navigate('/recover/code');
    } catch {
      setNetworkError(true);
    } finally {
      turnstile.reset();
      setBusy(false);
    }
  }

  return (
    <AuthFrame busy={busy}>
      <BackLink to="/login" label="auth.backToLogin" />
      <Title k="recovery.request.title" />
      <p className="auth-p">{t('recovery.request.body')}</p>
      <form onSubmit={submit} noValidate className="auth-form">
        {networkError ? (
          <Alert>{t('auth.error.network')}</Alert>
        ) : turnstile.failed ? (
          <Alert>{t('auth.error.turnstile')}</Alert>
        ) : null}
        <Field
          label={t('recovery.request.label')}
          input={{
            name: 'identifier',
            value: identifier,
            onChange: (e) => setIdentifier(e.target.value),
            autoComplete: 'username',
            dir: 'ltr',
            autoCapitalize: 'off',
            spellCheck: false,
            readOnly: busy,
          }}
        />
        {turnstile.widget}
        <PrimaryButton busy={busy} disabled={!turnstile.ready}>
          {t('recovery.request.send')}
        </PrimaryButton>
      </form>
      <div className="auth-links auth-links--tight auth-end">
        <span>{t('recovery.request.remembered')}</span>
        <Link to="/login">{t('recovery.request.backToLogin')}</Link>
      </div>
    </AuthFrame>
  );
}

/** R2a entry · R2b wrong code · R2c locked. No masked destination, ever. */
export function RecoveryCode() {
  const { t } = useI18n();
  const { flow, update } = useFlow();
  const navigate = useNavigate();
  const [code, setCode] = useState('');
  const [busy, setBusy] = useState(false);
  const [wrong, setWrong] = useState(0);
  const [lock, setLock] = useState<{ seconds: number; at: number }>();
  const [networkError, setNetworkError] = useState(false);
  const resendLeft = useCountdown(flow.resendAfter);
  const lockLeft = useCountdown(lock);
  const turnstile = useTurnstile('recovery');

  if (!flow.resetId) return <Navigate to="/recover" replace />;
  const resetId = flow.resetId;

  async function verify(value: string) {
    if (busy || value.length !== CODE_LENGTH) return;
    setBusy(true);
    setNetworkError(false);
    try {
      const res = await api.recoveryVerify(resetId, value);
      update({ resetToken: res.reset_token });
      navigate('/recover/password', { replace: true });
    } catch (err) {
      if (err instanceof ApiError && err.code === 'locked') setLock({ seconds: err.retryAfter ?? 900, at: Date.now() });
      else if (err instanceof ApiError && err.code === 'code_invalid') setWrong((n) => n + 1);
      else setNetworkError(true);
    } finally {
      setBusy(false);
    }
  }

  async function resend() {
    if (!turnstile.ready) return;
    try {
      // Resend is the same /request call; the new code invalidates the old one.
      const res = await api.recoveryRequest(flow.resetIdentifier ?? '', turnstile.token);
      update({ resetId: res.reset_id, resendAfter: { seconds: res.resend_after, at: Date.now() } });
      setCode('');
      setWrong(0);
    } catch {
      setNetworkError(true);
    } finally {
      turnstile.reset();
    }
  }

  if (lockLeft > 0) {
    return (
      <AuthFrame>
        <BackLink to="/login" label="auth.backToLogin" />
        <Title k="recovery.code.lockedTitle" />
        <p className="auth-p">
          <T k="recovery.code.locked" vars={{ time: formatCountdown(lockLeft) }} />
        </p>
        <div aria-disabled="true" className="auth-form auth-dimmed">
          <CodeField value={code} onChange={() => {}} disabled />
          <PrimaryButton type="button" disabled>
            {t('recovery.code.confirm')}
          </PrimaryButton>
        </div>
        <Link to="/login" className="auth-p--xs">
          {t('recovery.request.backToLogin')}
        </Link>
      </AuthFrame>
    );
  }

  return (
    <AuthFrame busy={busy}>
      <BackLink to="/recover" />
      <Title k="recovery.code.title" />
      {wrong > 0 ? (
        <Alert>{t('recovery.code.invalid')}</Alert>
      ) : networkError ? (
        <Alert>{t('auth.error.network')}</Alert>
      ) : (
        <p className="auth-p">{t('recovery.code.sentBody')}</p>
      )}
      <form
        onSubmit={(e) => {
          e.preventDefault();
          void verify(code);
        }}
        noValidate
        className="auth-form"
      >
        <CodeField value={code} onChange={setCode} onComplete={verify} invalid={wrong > 0} disabled={busy} focusKey={wrong} />
        <PrimaryButton busy={busy} disabled={code.length !== CODE_LENGTH}>
          {t('recovery.code.confirm')}
        </PrimaryButton>
        {/* Resend is a new /recovery/request, so it needs its own Turnstile token. */}
        {turnstile.failed && <Alert>{t('auth.error.turnstile')}</Alert>}
        {turnstile.widget}
        {wrong > 0 ? (
          <>
            <SecondaryButton onClick={resend} disabled={resendLeft > 0 || !turnstile.ready}>
              {t('recovery.code.resend')}
            </SecondaryButton>
            <p className="auth-note">{t('recovery.code.lockNotice')}</p>
          </>
        ) : resendLeft > 0 ? (
          <div className="auth-note auth-note--md">
            <T k="recovery.code.resendIn" vars={{ time: formatCountdown(resendLeft) }} />
          </div>
        ) : (
          <SecondaryButton onClick={resend} disabled={!turnstile.ready}>
            {t('recovery.code.resend')}
          </SecondaryButton>
        )}
      </form>
      {wrong === 0 && (
        <div className="auth-links auth-links--tight auth-end">
          <h2 className="auth-h2">{t('recovery.code.notArrivedTitle')}</h2>
          <span>{t('recovery.code.notArrivedBody')}</span>
          <Link to="/recover">{t('recovery.code.changeDetails')}</Link>
        </div>
      )}
    </AuthFrame>
  );
}

/** R3a new password · R3b done (all other sessions revoked, no auto-login). */
export function RecoveryPassword() {
  const { t } = useI18n();
  const { flow, update } = useFlow();
  const navigate = useNavigate();
  const [password, setPassword] = useState('');
  const [confirm, setConfirm] = useState('');
  useConsume(['resetId', 'resetIdentifier', 'resendAfter']);
  const [errors, setErrors] = useState<{ password?: string; confirm?: string }>({});
  const [busy, setBusy] = useState(false);
  const [networkError, setNetworkError] = useState(false);

  if (!flow.resetToken) return <Navigate to="/recover" replace />;
  const resetToken = flow.resetToken;

  async function submit(e: FormEvent) {
    e.preventDefault();
    if (busy) return;
    const pw = checkPassword(password);
    const next = {
      password: pw ? t(`signup.err.${pw}`) : undefined,
      confirm: !pw && password !== confirm ? t('recovery.password.mismatch') : undefined,
    };
    setErrors(next);
    if (next.password || next.confirm) return;
    setBusy(true);
    setNetworkError(false);
    try {
      await api.recoveryComplete(resetToken, password);
      navigate('/recover/done', { replace: true });
    } catch (err) {
      if (err instanceof ApiError && err.code === 'reset_token_invalid') {
        update({ resetToken: undefined });
        navigate('/recover', { replace: true });
      } else if (err instanceof ApiError && err.code === 'validation') {
        const code = err.fieldErrors[0]?.code;
        setErrors({ password: code ? t(`signup.err.${code}`) : undefined });
      } else setNetworkError(true);
    } finally {
      setBusy(false);
    }
  }

  return (
    <AuthFrame busy={busy}>
      <Title k="recovery.password.title" />
      <p className="auth-p">{t('recovery.password.body')}</p>
      <form onSubmit={submit} noValidate className="auth-form">
        {networkError && <Alert>{t('auth.error.network')}</Alert>}
        <PasswordField
          label={t('recovery.password.new')}
          help={errors.password ? undefined : t('recovery.password.rule')}
          error={errors.password}
          input={{ name: 'new-password', value: password, onChange: (e) => setPassword(e.target.value), autoComplete: 'new-password', readOnly: busy }}
        />
        <PasswordField
          label={t('recovery.password.confirm')}
          error={errors.confirm}
          input={{ name: 'confirm-password', value: confirm, onChange: (e) => setConfirm(e.target.value), autoComplete: 'new-password', readOnly: busy }}
        />
        <PrimaryButton busy={busy}>{t('recovery.password.save')}</PrimaryButton>
      </form>
    </AuthFrame>
  );
}

export function RecoveryDone() {
  const { t } = useI18n();
  useConsume(['resetToken']);
  return (
    <AuthFrame>
      <Title k="recovery.password.doneTitle" />
      <p className="auth-p">{t('recovery.password.doneBody')}</p>
      <div className="auth-group auth-group--tight">
        <h2 className="auth-h2">{t('recovery.password.signedOutTitle')}</h2>
        <p className="auth-p auth-p--xs">{t('recovery.password.signedOutBody')}</p>
      </div>
      <div className="auth-end">
        <ButtonLink to="/login" primary>
          {t('recovery.password.signIn')}
        </ButtonLink>
      </div>
    </AuthFrame>
  );
}
