import { useEffect, useState, type FormEvent } from 'react';
import { Navigate, useNavigate } from 'react-router-dom';
import { Skeleton } from '../../components/admin/StateViews';
import { Alert, AuthFrame, BrandBar, Field, PasswordField, PrimaryButton, Title } from '../../components/auth';
import { useTurnstile } from '../../components/Turnstile';
import { useI18n } from '../../i18n/I18n';
import { codeOf, genericErrorKey } from '../../lib/apiErrors';
import { usePlatformSession } from '../../state/platformSession';

/** Platform operator sign-in: the staff auth card, email and password, no clinic to pick. */
export function PlatformLogin() {
  const { t } = useI18n();
  const navigate = useNavigate();
  const { signedIn, signIn, restoring, restore } = usePlatformSession();
  const turnstile = useTurnstile('platform-login');
  const [email, setEmail] = useState('');
  const [password, setPassword] = useState('');
  const [busy, setBusy] = useState(false);
  const [failure, setFailure] = useState<string | null>(null);

  useEffect(restore, [restore]);

  if (signedIn && !busy) return <Navigate to="/platform" replace />;
  if (restoring) {
    return (
      <main className="admin-main">
        <Skeleton rows={2} />
      </main>
    );
  }

  async function submit(e: FormEvent) {
    e.preventDefault();
    if (busy || !turnstile.ready || !email.trim() || !password) return;
    setBusy(true);
    setFailure(null);
    try {
      await signIn(email.trim(), password, turnstile.token);
      navigate('/platform', { replace: true });
    } catch (err) {
      setPassword('');
      setFailure(codeOf(err) === 'INVALID_CREDENTIALS' ? t('platform.login.invalid') : t(genericErrorKey(err)));
    } finally {
      turnstile.reset();
      setBusy(false);
    }
  }

  return (
    <AuthFrame variant="login" busy={busy}>
      <BrandBar />
      <Title k="platform.login.title" login />
      <p className="auth-p">{t('platform.login.intro')}</p>
      <form onSubmit={submit} noValidate className="auth-form">
        {(failure || turnstile.failed) && <Alert>{failure ?? t('auth.error.turnstile')}</Alert>}
        <Field
          label={t('platform.login.email')}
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
            readOnly: busy,
          }}
        />
        <PasswordField
          label={t('platform.login.password')}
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
          {busy ? t('platform.login.submitting') : t('platform.login.submit')}
        </PrimaryButton>
        <p className="auth-note">{t('platform.login.reloadNote')}</p>
      </form>
    </AuthFrame>
  );
}
