import { Fragment, useEffect, useRef, useState, type Dispatch, type ReactNode, type SetStateAction } from 'react';
import { useLocation, useNavigate } from 'react-router-dom';
import { ApiError } from '../../api/http';
import { portalSharesApi, type PortalShare as Share, type ShareOffer } from '../../api/portalShares';
import { ErrorRetry, Skeleton } from '../../components/admin/StateViews';
import { Alert, AuthFrame, BrandBar, ButtonLink, PrimaryButton, SecondaryButton, Title } from '../../components/auth';
import { useI18n } from '../../i18n/I18n';
import type { MessageKey } from '../../i18n/messages';
import { Words } from '../../i18n/Words';
import { codeOf } from '../../lib/apiErrors';
import { formatDateTime } from '../../lib/dates';
import { readLinkToken } from '../../lib/linkToken';
import { usePortalSession } from '../../state/portalSession';
import { PortalSignIn } from './PortalSignIn';

/**
 * The page behind a doctor's code (D32): who asks, for which clinics, until when, and "I agree" or "No". The token is
 * read from the fragment, cleared from the address bar, and kept only in memory. A patient who isn't signed in does
 * so here, and goes on with the same code.
 */
export function PortalShare() {
  const location = useLocation();
  const navigate = useNavigate();
  const [code, setCode] = useState(() => readLinkToken(location.hash));

  useEffect(() => {
    if (!location.hash) return;
    // On arrival, or when another code is opened in this tab.
    const next = readLinkToken(location.hash);
    if (next) setCode(next);
    navigate({ pathname: location.pathname, search: location.search }, { replace: true });
  }, [location.hash]);

  if (!code) return <End title="portal.share.missingTitle" body={<Say k="portal.share.missing" />} />;
  // Keyed, so nothing about one request carries over to another.
  return <Request key={code} code={code} />;
}

type Outcome = { is: 'agreed'; share: Share } | { is: 'refused' | 'refusalUnknown' | 'unknown' | 'invalid' };

function Request({ code }: { code: string }) {
  const { t, locale } = useI18n();
  const navigate = useNavigate();
  const { signedIn, restoring, restore, signOut } = usePortalSession();
  const [outcome, setOutcome] = useState<Outcome | null>(null);
  /** The clinics whose tick was taken away: kept when the page is read again, and through a second sign-in. */
  const [without, setWithout] = useState<ReadonlySet<number>>(new Set());
  useEffect(restore, [restore]);

  /** It may be someone else's phone. */
  const leave = (
    <SecondaryButton
      onClick={() => {
        signOut();
        navigate('/portal/login', { replace: true });
      }}
    >
      {t('admin.signOut')}
    </SecondaryButton>
  );
  const check = <ButtonLink to="/portal/sharing">{t('portal.share.check')}</ButtonLink>;

  if (outcome?.is === 'agreed') {
    const { doctorName, until } = outcome.share;
    return (
      <End
        title="portal.share.agreedTitle"
        body={<Words k="portal.share.agreed" names={{ doctor: doctorName, date: formatDateTime(until, locale) }} />}
      >
        {check}
        {leave}
      </End>
    );
  }
  if (outcome?.is === 'refused' || outcome?.is === 'refusalUnknown') {
    // Another yes may stand: an older one to this doctor, or one to the same code in another tab.
    return (
      <End title="portal.share.refusedTitle" body={<Say k={`portal.share.${outcome.is}`} />}>
        {check}
        {leave}
      </End>
    );
  }
  if (outcome?.is === 'unknown') {
    return (
      <End title="portal.share.unknownTitle" body={<Say k="portal.share.unknown" />}>
        {check}
      </End>
    );
  }
  if (restoring) return <Waiting />;
  if (!signedIn) return <PortalSignIn title="portal.share.signInTitle" intro={t('portal.share.signInIntro')} />;
  if (outcome?.is === 'invalid') {
    // Perhaps another person's account is open on this phone. The code still works for the one it was made for.
    return (
      <End title="portal.share.invalidTitle" body={<Say k="portal.share.invalid" />}>
        <SecondaryButton
          onClick={() => {
            setOutcome(null);
            setWithout(new Set());
            signOut();
          }}
        >
          {t('portal.share.otherAccount')}
        </SecondaryButton>
      </End>
    );
  }
  return <Question code={code} without={without} setWithout={setWithout} onOutcome={setOutcome} leave={leave} />;
}

type Load = { state: 'loading' } | { state: 'failed'; why: MessageKey } | { state: 'ready'; offer: ShareOffer };

/** True when the server may have saved the answer: no answer came back, or not its own, or only a part. */
const unsure = (err: unknown) => !(err instanceof ApiError) || err.status === 0 || err.status >= 500;

interface QuestionProps {
  code: string;
  without: ReadonlySet<number>;
  setWithout: Dispatch<SetStateAction<ReadonlySet<number>>>;
  onOutcome: (outcome: Outcome) => void;
  leave: ReactNode;
}

function Question({ code, without, setWithout, onOutcome, leave }: QuestionProps) {
  const { t, locale } = useI18n();
  const { guard } = usePortalSession();
  const [load, setLoad] = useState<Load>({ state: 'loading' });
  const [attempt, setAttempt] = useState(0);
  const [notice, setNotice] = useState<MessageKey | null>(null);
  const [busy, setBusy] = useState(false);
  /** A second press in the same moment comes before the page shows that it is busy. */
  const answering = useRef(false);

  useEffect(() => {
    let current = true;
    setLoad({ state: 'loading' });
    guard(() => portalSharesApi.open(code, locale)).then(
      (offer) => current && setLoad({ state: 'ready', offer }),
      (err: unknown) => {
        if (!current) return;
        if (err instanceof ApiError && (err.status === 400 || err.status === 404)) onOutcome({ is: 'invalid' });
        else setLoad({ state: 'failed', why: codeOf(err) === 'RATE_LIMITED' ? 'portal.error.wait' : 'admin.loadError' });
      },
    );
    return () => {
      current = false;
    };
  }, [code, locale, guard, attempt, onOutcome]);

  if (load.state === 'loading') return <Waiting />;
  if (load.state === 'failed') {
    return (
      <AuthFrame>
        <BrandBar />
        <ErrorRetry message={t(load.why)} onRetry={() => setAttempt((n) => n + 1)} />
      </AuthFrame>
    );
  }

  const { offer } = load;
  if (offer.clinics.length === 0) {
    return (
      <End title="portal.share.nothingTitle" body={<Say k="portal.share.nothing" />}>
        {leave}
      </End>
    );
  }
  const chosen = offer.clinics.filter((clinic) => !without.has(clinic.id)).map((clinic) => clinic.id);

  const answer = async (send: () => Promise<Outcome>) => {
    if (answering.current) return;
    answering.current = true;
    setBusy(true);
    setNotice(null);
    try {
      onOutcome(await send());
    } finally {
      answering.current = false;
      setBusy(false);
    }
  };
  const readAgain = (why: MessageKey) => {
    setNotice(why);
    setAttempt((n) => n + 1);
  };
  const agree = () =>
    answer(async () => ({ is: 'agreed', share: await guard(() => portalSharesApi.agree(code, chosen, offer.consent)) })).catch(
      (err: unknown) => {
        if (unsure(err)) onOutcome({ is: 'unknown' });
        else if (codeOf(err) === 'RECORD_SHARE_TEXT_CHANGED') readAgain('portal.share.textChanged');
        else if (codeOf(err) === 'RECORD_SHARE_CLINICS_CHANGED') readAgain('portal.share.clinicsChanged');
        else if (codeOf(err) === 'RATE_LIMITED') setNotice('portal.error.wait');
        // A session that ended shows the sign-in, and then this page again. One that couldn't be renewed stays here.
        else if ((err as ApiError).status === 401) setNotice('admin.error.generic');
        else onOutcome({ is: 'invalid' });
      },
    );
  // Only a "no" that the server saved may say that nothing was shared.
  const refuse = () =>
    answer(() =>
      guard(() => portalSharesApi.refuse(code)).then(
        () => ({ is: 'refused' }) as const,
        () => ({ is: 'refusalUnknown' }) as const,
      ),
    );

  const toggle = (id: number) =>
    setWithout((now) => {
      const next = new Set(now);
      if (!next.delete(id)) next.add(id);
      return next;
    });

  return (
    <AuthFrame busy={busy}>
      <BrandBar />
      {offer.trial && (
        <p>
          <span className="tag tag-accent-2">{t('share.trial')}</span>
        </p>
      )}
      <h1 className="auth-title">
        <Words k="portal.share.title" names={{ doctor: offer.doctorName, clinic: offer.clinic }} />
      </h1>
      {offer.doctorSpecialty && (
        <p className="auth-p">
          <bdi>{offer.doctorSpecialty}</bdi>
        </p>
      )}
      {notice && <Alert>{t(notice)}</Alert>}
      {offer.sharedNow && (
        <p className="share-now" role="note">
          <Words
            k="portal.share.now"
            names={{ clinics: <Names of={offer.sharedNow.clinics} />, date: formatDateTime(offer.sharedNow.until, locale) }}
          />
        </p>
      )}
      <fieldset className="share-clinics" disabled={busy}>
        <legend>{t('portal.share.clinics')}</legend>
        {offer.clinics.map((clinic) => (
          <label key={clinic.id} className="auth-check">
            <input type="checkbox" checked={!without.has(clinic.id)} onChange={() => toggle(clinic.id)} />
            <span className="auth-check__box" aria-hidden="true">
              ✓
            </span>
            <span>
              <bdi>{clinic.name}</bdi>
            </span>
          </label>
        ))}
      </fieldset>
      <p className="auth-p">{t('portal.share.what')}</p>
      <p className="auth-p">{t('portal.share.until', { date: formatDateTime(offer.shareUntil, locale) })}</p>
      <div className="share-consent" role="group" aria-label={t('portal.share.consent')}>
        {offer.consent.version.startsWith('draft') && (
          <p>
            <span className="tag tag-outline">{t('portal.share.draft')}</span>
          </p>
        )}
        <p>{offer.consent.text}</p>
      </div>
      <p className="share-warning">{t('portal.share.warning')}</p>
      <div className="auth-form">
        {chosen.length === 0 && (
          <p className="auth-help auth-help--error" role="status">
            {t('portal.share.pickOne')}
          </p>
        )}
        <PrimaryButton type="button" busy={busy} disabled={chosen.length === 0} onClick={() => void agree()}>
          {t(busy ? 'portal.share.agreeing' : 'portal.share.agree')}
        </PrimaryButton>
        <SecondaryButton disabled={busy} onClick={() => void refuse()}>
          {t('portal.share.no')}
        </SecondaryButton>
        <p className="auth-note">{t('portal.share.quiet')}</p>
      </div>
    </AuthFrame>
  );
}

function Waiting() {
  return (
    <AuthFrame>
      <BrandBar />
      <Skeleton rows={2} />
    </AuthFrame>
  );
}

/** Each in its own direction. */
function Names({ of }: { of: string[] }) {
  return of.map((name, i) => (
    <Fragment key={i}>
      {i > 0 && ' · '}
      <bdi>{name}</bdi>
    </Fragment>
  ));
}

function Say({ k }: { k: MessageKey }) {
  return <>{useI18n().t(k)}</>;
}

/** Where the page stops: what happened, and what can be done next. */
function End({ title, body, children }: { title: MessageKey; body: ReactNode; children?: ReactNode }) {
  return (
    <AuthFrame>
      <BrandBar />
      <Title k={title} focus />
      <p className="auth-p" role="status">
        {body}
      </p>
      {children && <div className="auth-form">{children}</div>}
    </AuthFrame>
  );
}
