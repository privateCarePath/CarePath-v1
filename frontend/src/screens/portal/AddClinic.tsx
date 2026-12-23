import { useState, type FormEvent } from 'react';
import { useNavigate } from 'react-router-dom';
import { Alert, AuthFrame, BrandBar, Field, PasswordField, PrimaryButton, Title } from '../../components/auth';
import { useTurnstile } from '../../components/Turnstile';
import { useI18n } from '../../i18n/I18n';
import { codeOf, fieldErrorsOf } from '../../lib/apiErrors';
import { usePortalSession } from '../../state/portalSession';
import { portalErrorKey } from './shared';

/**
 * For a patient who already has an account: signing in from the doctor's link adds that clinic and
 * keeps the others. A wrong password doesn't use the link up.
 */
export function AddClinic({ token, onDead, onCannotSignIn }: { token: string; onDead: () => void; onCannotSignIn: () => void }) {
  const { t } = useI18n();
  const navigate = useNavigate();
  const { addClinic } = usePortalSession();
  const turnstile = useTurnstile('portal-link');
  const [email, setEmail] = useState('');
  const [password, setPassword] = useState('');
  const [busy, setBusy] = useState(false);
  const [failure, setFailure] = useState<string | null>(null);

  async function submit(e: FormEvent) {
    e.preventDefault();
    if (busy || !turnstile.ready || !email.trim() || !password) return;
    setBusy(true);
    setFailure(null);
    try {
      await addClinic(token, email.trim(), password, turnstile.token);
      navigate('/portal', { replace: true });
    } catch (err) {
      if (codeOf(err) === 'PORTAL_SETUP_INVALID' || 'token' in fieldErrorsOf(err)) return onDead();
      setPassword('');
      const key = portalErrorKey(err);
      // They may have typed their own sign-in for a relative's link; the backend can't say so.
      setFailure(t(key === 'portal.login.invalid' ? 'portal.link.invalid' : key));
      turnstile.reset(); // single-use: the next attempt needs a fresh token
      setBusy(false);
    }
  }

  return (
    <AuthFrame busy={busy}>
      <BrandBar />
      <Title k="portal.link.signInTitle" focus />
      <p className="auth-p">{t('portal.link.signInIntro')}</p>
      <form onSubmit={submit} noValidate className="auth-form">
        {(failure || turnstile.failed) && <Alert>{failure ?? t('auth.error.turnstile')}</Alert>}
        <Field
          label={t('portal.email')}
          invalid={failure !== null}
          input={{
            name: 'email',
            type: 'email',
            value: email,
            onChange: (e) => setEmail(e.target.value),
            autoComplete: 'username',
            dir: 'ltr',
            autoCapitalize: 'off',
            spellCheck: false,
            maxLength: 255,
            readOnly: busy,
          }}
        />
        <PasswordField
          label={t('portal.login.password')}
          invalid={failure !== null}
          input={{
            name: 'password',
            value: password,
            onChange: (e) => setPassword(e.target.value),
            autoComplete: 'current-password',
            readOnly: busy,
          }}
        />
        {turnstile.widget}
        <PrimaryButton busy={busy} disabled={!turnstile.ready}>
          {busy ? t('portal.login.submitting') : t('portal.link.submit')}
        </PrimaryButton>
        <button type="button" className="auth-linkbtn" disabled={busy} onClick={onCannotSignIn}>
          {t('portal.link.cannotSignIn')}
        </button>
      </form>
    </AuthFrame>
  );
}
