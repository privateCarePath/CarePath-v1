import { useEffect, useState, type FormEvent } from 'react';
import { useLocation, useNavigate } from 'react-router-dom';
import { acceptInvite, resetPassword, StaffApiError } from '../../api/staff';
import { Alert, AuthFrame, BRAND, BrandBar, ButtonLink, PasswordField, PrimaryButton, Title } from '../../components/auth';
import { useTurnstile } from '../../components/Turnstile';
import { useI18n } from '../../i18n/I18n';
import type { MessageKey } from '../../i18n/messages';
import { passwordTooLong, readLinkToken } from '../../lib/linkToken';
import { checkPassword } from '../../lib/normalize';
import { useStaffSession } from '../../state/staffSession';

/*
 * Accepting a staff invitation (roadmap A9; legacy PR #120). POST /auth/accept-invite sets the
 * password, activates the account and its pending role.
 *
 * A password link (STP-5) goes to the same address of the server, which tells the two apart by the
 * link itself; this page's address, /invite or /new-password, only chooses the words. A link that came by
 * email (/reset-password, SER-7) has an endpoint of its own, and a dead one leads to asking for another.
 *
 * WHERE THE TOKEN TRAVELS. The link carries it in the URL fragment ({APP_BASE_URL}/invite#token=…,
 * D14). A fragment is never sent to a server, so the token stays out of access and proxy logs.
 * The page reads it once and replaces the address-bar entry at once, so it does not linger in
 * history or a screenshot. It is single-use and time-limited server-side.
 *
 * The backend answers with a session, but the page does not sign in: staff sign-in is
 * facility-scoped, and the sign-in page is where the clinic is chosen (as in the legacy app).
 */

/** How long the page looks for a signed-in colleague before it says so, and before it stops waiting. */
const SAY_SO_MS = 1_000;
const STOP_WAITING_MS = 5_000;

type Failure = 'invalid' | 'notVerified' | 'rateLimited' | 'challenge' | 'network' | 'server' | null;

const FAILURE_MESSAGE: Record<Exclude<Failure, 'invalid' | null>, MessageKey> = {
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
    case 'RESET_LINK_INVALID':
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

const WORDS = {
  invite: { title: 'staff.invite.title', submit: 'staff.invite.submit', submitting: 'staff.invite.submitting', invalid: 'staff.invite.invalid' },
  password: { title: 'staff.newPassword.title', submit: 'account.password.submit', submitting: 'patients.edit.saving', invalid: 'staff.newPassword.invalid' },
  reset: { title: 'staff.newPassword.title', submit: 'account.password.submit', submitting: 'patients.edit.saving', invalid: 'staff.reset.invalid' },
} satisfies Record<string, Record<string, MessageKey>>;

export function AcceptInvite({ purpose = 'invite' }: { purpose?: keyof typeof WORDS }) {
  const { t } = useI18n();
  const words = WORDS[purpose];
  const { session, restoring, forgetSession } = useStaffSession();
  const location = useLocation();
  const navigate = useNavigate();
  const turnstile = useTurnstile(purpose === 'reset' ? 'staff-reset' : 'accept-invite');

  // Read at first render: the effect below empties the fragment.
  const [token, setToken] = useState(() => readLinkToken(location.hash));
  const [password, setPassword] = useState('');
  const [confirm, setConfirm] = useState('');
  const [errors, setErrors] = useState<{ password?: string; confirm?: string }>({});
  const [failure, setFailure] = useState<Failure>(null);
  const [busy, setBusy] = useState(false);
  const [done, setDone] = useState(false);

  // Saving signs a colleague out, so it waits until that is known, but not for as long as a bad line takes.
  const looking = restoring && !session;
  const [wait, setWait] = useState<'short' | 'slow' | 'over'>('short');
  useEffect(() => {
    if (!looking) return;
    const timers = [setTimeout(() => setWait('slow'), SAY_SO_MS), setTimeout(() => setWait('over'), STOP_WAITING_MS)];
    return () => timers.forEach(clearTimeout);
  }, [looking]);
  const blocked = looking && wait !== 'over';
  const here: MessageKey | null = session
    ? 'staff.link.signedInHere'
    : wait === 'over'
      ? 'staff.link.maybeSignedInHere'
      : looking && wait === 'slow'
        ? 'staff.link.checkingHere'
        : null;

  // On arrival, and when another link is opened in this tab: the browser then changes only the fragment.
  useEffect(() => {
    if (!location.hash) return;
    const next = readLinkToken(location.hash);
    if (next && next !== token) {
      setToken(next);
      setPassword('');
      setConfirm('');
      setErrors({});
      setFailure(null);
      setDone(false);
    }
    navigate({ pathname: location.pathname, search: location.search }, { replace: true });
  }, [location.hash]);

  async function submit(e: FormEvent) {
    e.preventDefault();
    if (busy || blocked || !token || !turnstile.ready) return;
    const short = checkPassword(password);
    const next = {
      password: short
        ? t(`signup.err.${short}`)
        : passwordTooLong(password)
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
      await (purpose === 'reset' ? resetPassword : acceptInvite)(token, password, turnstile.token);
      // Whoever was signed in on this device before: their name must not come back after this.
      forgetSession();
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
        <Title k={purpose === 'invite' ? 'staff.invite.doneTitle' : 'staff.newPassword.done'} />
        {purpose === 'invite' && <p className="auth-p">{t('staff.invite.doneBody')}</p>}
        <div className="auth-end">
          <ButtonLink to="/staff/login" primary>
            {t('staff.invite.goToSignIn')}
          </ButtonLink>
        </div>
      </AuthFrame>
    );
  }

  if (purpose === 'reset' && (!token || failure === 'invalid')) {
    return (
      <AuthFrame>
        <BrandBar />
        <Title k={words.invalid} focus={failure === 'invalid'} />
        <div className="auth-end">
          <ButtonLink to="/staff/forgot-password" primary>
            {t('staff.forgot.title')}
          </ButtonLink>
        </div>
      </AuthFrame>
    );
  }

  if (!token) {
    return (
      <AuthFrame>
        <BrandBar />
        <Title k={purpose === 'password' ? 'staff.newPassword.invalid' : 'staff.invite.incompleteTitle'} />
        {purpose === 'invite' && <p className="auth-p">{t('staff.invite.incompleteBody')}</p>}
        <div className="auth-end">
          <ButtonLink to="/staff/login">{t('staff.invite.goToSignIn')}</ButtonLink>
        </div>
      </AuthFrame>
    );
  }

  return (
    <AuthFrame busy={busy}>
      <BrandBar />
      <Title k={words.title} />
      {purpose === 'invite' && <p className="auth-p">{t('staff.invite.intro', { brand: BRAND })}</p>}
      <form onSubmit={submit} noValidate className="auth-form">
        {failure ? (
          <Alert>{t(failure === 'invalid' ? words.invalid : FAILURE_MESSAGE[failure], { brand: BRAND })}</Alert>
        ) : turnstile.failed ? (
          <Alert>{t('auth.error.turnstile')}</Alert>
        ) : null}
        {/* Always here, so a screen reader speaks it when it is filled. */}
        <div role="status" className="signed-in-here">
          {here && <p className={blocked ? 'auth-note' : 'notice notice-warn'}>{t(here)}</p>}
        </div>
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
        <PrimaryButton busy={busy} disabled={!turnstile.ready || blocked}>
          {t(busy ? words.submitting : words.submit)}
        </PrimaryButton>
      </form>
    </AuthFrame>
  );
}
