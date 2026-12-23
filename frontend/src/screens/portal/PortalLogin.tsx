import { useEffect, useState, type FormEvent } from 'react';
import { Navigate, useNavigate } from 'react-router-dom';
import { Skeleton } from '../../components/admin/StateViews';
import { Alert, AuthFrame, BrandBar, Field, PasswordField, PrimaryButton, Title } from '../../components/auth';
import { useTurnstile } from '../../components/Turnstile';
import { useI18n } from '../../i18n/I18n';
import { portalErrorKey } from './shared';
import { usePortalSession } from '../../state/portalSession';

/** Patient sign-in. One message for every wrong pair: the server does not say which part was wrong. */
export function PortalLogin() {
  const { t } = useI18n();
  const navigate = useNavigate();
  const { signedIn, signIn, signOut, signOutFailed, restoring, restore } = usePortalSession();
  const turnstile = useTurnstile('portal-login');
  const [email, setEmail] = useState('');
  const [password, setPassword] = useState('');
  const [busy, setBusy] = useState(false);
  const [failure, setFailure] = useState<string | null>(null);

  useEffect(restore, [restore]);

  if (signedIn && !busy) return <Navigate to="/portal" replace />;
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
      navigate('/portal', { replace: true });
    } catch (err) {
      setPassword('');
      setFailure(t(portalErrorKey(err)));
    } finally {
      turnstile.reset();
      setBusy(false);
    }
  }

  return (
    <AuthFrame variant="login" busy={busy}>
      <BrandBar />
      <Title k="portal.login.title" login />
      <p className="auth-p">{t('portal.login.intro')}</p>
      {signOutFailed && (
        <Alert>
          {t('portal.signOut.unfinished')}{' '}
          <button type="button" className="auth-linkbtn" onClick={signOut}>
            {t('portal.signOut.again')}
          </button>
        </Alert>
      )}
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
          {busy ? t('portal.login.submitting') : t('portal.login.submit')}
        </PrimaryButton>
        <p className="auth-note">{t('portal.login.forgot')}</p>
      </form>
    </AuthFrame>
  );
}
