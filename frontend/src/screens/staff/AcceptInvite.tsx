import { useEffect, useState, type FormEvent } from 'react';
import { useLocation, useNavigate } from 'react-router-dom';
import { acceptInvite, StaffApiError } from '../../api/staff';
import { Alert, AuthFrame, BRAND, BrandBar, ButtonLink, PasswordField, PrimaryButton, Title } from '../../components/auth';
import { useTurnstile } from '../../components/Turnstile';
import { useI18n } from '../../i18n/I18n';
import type { MessageKey } from '../../i18n/messages';
import { checkPassword } from '../../lib/normalize';

/*
 * Accepting a staff invitation (roadmap A9; legacy PR #120). POST /auth/accept-invite sets the
 * password, activates the account and its pending role.
 *
 * WHERE THE TOKEN TRAVELS. The link carries it in the URL fragment ({APP_BASE_URL}/invite#token=…,
 * D14). A fragment is never sent to a server, so the token stays out of access and proxy logs.
 * The page reads it once and replaces the address-bar entry at once, so it does not linger in
 * history or a screenshot. It is single-use and time-limited server-side.
 *
 * The backend answers with a session, but the page does not sign in: staff sign-in is
 * facility-scoped, and the sign-in page is where the clinic is chosen (as in the legacy app).
 */

export function readInviteToken(hash: string): string | null {
  const token = new URLSearchParams(hash.startsWith('#') ? hash.slice(1) : hash).get('token')?.trim();
  return token ? token : null;
}

/** bcrypt reads at most 72 bytes; the backend refuses longer (BcryptPassword). */
const MAX_PASSWORD_BYTES = 72;

type Failure = 'invalid' | 'notVerified' | 'rateLimited' | 'challenge' | 'network' | 'server' | null;

const FAILURE_MESSAGE: Record<Exclude<Failure, null>, MessageKey> = {
  invalid: 'staff.invite.invalid',
  notVerified: 'staff.error.facilityNotVerified',
  rateLimited: 'staff.error.rateLimited',
  challenge: 'auth.error.turnstile',
  network: 'auth.error.network',
  server: 'staff.error.generic',
};

function failureOf(err: unknown): Exclude<Failure, null> {
  if (!(err instanceof StaffApiError)) return 'network';
  switch (err.code) {
    case 'INVITE_INVALID':
      return 'invalid';
    case 'VALIDATION_ERROR':
      // The password was checked here first, so what the server refuses is the token itself.
      return 'token' in err.fieldErrors ? 'invalid' : 'server';
    case 'FACILITY_NOT_VERIFIED':
      return 'notVerified';
    case 'RATE_LIMITED':
      return 'rateLimited';
    case 'CHALLENGE_FAILED':
    case 'CHALLENGE_UNAVAILABLE':
      return 'challenge';
    case 'NETWORK':
      return 'network';
    default:
      return 'server';
  }
}

export function AcceptInvite() {
  const { t } = useI18n();
  const location = useLocation();
  const navigate = useNavigate();
  const turnstile = useTurnstile('accept-invite');

  // Read once, at first render: the effect below empties the fragment.
  const [token] = useState(() => readInviteToken(location.hash));
  const [password, setPassword] = useState('');
  const [confirm, setConfirm] = useState('');
  const [errors, setErrors] = useState<{ password?: string; confirm?: string }>({});
  const [failure, setFailure] = useState<Failure>(null);
  const [busy, setBusy] = useState(false);
  const [done, setDone] = useState(false);

  useEffect(() => {
    if (location.hash) navigate({ pathname: location.pathname, search: location.search }, { replace: true });
    // Only on arrival: the token is already in state, and the emptied fragment must not reset it.
  }, []);

  async function submit(e: FormEvent) {
    e.preventDefault();
    if (busy || !token || !turnstile.ready) return;
    const short = checkPassword(password);
    const next = {
      password: short
        ? t(`signup.err.${short}`)
        : new TextEncoder().encode(password).length > MAX_PASSWORD_BYTES
          ? t('staff.invite.tooLong')
          : undefined,
      confirm: undefined as string | undefined,
    };
    if (!next.password && password !== confirm) next.confirm = t('recovery.password.mismatch');
    setErrors(next);
    setFailure(null);
    if (next.password || next.confirm) return;

    setBusy(true);
    try {
      await acceptInvite(token, password, turnstile.token);
      setPassword('');
      setConfirm('');
      setDone(true);
    } catch (err) {
      setFailure(failureOf(err));
    } finally {
      turnstile.reset(); // single-use: the next attempt needs a fresh token
      setBusy(false);
    }
  }

  if (done) {
    return (
      <AuthFrame>
        <BrandBar />
        <Title k="staff.invite.doneTitle" />
        <p className="auth-p">{t('staff.invite.doneBody')}</p>
        <div className="auth-end">
          <ButtonLink to="/staff/login" primary>
            {t('staff.invite.goToSignIn')}
          </ButtonLink>
        </div>
      </AuthFrame>
    );
  }

  if (!token) {
    return (
      <AuthFrame>
        <BrandBar />
        <Title k="staff.invite.incompleteTitle" />
        <p className="auth-p">{t('staff.invite.incompleteBody')}</p>
        <div className="auth-end">
          <ButtonLink to="/staff/login">{t('staff.invite.goToSignIn')}</ButtonLink>
        </div>
      </AuthFrame>
    );
  }

  return (
    <AuthFrame busy={busy}>
      <BrandBar />
      <Title k="staff.invite.title" />
      <p className="auth-p">{t('staff.invite.intro', { brand: BRAND })}</p>
      <form onSubmit={submit} noValidate className="auth-form">
        {failure ? (
          <Alert>{t(FAILURE_MESSAGE[failure], { brand: BRAND })}</Alert>
        ) : turnstile.failed ? (
          <Alert>{t('auth.error.turnstile')}</Alert>
        ) : null}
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
          {busy ? t('staff.invite.submitting') : t('staff.invite.submit')}
        </PrimaryButton>
      </form>
    </AuthFrame>
  );
}
