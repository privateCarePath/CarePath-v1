import { useState, type FormEvent, type ReactNode } from 'react';
import { Alert, AuthFrame, BrandBar, Field, PasswordField, PrimaryButton, Title } from '../../components/auth';
import { useTurnstile } from '../../components/Turnstile';
import { useI18n } from '../../i18n/I18n';
import type { MessageKey } from '../../i18n/messages';
import { usePortalSession } from '../../state/portalSession';
import { portalErrorKey } from './shared';

/**
 * The patient's sign-in form, on the sign-in page and on a page that needs the patient before it goes on. One message
 * for every wrong pair: the server does not say which part was wrong.
 */
export function PortalSignIn({ title, intro }: { title: MessageKey; intro: ReactNode }) {
  const { t } = useI18n();
  const { signIn, signOut, signOutFailed } = usePortalSession();
  const turnstile = useTurnstile('portal-login');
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
      await signIn(email.trim(), password, turnstile.token);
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
      <Title k={title} login />
      <p className="auth-p">{intro}</p>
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
