import { useEffect, useRef, useState } from 'react';
import { Link, Navigate, useNavigate } from 'react-router-dom';
import { api, ApiError, type ConsentReceipt, type PlatformConsentText } from '../../api';
import {
  Alert,
  AuthFrame,
  BackLink,
  BRAND,
  PrimaryButton,
  SecondaryButton,
  StepBar,
  Title,
} from '../../components/auth';
import { CODE_LENGTH, CodeField } from '../../components/CodeField';
import { useTurnstile } from '../../components/Turnstile';
import { T, useI18n } from '../../i18n/I18n';
import { formatCountdown, spellUserCode } from '../../lib/normalize';
import { useCountdown } from '../../lib/useCountdown';
import { useConsume, useFlow, useSignOut } from '../../state/flow';

/**
 * S1e code entry. BLOCKED in the design on the SMS Sender ID: built so the flow is complete,
 * but the live backend won't serve /signup/verify until B2/B3. No phone digits are shown.
 */
export function SignupVerify() {
  const { t } = useI18n();
  const { flow, update } = useFlow();
  const navigate = useNavigate();
  const [code, setCode] = useState('');
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<'invalid' | 'network' | null>(null);
  const [attempt, setAttempt] = useState(0);
  const resendLeft = useCountdown(flow.resendAfter);
  const turnstile = useTurnstile('signup');

  if (!flow.signupId) return <Navigate to="/signup" replace />;
  const signupId = flow.signupId;

  async function verify(value: string) {
    if (busy || value.length !== CODE_LENGTH) return;
    setBusy(true);
    setError(null);
    try {
      const res = await api.signupVerify(signupId, value);
      update({ signupToken: res.signup_token });
      navigate('/signup/consent', { replace: true });
    } catch (err) {
      setError(err instanceof ApiError && err.code !== 'network' && err.code !== 'server' ? 'invalid' : 'network');
      setCode('');
      setAttempt((n) => n + 1);
    } finally {
      setBusy(false);
    }
  }

  async function resend() {
    if (!flow.signupRequest || !turnstile.ready) return;
    try {
      // Resend is a new /signup/start, so it needs a fresh Turnstile token.
      const res = await api.signupStart(flow.signupRequest, turnstile.token);
      update({ signupId: res.signup_id, resendAfter: { seconds: res.otp.resend_after, at: Date.now() } });
      setError(null);
    } catch {
      setError('network');
    } finally {
      turnstile.reset();
    }
  }

  return (
    <AuthFrame busy={busy}>
      <StepBar step={1} back={<BackLink to="/signup" />} />
      <Title k="signup.code.title" />
      {error === 'invalid' ? (
        <Alert>{t('signup.code.invalid')}</Alert>
      ) : error === 'network' ? (
        <Alert>{t('auth.error.network')}</Alert>
      ) : (
        <p className="auth-p">{t('signup.code.body')}</p>
      )}
      <form
        onSubmit={(e) => {
          e.preventDefault();
          void verify(code);
        }}
        noValidate
        className="auth-form"
      >
        <CodeField value={code} onChange={setCode} onComplete={verify} invalid={error === 'invalid'} disabled={busy} focusKey={attempt} />
        <PrimaryButton busy={busy} disabled={code.length !== CODE_LENGTH}>
          {t('recovery.code.confirm')}
        </PrimaryButton>
        {turnstile.failed && <Alert>{t('auth.error.turnstile')}</Alert>}
        {turnstile.widget}
        {resendLeft > 0 ? (
          <div className="auth-note auth-note--md">
            <T k="recovery.code.resendIn" vars={{ time: formatCountdown(resendLeft) }} />
          </div>
        ) : (
          <SecondaryButton onClick={resend} disabled={!turnstile.ready}>
            {t('recovery.code.resend')}
          </SecondaryButton>
        )}
      </form>
      <div className="auth-group auth-group--tight auth-end">
        <h2 className="auth-h2">{t('signup.code.notArrivingTitle')}</h2>
        <p className="auth-p auth-p--xs">{t('signup.code.notArrivingBody')}</p>
        <Link to="/signup" className="auth-p--xs">
          {t('signup.code.changeDetails')}
        </Link>
      </div>
    </AuthFrame>
  );
}

const receiptDate = (iso: string) => {
  const d = new Date(iso);
  const date = new Intl.DateTimeFormat('en-GB', { day: 'numeric', month: 'short', year: 'numeric' }).format(d);
  const time = new Intl.DateTimeFormat('en-GB', { hour: '2-digit', minute: '2-digit', hourCycle: 'h23' }).format(d);
  return `${date} · ${time}`;
};

/**
 * S2a display · S2b accepted receipt · S2c declined. PENDING LEGAL (Law 151/2020): the text is a
 * placeholder. Two equal buttons, no pre-selection, no checkbox. S3 (ID photos) is BLOCKED and
 * hidden, so acceptance continues straight to S4.
 */
export function PlatformConsent() {
  const { t, locale } = useI18n();
  const { flow, update } = useFlow();
  const navigate = useNavigate();
  const signOut = useSignOut();
  useConsume(['signupId', 'signupRequest', 'signupDraft']);
  const [text, setText] = useState<PlatformConsentText>();
  const [loadError, setLoadError] = useState(false);
  const [decision, setDecision] = useState<'accept' | 'decline'>();
  const [receipt, setReceipt] = useState<ConsentReceipt>();
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState(false);
  const presentedAt = useRef<string>();
  const fullTextOpened = useRef(false);
  const token = flow.signupToken;

  useEffect(() => {
    if (!token) return;
    api
      .platformConsent()
      .then((res) => {
        presentedAt.current = new Date().toISOString();
        setText(res);
      })
      .catch(() => setLoadError(true));
  }, [token]);

  if (!token) return <Navigate to="/signup" replace />;

  async function decide(choice: 'accept' | 'decline') {
    if (!text || busy || !token) return;
    setBusy(true);
    setError(false);
    try {
      const res = await api.recordConsent({
        signup_token: token,
        version: text.version,
        decision: choice,
        presented_at: presentedAt.current ?? new Date().toISOString(),
        decided_at: new Date().toISOString(),
        locale,
        full_text_opened: fullTextOpened.current,
      });
      setReceipt(res);
      setDecision(choice);
      update({ consentVersion: text.version });
    } catch {
      setError(true);
    } finally {
      setBusy(false);
    }
  }

  async function next() {
    if (!token || busy) return;
    setBusy(true);
    setError(false);
    try {
      const res = await api.signupComplete(token);
      update({ userCode: res.user_code });
      navigate('/signup/code', { replace: true });
    } catch {
      setError(true);
    } finally {
      setBusy(false);
    }
  }

  const version = text?.version ?? '—';

  if (decision === 'accept' && receipt) {
    return (
      <AuthFrame busy={busy}>
        <StepBar step={2} />
        <Title k="consent.platform.acceptedTitle" />
        {error && <Alert>{t('auth.error.network')}</Alert>}
        <dl className="auth-dl auth-dl--receipt">
          <div>
            <dt>{t('consent.platform.receiptDate')}</dt>
            <dd>
              <bdi dir="ltr">{receiptDate(receipt.recorded_at)}</bdi>
            </dd>
          </div>
          <div>
            <dt>{t('consent.platform.receiptVersion')}</dt>
            <dd>
              <bdi dir="ltr">{version}</bdi>
            </dd>
          </div>
          <div>
            <dt>{t('consent.platform.receiptRef')}</dt>
            <dd>
              <bdi dir="ltr" className="num">{receipt.receipt_ref}</bdi>
            </dd>
          </div>
        </dl>
        <div className="auth-legal auth-legal--note">{t('consent.platform.withdrawPlaceholder')}</div>
        <div className="auth-end">
          <PrimaryButton type="button" busy={busy} onClick={next}>
            {t('signup.basics.next')}
          </PrimaryButton>
        </div>
      </AuthFrame>
    );
  }

  if (decision === 'decline') {
    return (
      <AuthFrame>
        <StepBar step={2} />
        <Title k="consent.platform.declinedTitle" />
        <p className="auth-p auth-p--sm">{t('consent.platform.declinedBody')}</p>
        <div className="auth-legal auth-legal--sm">
          <span className="tag tag-neutral">{t('consent.platform.legalTag')}</span>
          <span className="auth-p--sm">{t('consent.platform.declinedConsequencePlaceholder')}</span>
        </div>
        <div className="auth-form auth-form--gap10 auth-end">
          <SecondaryButton
            onClick={() => {
              setDecision(undefined);
              setReceipt(undefined);
            }}
          >
            {t('consent.platform.reread')}
          </SecondaryButton>
          <SecondaryButton
            ghost
            onClick={signOut}
          >
            {t('consent.platform.exit')}
          </SecondaryButton>
        </div>
      </AuthFrame>
    );
  }

  return (
    <AuthFrame busy={busy || (!text && !loadError)}>
      <StepBar step={2} />
      <Title k="consent.platform.title" />
      <p className="auth-p auth-p--sm">{t('consent.platform.intro')}</p>
      {(loadError || error) && <Alert>{t('auth.error.network')}</Alert>}
      <div className="auth-legal">
        <span className="tag tag-neutral">{t('consent.platform.placeholderTag')}</span>
        <div className="auth-legal__items">
          {text?.summary_items.length ? (
            text.summary_items.map((item, i) => <div key={i}>{item}</div>)
          ) : (
            <>
              <div>{t('consent.platform.placeholder1')}</div>
              <div>{t('consent.platform.placeholder2')}</div>
              <div>{t('consent.platform.placeholder3')}</div>
              <div>{t('consent.platform.placeholder4')}</div>
            </>
          )}
        </div>
        {text?.full_text_ref ? (
          <a
            href={text.full_text_ref}
            target="_blank"
            rel="noreferrer"
            className="auth-p--xs"
            onClick={() => {
              fullTextOpened.current = true;
            }}
          >
            {t('consent.platform.readFull')}
          </a>
        ) : (
          <span className="auth-p--xs auth-accent">
            {t('consent.platform.readFull')}
          </span>
        )}
      </div>
      <div className="auth-note">
        <T k="consent.platform.versionLabel" vars={{ version }} />
      </div>
      <div className="auth-form auth-form--gap10 auth-end">
        <PrimaryButton type="button" busy={busy} disabled={!text} onClick={() => decide('accept')}>
          {t('consent.platform.accept')}
        </PrimaryButton>
        <SecondaryButton disabled={!text || busy} onClick={() => decide('decline')}>
          {t('consent.platform.decline')}
        </SecondaryButton>
      </div>
    </AuthFrame>
  );
}

/** S4a shown · S4b copied · S4c confirmed. The code is always LTR (RTL would show 9M2T4K-CP). */
export function UserCode() {
  const { t } = useI18n();
  const { flow } = useFlow();
  const navigate = useNavigate();
  const [copied, setCopied] = useState(false);
  const [saved, setSaved] = useState(false);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState(false);
  const canCopy = typeof navigator !== 'undefined' && !!navigator.clipboard?.writeText;

  if (!flow.userCode || !flow.signupToken) return <Navigate to="/signup" replace />;
  const code = flow.userCode;
  const token = flow.signupToken;
  const [prefix, body] = spellUserCode(code);

  async function next() {
    if (!saved || busy) return;
    setBusy(true);
    setError(false);
    try {
      await api.ackUserCode(token);
      // S5 (passkey) is offered only on devices with a platform authenticator; not built yet.
      navigate('/signup/pending', { replace: true });
    } catch {
      setError(true);
    } finally {
      setBusy(false);
    }
  }

  return (
    <AuthFrame busy={busy}>
      <StepBar step={4} />
      <Title k="signup.usercode.title" />
      <p className="auth-p auth-p--sm">{t('signup.usercode.body')}</p>
      {error && <Alert>{t('auth.error.network')}</Alert>}
      <div className="auth-code">
        <bdi dir="ltr" className="auth-code__value">
          {code}
        </bdi>
        <div dir="ltr" className="auth-code__spell" aria-hidden="true">
          <span>{prefix}</span>
          <span>–</span>
          <span>{body}</span>
        </div>
        {!copied && !saved && (
          <div className="auth-code__note">
            <T k="signup.usercode.alphabetNote" vars={{ o: 'O', i: 'I' }} />
          </div>
        )}
      </div>
      {canCopy && (
        <SecondaryButton
          aria-live="polite"
          onClick={() => {
            void navigator.clipboard.writeText(code).then(() => setCopied(true));
          }}
        >
          {copied && !saved ? t('signup.usercode.copied') : t('signup.usercode.copy')}
        </SecondaryButton>
      )}
      <label className="auth-check">
        <input type="checkbox" checked={saved} onChange={(e) => setSaved(e.target.checked)} />
        <span className="auth-check__box" aria-hidden="true">
          {saved ? '✓' : ''}
        </span>
        <span>{t('signup.usercode.savedConfirm')}</span>
      </label>
      <div className="auth-end">
        <PrimaryButton type="button" busy={busy} disabled={!saved} onClick={next}>
          {t('signup.basics.next')}
        </PrimaryButton>
      </div>
    </AuthFrame>
  );
}

/** S6a: pending in-person verification. Same copy for a new person and a record claim. */
export function SignupPending() {
  const { t } = useI18n();
  const { flow } = useFlow();
  const signOut = useSignOut();
  if (!flow.userCode) return <Navigate to="/signup" replace />;
  const code = flow.userCode;

  return (
    <AuthFrame>
      <Title k="signup.pending.title" />
      <p className="auth-p">
        <T k="signup.pending.body" vars={{ brand: BRAND }} />
      </p>
      <div className="auth-group">
        <h2 className="auth-h2 auth-h2--md">{t('signup.pending.bringTitle')}</h2>
        <div>{t('signup.pending.bringCard')}</div>
        <div>
          <T k="signup.pending.bringCode" vars={{ code: <strong>{code}</strong> }} />
        </div>
      </div>
      <div className="auth-group">
        <h2 className="auth-h2 auth-h2--md">{t('signup.pending.meanwhileTitle')}</h2>
        <div className="auth-p--sm">{t('signup.pending.meanwhileBody')}</div>
      </div>
      <div className="auth-end">
        <PrimaryButton
          type="button"
          onClick={signOut}
        >
          {t('signup.pending.enter')}
        </PrimaryButton>
      </div>
    </AuthFrame>
  );
}
