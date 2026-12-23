import { useEffect, useState, type FormEvent } from 'react';
import { useLocation, useNavigate } from 'react-router-dom';
import { Alert, AuthFrame, BRAND, BrandBar, ButtonLink, Field, PasswordField, PrimaryButton, SecondaryButton, Title } from '../../components/auth';
import { useTurnstile } from '../../components/Turnstile';
import { useI18n } from '../../i18n/I18n';
import { codeOf, fieldErrorsOf } from '../../lib/apiErrors';
import { passwordTooLong, readLinkToken } from '../../lib/linkToken';
import { checkEmail, checkPassword } from '../../lib/normalize';
import { usePortalSession } from '../../state/portalSession';
import { AddClinic } from './AddClinic';
import { portalErrorKey } from './shared';

interface Errors {
  email?: string;
  password?: string;
  confirm?: string;
}

type Way = 'signIn' | 'setUp';

/**
 * The page behind the link a doctor gives. It asks first whether the patient already signs in: if so
 * they sign in and the clinic is added; if not, or if they can't, they set up a password, which
 * disconnects their other clinics.
 *
 * The token is read from the fragment, cleared from the address bar as on the staff invitation, and
 * kept only in memory, so a reload loses it: the page then asks for the link again rather than
 * calling it dead. The chosen form is a step in the history, so Back returns to the question.
 */
export function PortalSetup() {
  const { t } = useI18n();
  const location = useLocation();
  const navigate = useNavigate();
  const [link, setLink] = useState(() => ({ token: readLinkToken(location.hash), refused: false }));
  const way = (location.state as { way?: Way } | null)?.way;

  useEffect(() => {
    if (!location.hash) return;
    // On arrival, or when another link is opened in this tab.
    const token = readLinkToken(location.hash);
    if (token) setLink({ token, refused: false });
    navigate({ pathname: location.pathname, search: location.search }, { replace: true });
  }, [location.hash]);

  const { token, refused } = link;
  if (!token) {
    return (
      <AuthFrame>
        <BrandBar />
        <Title k={refused ? 'portal.setup.deadTitle' : 'portal.setup.missingTitle'} focus={refused} />
        <p className="auth-p" role="status">
          {t(refused ? 'portal.setup.dead' : 'portal.setup.missing')}
        </p>
        <div className="auth-end">
          <ButtonLink to="/portal/login">{t('portal.setup.goToSignIn')}</ButtonLink>
        </div>
      </AuthFrame>
    );
  }

  const choose = (next: Way, replace = false) =>
    navigate({ pathname: location.pathname, search: location.search }, { state: { way: next }, replace });
  const refuse = () => setLink({ token: null, refused: true });
  if (way === 'signIn') return <AddClinic token={token} onDead={refuse} onCannotSignIn={() => choose('setUp', true)} />;
  if (way === 'setUp') return <SetupForm token={token} onDead={refuse} onHasSignIn={() => choose('signIn', true)} />;
  return (
    <AuthFrame>
      <BrandBar />
      <Title k="portal.link.title" />
      <p className="auth-p">{t('portal.link.question')}</p>
      <div className="auth-form">
        <SecondaryButton onClick={() => choose('signIn')}>{t('portal.link.yes')}</SecondaryButton>
        <SecondaryButton onClick={() => choose('setUp')}>{t('portal.link.no')}</SecondaryButton>
      </div>
    </AuthFrame>
  );
}

/** For a new patient, or one who can't sign in: an email and a password, then signed in. */
function SetupForm({ token, onDead, onHasSignIn }: { token: string; onDead: () => void; onHasSignIn: () => void }) {
  const { t } = useI18n();
  const navigate = useNavigate();
  const { setUp } = usePortalSession();
  const turnstile = useTurnstile('portal-setup');
  const [email, setEmail] = useState('');
  const [password, setPassword] = useState('');
  const [confirm, setConfirm] = useState('');
  const [errors, setErrors] = useState<Errors>({});
  const [failure, setFailure] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  async function submit(e: FormEvent) {
    e.preventDefault();
    if (busy || !turnstile.ready) return;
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
      if (code === 'PORTAL_SETUP_INVALID' || 'token' in refused) return onDead();
      if (code === 'PORTAL_EMAIL_TAKEN') setErrors({ email: t('portal.setup.emailTaken') });
      else if ('email' in refused) setErrors({ email: t('portal.setup.emailInvalid') });
      else setFailure(t(code === 'VALIDATION_ERROR' ? 'admin.error.generic' : portalErrorKey(err)));
      turnstile.reset(); // single-use: the next attempt needs a fresh token
      setBusy(false);
    }
  }

  return (
    <AuthFrame busy={busy}>
      <BrandBar />
      <Title k="portal.setup.title" focus />
      <p className="auth-p">{t('portal.setup.intro', { brand: BRAND })}</p>
      <p className="notice notice-warn">{t('portal.setup.disconnects')}</p>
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
        <button type="button" className="auth-linkbtn" disabled={busy} onClick={onHasSignIn}>
          {t('portal.link.hasSignIn')}
        </button>
      </form>
    </AuthFrame>
  );
}
