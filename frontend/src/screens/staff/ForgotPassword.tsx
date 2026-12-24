import { useRef, useState, type FormEvent } from 'react';
import { useLocation } from 'react-router-dom';
import { forgotPassword, type FacilitySearchResult } from '../../api/staff';
import { Alert, AuthFrame, BackLink, BrandBar, Field, PrimaryButton, Title } from '../../components/auth';
import { useTurnstile } from '../../components/Turnstile';
import { useI18n } from '../../i18n/I18n';
import type { MessageKey } from '../../i18n/messages';
import { codeOf } from '../../lib/apiErrors';
import { usePasswordReset } from '../../lib/usePasswordReset';
import { recallLastClinic } from '../../state/staffSession';
import { ClinicPicker } from './ClinicPicker';

const FAILURE: Record<string, MessageKey> = {
  RATE_LIMITED: 'staff.forgot.tooMany',
  CHALLENGE_FAILED: 'auth.error.turnstile',
  CHALLENGE_UNAVAILABLE: 'auth.error.turnstile',
  VALIDATION_ERROR: 'staff.error.validation',
  NETWORK: 'auth.error.network',
};

/** What the sign-in page hands over, so nobody picks their clinic or types their email twice. */
interface FromSignIn {
  facility: FacilitySearchResult | null;
  email: string;
}

/**
 * Asks for a new-password link by email (SER-3). The answer is the same for an email nobody has, so the page
 * can't say more than "if". The form stays: a mistyped email is put right and sent again.
 */
export function ForgotPassword() {
  const { t } = useI18n();
  const from = useLocation().state as FromSignIn | null;
  const turnstile = useTurnstile('staff-forgot');
  const passwordReset = usePasswordReset();
  const emailRef = useRef<HTMLInputElement>(null);
  const [facility, setFacility] = useState<FacilitySearchResult | null>(() => (from ? from.facility : recallLastClinic()));
  const [email, setEmail] = useState(from?.email ?? '');
  const [missing, setMissing] = useState(false);
  const [failure, setFailure] = useState<MessageKey | null>(null);
  const [busy, setBusy] = useState(false);
  const [sent, setSent] = useState(false);

  function changed() {
    setSent(false);
    setFailure(null);
    setMissing(false);
  }

  async function submit(e: FormEvent) {
    e.preventDefault();
    if (busy || !facility || !turnstile.ready) return;
    changed();
    if (!email.trim()) {
      setMissing(true);
      emailRef.current?.focus();
      return;
    }
    setBusy(true);
    try {
      await forgotPassword(facility.id, email.trim(), turnstile.token);
      setSent(true);
    } catch (err) {
      setFailure(FAILURE[codeOf(err)] ?? 'staff.error.generic');
    } finally {
      turnstile.reset(); // single-use: the next attempt needs a fresh token
      setBusy(false);
    }
  }

  return (
    <AuthFrame variant="login" busy={busy}>
      <BrandBar />
      <BackLink to="/staff/login" />
      <Title k="staff.forgot.title" login />
      {passwordReset === false ? (
        // Such a server gives the same answer as any other, for a link that never comes.
        <p className="auth-p">{t('staff.login.forgot')}</p>
      ) : (
        <form onSubmit={submit} noValidate className="auth-form">
          {failure ? (
            <Alert>{t(failure)}</Alert>
          ) : turnstile.failed ? (
            <Alert>{t('auth.error.turnstile')}</Alert>
          ) : null}
          <ClinicPicker
            facility={facility}
            onChange={(next) => {
              setFacility(next);
              changed();
            }}
            disabled={busy}
          />
          <Field
            label={t('staff.login.emailLabel')}
            error={missing && t('form.required')}
            input={{
              ref: emailRef,
              name: 'email',
              type: 'email',
              value: email,
              onChange: (e) => {
                setEmail(e.target.value);
                changed();
              },
              autoComplete: 'username',
              dir: 'ltr',
              autoCapitalize: 'off',
              spellCheck: false,
              readOnly: busy,
            }}
          />
          {turnstile.widget}
          <PrimaryButton busy={busy} disabled={!facility || !turnstile.ready}>
            {t('staff.forgot.submit')}
          </PrimaryButton>
          {/* Always here, so a screen reader speaks it when it is filled. */}
          <div role="status" className="forgot-answer">
            {sent && (
              <>
                <p className="notice notice-accent">{t('staff.forgot.answer')}</p>
                <p className="auth-note">{t('staff.forgot.help')}</p>
              </>
            )}
          </div>
        </form>
      )}
    </AuthFrame>
  );
}
