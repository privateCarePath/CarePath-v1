import { useCallback, useEffect, useId, useRef, useState } from 'react';
import { Link, useParams } from 'react-router-dom';
import { platformDoctorsApi, type DoctorAction, type DoctorRequest } from '../../api/platformDoctors';
import { Dialog } from '../../components/admin/Dialog';
import { IconArrowBack, IconShieldCheck } from '../../components/admin/Icons';
import { PageHead } from '../../components/admin/PageHead';
import { ErrorRetry, Skeleton } from '../../components/admin/StateViews';
import { T, useI18n } from '../../i18n/I18n';
import type { MessageKey } from '../../i18n/messages';
import { codeOf, genericErrorKey } from '../../lib/apiErrors';
import { formatDate } from '../../lib/dates';
import { usePlatformSession } from '../../state/platformSession';
import { LicenceStateTag } from './tags';

/** The doctors' syndicate's own search by name and specialty. It holds nothing about the doctor. */
const SYNDICATE_SEARCH = 'https://www.ems.org.eg/services/inquiry?type=specialties';
const REASON_MAX = 500;
const NOTHING_TICKED = [false, false];
const CHECKS: MessageKey[] = ['doctor.check.REGISTER', 'doctor.check.CARD'];
/** How the server records the ticks behind a verification, in the decision's reason. */
const CHECKS_PREFIX = 'checks:';

const ACTION: Record<DoctorAction, MessageKey> = {
  SENT: 'doctor.history.sent',
  DOCTOR_VERIFY: 'doctors.status.VERIFIED',
  DOCTOR_REJECT: 'doctors.status.REJECTED',
  DOCTOR_WITHDRAW: 'doctors.status.WITHDRAWN',
};

type Decision = 'reject' | 'withdraw';

export function DoctorReview() {
  const { id } = useParams();
  // Its own page for each request: the same number elsewhere links from one to the next.
  return <Review key={id} id={Number(id)} />;
}

/**
 * One licence request: who sent it, where to check them, the two ticks before verifying, and what was
 * decided before. A decision counts only while this very number still waits (LIC-9).
 */
function Review({ id }: { id: number }) {
  const { t, locale } = useI18n();
  const { guard, refreshDoctorsWaiting } = usePlatformSession();
  const real = Number.isSafeInteger(id) && id > 0;
  const status = useRef<HTMLSpanElement>(null);
  const [doctor, setDoctor] = useState<DoctorRequest | null>(null);
  const [loadError, setLoadError] = useState<'notFound' | 'failed' | null>(real ? null : 'notFound');
  const [ticks, setTicks] = useState(NOTHING_TICKED);
  const [decision, setDecision] = useState<Decision | null>(null);
  const [busy, setBusy] = useState(false);
  const [notice, setNotice] = useState<MessageKey | null>(null);
  const [copied, setCopied] = useState<'done' | 'failed' | null>(null);
  /** The button that decided is gone: focus goes to the new state. */
  const [decided, setDecided] = useState(0);

  const load = useCallback(() => {
    setLoadError(null);
    guard(platformDoctorsApi.doctor(id))
      .then(setDoctor)
      .catch((err) => setLoadError(codeOf(err) === 'LICENCE_NOT_FOUND' ? 'notFound' : 'failed'));
  }, [guard, id]);
  useEffect(() => {
    if (real) load();
  }, [real, load]);

  useEffect(() => {
    if (decided) status.current?.focus();
  }, [decided]);

  /** The error to show where the decision was made, or null when it is over. */
  async function act(call: () => Promise<DoctorRequest>): Promise<MessageKey | null> {
    setBusy(true);
    setNotice(null);
    try {
      setDoctor(await guard(call()));
      setDecision(null);
      setTicks(NOTHING_TICKED);
      setDecided((n) => n + 1);
      void refreshDoctorsWaiting();
      return null;
    } catch (err) {
      if (codeOf(err) !== 'LICENCE_CHANGED') return genericErrorKey(err);
      // What was ticked was about the request as it stood before.
      setDecision(null);
      setTicks(NOTHING_TICKED);
      setNotice('doctor.changed');
      load();
      void refreshDoctorsWaiting();
      return null;
    } finally {
      setBusy(false);
    }
  }

  async function verify() {
    if (busy) return;
    const failed = await act(() => platformDoctorsApi.verify(id));
    if (failed) setNotice(failed);
  }

  async function copy(number: string) {
    setCopied(null);
    try {
      await navigator.clipboard.writeText(number);
      setCopied('done');
    } catch {
      setCopied('failed');
    }
  }

  if (loadError === 'notFound') return <PageHead above={<BackLink />} title={t('doctor.notFound')} />;
  if (loadError === 'failed') return <><PageHead above={<BackLink />} title="" /><ErrorRetry onRetry={load} /></>;
  if (!doctor) return <><PageHead above={<BackLink />} title="" /><Skeleton rows={5} /></>;

  const { clinic, history } = doctor;
  const open = (kind: Decision) => {
    setNotice(null);
    setDecision(kind);
  };
  const actions =
    doctor.state === 'PENDING' ? (
      <>
        <button type="button" className="btn btn-danger-outline" disabled={busy} onClick={() => open('reject')}>
          {t('doctor.reject')}
        </button>
        <button
          type="button"
          className="btn btn-primary"
          disabled={busy || !ticks.every(Boolean)}
          aria-busy={busy || undefined}
          onClick={() => void verify()}
        >
          <IconShieldCheck />
          {t('doctor.verify')}
        </button>
      </>
    ) : doctor.state === 'VERIFIED' ? (
      <button type="button" className="btn btn-danger-outline" disabled={busy} onClick={() => open('withdraw')}>
        {t('doctor.withdraw')}
      </button>
    ) : null;

  const reasonText = (reason: string) =>
    reason.startsWith(CHECKS_PREFIX) ? (
      reason
        .slice(CHECKS_PREFIX.length)
        .split(',')
        .map((code) => t(`doctor.check.${code}` as MessageKey))
        .join(locale === 'ar' ? '، ' : ', ')
    ) : (
      <bdi>{reason}</bdi>
    );

  return (
    <>
      <PageHead
        above={<BackLink />}
        title={<bdi>{doctor.fullName}</bdi>}
        meta={
          <span ref={status} tabIndex={-1}>
            <LicenceStateTag state={doctor.state} />
          </span>
        }
        action={actions}
      />
      {notice && (
        <p className="form-error review-notice" role="alert">
          {t(notice)}
        </p>
      )}
      {doctor.state === 'REPLACED' && (
        <div className="notice notice-warn review-notice">
          <p>{t('doctor.replaced')}</p>
        </div>
      )}
      {doctor.sameNumber.length > 0 && (
        <div className="notice notice-warn review-notice">
          <div>
            {doctor.sameNumber.map((other) => (
              <p key={other.id}>
                <T
                  k="doctor.sameNumber"
                  vars={{
                    name: (
                      <Link to={`/platform/doctors/${other.id}`}>
                        <bdi>{other.fullName}</bdi>
                      </Link>
                    ),
                    clinic: <bdi>{other.clinicName}</bdi>,
                    status: <bdi>{t(`doctors.status.${other.status}`)}</bdi>,
                  }}
                />
              </p>
            ))}
          </div>
        </div>
      )}

      <div className="review-layout">
        <div>
          <section aria-labelledby="doctor-title">
            <h2 id="doctor-title" className="review-section-title">
              {t('doctor.sentBy')}
            </h2>
            <dl className="detail-grid">
              <dt>{t('platform.col.clinic')}</dt>
              <dd>
                <T
                  k={clinic.phone ? 'doctor.clinicWithPhone' : 'doctor.clinic'}
                  vars={{
                    clinic: (
                      <Link to={`/platform/clinics/${clinic.id}`}>
                        <bdi>{clinic.name}</bdi>
                      </Link>
                    ),
                    status: <bdi>{t(`platform.status.${clinic.status}`)}</bdi>,
                    phone: clinic.phone,
                  }}
                />
              </dd>
              <dt>{t('platform.add.adminEmail')}</dt>
              <dd>
                <bdi dir="ltr">{doctor.email}</bdi>
              </dd>
              <dt>{t('doctors.col.specialty')}</dt>
              <dd>{doctor.specialty ? <bdi>{doctor.specialty}</bdi> : <span className="text-muted">{t('platform.notGiven')}</span>}</dd>
              <dt>{t('licence.syndicate')}</dt>
              <dd>{t(`syndicate.${doctor.syndicate}`)}</dd>
              <dt>{t('licence.number')}</dt>
              <dd className="doctor-number">
                <bdi dir="ltr">{doctor.number}</bdi>
                <button type="button" className="btn btn-secondary" onClick={() => void copy(doctor.number)}>
                  {t('doctor.copy')}
                </button>
                <span role="status" className="text-muted">
                  {copied && t(copied === 'done' ? 'doctor.copied' : 'doctor.copyFailed')}
                </span>
              </dd>
              <dt>{t('doctors.col.sent')}</dt>
              <dd>{formatDate(doctor.sentAt, locale)}</dd>
            </dl>
            {doctor.syndicate === 'DOCTORS' && (
              <a className="btn btn-secondary doctor-search" href={SYNDICATE_SEARCH} target="_blank" rel="noopener noreferrer">
                {t('doctor.search')}
              </a>
            )}
          </section>

          {doctor.state === 'PENDING' && (
            <section aria-labelledby="checks-title" className="review-block panel">
              <h2 id="checks-title" className="review-section-title">
                {t('review.checklist')}
              </h2>
              <ul className="checklist">
                {CHECKS.map((key, i) => (
                  <li key={key}>
                    <label className="check">
                      <input
                        type="checkbox"
                        checked={ticks[i]}
                        onChange={(e) => setTicks((now) => now.map((v, j) => (j === i ? e.target.checked : v)))}
                      />
                      {t(key)}
                    </label>
                  </li>
                ))}
              </ul>
              <p className="field-hint">{t('review.checkHint')}</p>
            </section>
          )}
        </div>

        <aside className="panel" aria-labelledby="history-title">
          <h2 id="history-title" className="panel-title">
            {t('review.history')}
          </h2>
          <ul className="history" aria-labelledby="history-title">
            {history.map((h, i) => (
              <li key={i}>
                <strong>{t(ACTION[h.action])}</strong>
                {h.reason && <span> — {reasonText(h.reason)}</span>}
                <span className="history-when">
                  {t(`syndicate.${h.syndicate}`)} <bdi dir="ltr">{h.number}</bdi> · {formatDate(h.at, locale)}
                </span>
              </li>
            ))}
          </ul>
        </aside>
      </div>

      {decision && (
        <ReasonDialog
          kind={decision}
          busy={busy}
          onClose={() => setDecision(null)}
          onDecide={(reason) => act(() => platformDoctorsApi[decision](id, reason))}
        />
      )}
    </>
  );
}

/** Why, in words the doctor will read. They stay when the answer doesn't come. */
function ReasonDialog({ kind, busy, onClose, onDecide }: {
  kind: Decision;
  busy: boolean;
  onClose: () => void;
  onDecide: (reason: string) => Promise<MessageKey | null>;
}) {
  const { t } = useI18n();
  const hint = useId();
  const [reason, setReason] = useState('');
  const [error, setError] = useState<MessageKey | null>(null);

  async function confirm() {
    if (busy) return;
    setError(null);
    setError(await onDecide(reason.trim()));
  }

  return (
    <Dialog open onClose={onClose} busy={busy} title={t(`doctor.${kind}Title`)}>
      <p className="dialog-body">{t(`doctor.${kind}Body`)}</p>
      <label className="field">
        <span className="field-label">{t('review.reasonLabel')}</span>
        <textarea
          className="input"
          value={reason}
          maxLength={REASON_MAX}
          readOnly={busy}
          aria-describedby={hint}
          onChange={(e) => setReason(e.target.value)}
        />
      </label>
      <p id={hint} className="field-hint">
        {t('doctor.reasonHint')}
      </p>
      {error && (
        <p className="form-error" role="alert">
          {t(error)}
        </p>
      )}
      <div className="dialog-actions">
        <button type="button" className="btn btn-secondary" disabled={busy} onClick={onClose}>
          {t('admin.cancel')}
        </button>
        <button
          type="button"
          className="btn btn-danger"
          disabled={!reason.trim()}
          aria-busy={busy || undefined}
          onClick={() => void confirm()}
        >
          {t(`doctor.${kind}`)}
        </button>
      </div>
    </Dialog>
  );
}

function BackLink() {
  const { t } = useI18n();
  return (
    <Link to="/platform/doctors" className="back-link">
      <IconArrowBack />
      {t('doctor.back')}
    </Link>
  );
}
