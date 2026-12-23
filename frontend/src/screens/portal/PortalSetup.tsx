import { useEffect, useState, type FormEvent } from 'react';
import { useLocation, useNavigate } from 'react-router-dom';
import { Alert, AuthFrame, BRAND, BrandBar, ButtonLink, Field, PasswordField, PrimaryButton, Title } from '../../components/auth';
import { useTurnstile } from '../../components/Turnstile';
import { useI18n } from '../../i18n/I18n';
import { codeOf, fieldErrorsOf } from '../../lib/apiErrors';
import { passwordTooLong, readLinkToken } from '../../lib/linkToken';
import { checkEmail, checkPassword } from '../../lib/normalize';
import { usePortalSession } from '../../state/portalSession';
import { portalErrorKey } from './shared';

interface Errors {
  email?: string;
  password?: string;
  confirm?: string;
}

/**
 * The page behind a clinic desk's setup link: the patient picks an email and a password and is
 * signed in. Also how a forgotten password is replaced. The token is read once from the fragment
 * and cleared from the address bar, as on the staff invitation.
 */
export function PortalSetup() {
  const { t } = useI18n();
  const location = useLocation();
  const navigate = useNavigate();
  const { setUp } = usePortalSession();
  const turnstile = useTurnstile('portal-setup');

  const [token, setToken] = useState(() => readLinkToken(location.hash));
  const [email, setEmail] = useState('');
  const [password, setPassword] = useState('');
  const [confirm, setConfirm] = useState('');
  const [errors, setErrors] = useState<Errors>({});
  const [failure, setFailure] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  useEffect(() => {
    if (location.hash) navigate({ pathname: location.pathname, search: location.search }, { replace: true });
    // Only on arrival: the token is already in state, and the emptied fragment must not reset it.
  }, []);

  async function submit(e: FormEvent) {
    e.preventDefault();
    if (busy || !token || !turnstile.ready) return;
    const found: Errors = {};
    if (!email.trim() || checkEmail(email) !== null) found.email = t('portal.setup.emailInvalid');
    if (checkPassword(password) !== null) found.password = t('signup.err.PW_SHORT');
    else if (passwordTooLong(password)) found.password = t('staff.invite.tooLong');
    else if (password !== confirm) found.confirm = t('recovery.password.mismatch');
    setErrors(found);
    setFailure(null);
    if (Object.keys(found).length > 0) return;

    setBusy(true);
    try {
      await setUp(token, email.trim(), password, turnstile.token);
      navigate('/portal', { replace: true });
    } catch (err) {
      const code = codeOf(err);
      const refused = fieldErrorsOf(err);
      if (code === 'PORTAL_SETUP_INVALID' || 'token' in refused) setToken(null);
      else if (code === 'PORTAL_EMAIL_TAKEN') setErrors({ email: t('portal.setup.emailTaken') });
      else if ('email' in refused) setErrors({ email: t('portal.setup.emailInvalid') });
      else setFailure(t(code === 'VALIDATION_ERROR' ? 'admin.error.generic' : portalErrorKey(err)));
      turnstile.reset(); // single-use: the next attempt needs a fresh token
      setBusy(false);
    }
  }

  if (!token) {
    return (
      <AuthFrame>
        <BrandBar />
        <Title k="portal.setup.deadTitle" />
        <p className="auth-p" role="status">
          {t('portal.setup.dead')}
        </p>
        <div className="auth-end">
          <ButtonLink to="/portal/login">{t('portal.setup.goToSignIn')}</ButtonLink>
        </div>
      </AuthFrame>
    );
  }

  return (
    <AuthFrame busy={busy}>
      <BrandBar />
      <Title k="portal.setup.title" />
      <p className="auth-p">{t('portal.setup.intro', { brand: BRAND })}</p>
      <form onSubmit={submit} noValidate className="auth-form">
        {(failure || turnstile.failed) && <Alert>{failure ?? t('auth.error.turnstile')}</Alert>}
        <Field
          label={t('portal.email')}
          help={errors.email ? undefined : t('portal.setup.emailHelp')}
          error={errors.email}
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
          label={t('recovery.password.new')}
          help={errors.password ? undefined : t('recovery.password.rule')}
          error={errors.password}
          input={{
            name: 'new-password',
            value: password,
            onChange: (e) => setPassword(e.target.value),
            autoComplete: 'new-password',
            readOnly: busy,
          }}
        />
        <PasswordField
          label={t('recovery.password.confirm')}
          error={errors.confirm}
          input={{
            name: 'confirm-password',
            value: confirm,
            onChange: (e) => setConfirm(e.target.value),
            autoComplete: 'new-password',
            readOnly: busy,
          }}
        />
        {turnstile.widget}
        <PrimaryButton busy={busy} disabled={!turnstile.ready}>
          {busy ? t('portal.setup.submitting') : t('portal.setup.submit')}
        </PrimaryButton>
      </form>
    </AuthFrame>
  );
}
