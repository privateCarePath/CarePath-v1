import { useCallback, useEffect, useState } from 'react';
import { Link, useParams } from 'react-router-dom';
import { platformApi, VERIFICATION_CHECKS, type ClinicDetail, type InviteLink, type VerificationCheck } from '../../api/platform';
import { Dialog } from '../../components/admin/Dialog';
import { IconArrowBack, IconShieldCheck } from '../../components/admin/Icons';
import { InviteLinkPanel } from '../../components/admin/InviteLinkPanel';
import { PageHead } from '../../components/admin/PageHead';
import { ErrorRetry, Skeleton } from '../../components/admin/StateViews';
import { T, useI18n } from '../../i18n/I18n';
import type { MessageKey } from '../../i18n/messages';
import { codeOf, genericErrorKey } from '../../lib/apiErrors';
import { formatDate } from '../../lib/dates';
import { usePlatformSession } from '../../state/platformSession';
import { ClinicStatusTag, FirstAdminTag } from './tags';

const CHECK_LABEL: Record<VerificationCheck, MessageKey> = {
  LICENCE: 'review.check.licence',
  PHONE: 'review.check.phone',
  ADDRESS: 'review.check.address',
};
const CHECKS: MessageKey[] = VERIFICATION_CHECKS.map((c) => CHECK_LABEL[c]);
/** How the server records the checks behind a verification, in the decision's reason. */
const CHECKS_PREFIX = 'checks:';
const REASONS: MessageKey[] = ['review.reason.licence', 'review.reason.phone', 'review.reason.mismatch', 'review.reason.duplicate'];
const REASON_MAX = 2000;

type Decision = 'reject' | 'suspend' | 'reinstate' | null;

/**
 * One clinic: what was submitted, its first admin, the checks to make before verifying, the
 * decisions (verify, reject, suspend, reinstate) and their history.
 */
export function ClinicReview() {
  const { t, locale } = useI18n();
  const { guard } = usePlatformSession();
  const id = Number(useParams().id);
  const [detail, setDetail] = useState<ClinicDetail | null>(null);
  const [loadError, setLoadError] = useState<'notFound' | 'failed' | null>(null);
  const [checks, setChecks] = useState<boolean[]>([false, false, false]);
  const [decision, setDecision] = useState<Decision>(null);
  const [preset, setPreset] = useState<MessageKey | 'other' | null>(null);
  const [reason, setReason] = useState('');
  const [busy, setBusy] = useState(false);
  const [notice, setNotice] = useState<MessageKey | null>(null);
  const [link, setLink] = useState<InviteLink | null>(null);

  const load = useCallback(() => {
    setLoadError(null);
    guard(platformApi.clinic(id))
      .then(setDetail)
      .catch((err) => setLoadError(codeOf(err) === 'FACILITY_NOT_FOUND' ? 'notFound' : 'failed'));
  }, [guard, id]);

  useEffect(load, [load]);

  function openDecision(kind: Decision) {
    setPreset(null);
    setReason('');
    setNotice(null);
    setDecision(kind);
  }

  async function act(call: () => Promise<unknown>) {
    if (busy) return;
    setBusy(true);
    setNotice(null);
    try {
      await guard(call());
      setDecision(null);
      setChecks([false, false, false]);
      load();
    } catch (err) {
      setDecision(null);
      const refused: Record<string, MessageKey> = {
        FACILITY_STATE_CHANGED: 'review.stateChanged',
        VERIFICATION_CHECKS_REQUIRED: 'review.checksRequired',
        FACILITY_DETAILS_INCOMPLETE: 'review.incomplete',
      };
      const key = refused[codeOf(err)];
      if (key) {
        setNotice(key);
        load();
      } else setNotice(genericErrorKey(err));
    } finally {
      setBusy(false);
    }
  }

  async function resend() {
    if (busy) return;
    setBusy(true);
    setNotice(null);
    try {
      setLink(await guard(platformApi.reinviteFirstAdmin(id)));
    } catch (err) {
      if (codeOf(err) === 'USER_ALREADY_ACTIVE') {
        setNotice('review.joinedAlready');
        load();
      } else setNotice(genericErrorKey(err));
    } finally {
      setBusy(false);
    }
  }

  if (loadError === 'notFound') {
    return (
      <PageHead
        above={<BackLink />}
        title={t('review.notFound')}
      />
    );
  }
  if (loadError === 'failed') return <><PageHead above={<BackLink />} title="" /><ErrorRetry onRetry={load} /></>;
  if (!detail) return <><PageHead above={<BackLink />} title="" /><Skeleton rows={5} /></>;

  const { clinic, firstAdmin, history } = detail;
  const rejectReason = preset === 'other' ? reason.trim() : preset ? t(preset) : '';
  const allChecked = checks.every(Boolean);
  const incomplete = !clinic.licenseNumber || !clinic.phone;
  const canResend = firstAdmin !== null && firstAdmin.status !== 'JOINED' && firstAdmin.status !== 'NONE';

  const actions =
    clinic.status === 'PENDING' ? (
      <>
        <button type="button" className="btn btn-danger-outline" disabled={busy} onClick={() => openDecision('reject')}>
          {t('review.reject')}
        </button>
        <button
          type="button"
          className="btn btn-primary"
          disabled={busy || !allChecked || incomplete}
          aria-busy={busy || undefined}
          onClick={() => void act(() => platformApi.verify(id, VERIFICATION_CHECKS))}
        >
          <IconShieldCheck />
          {t('review.verify')}
        </button>
      </>
    ) : clinic.status === 'VERIFIED' ? (
      <button type="button" className="btn btn-danger-outline" disabled={busy} onClick={() => openDecision('suspend')}>
        {t('review.suspend')}
      </button>
    ) : clinic.status === 'SUSPENDED' ? (
      <button type="button" className="btn btn-primary" disabled={busy} onClick={() => openDecision('reinstate')}>
        {t('review.reinstate')}
      </button>
    ) : null;

  const value = (v: string | null, ltr = false) =>
    v ? (ltr ? <bdi dir="ltr" className="num">{v}</bdi> : v) : <span className="text-muted">{t('platform.notGiven')}</span>;

  return (
    <>
      <PageHead
        above={<BackLink />}
        title={clinic.name}
        meta={<ClinicStatusTag status={clinic.status} />}
        intro={<T k="review.meta" vars={{ type: t(`platform.type.${clinic.type}`), id: clinic.id }} />}
        action={actions}
      />
      {notice && (
        <p className="form-error review-notice" role="alert">
          {t(notice)}
        </p>
      )}
      {clinic.status === 'REJECTED' && clinic.rejectionReason && (
        <p className="notice notice-warn">
          <T k="review.rejectedBecause" vars={{ reason: clinic.rejectionReason }} />
        </p>
      )}

      <div className="review-layout">
        <div>
          <section aria-labelledby="submitted-title">
            <h2 id="submitted-title" className="review-section-title">
              {t('review.submitted')}
            </h2>
            <dl className="detail-grid">
              <dt>{t('platform.add.type')}</dt>
              <dd>{t(`platform.type.${clinic.type}`)}</dd>
              <dt>{t('platform.add.name')}</dt>
              <dd>{clinic.name}</dd>
              <dt>{t('platform.add.address')}</dt>
              <dd>{value(clinic.address)}</dd>
              <dt>{t('platform.add.phone')}</dt>
              <dd>{value(clinic.phone, true)}</dd>
              <dt>{t('platform.add.licence')}</dt>
              <dd>{value(clinic.licenseNumber, true)}</dd>
              <dt>{t('platform.col.added')}</dt>
              <dd>{formatDate(clinic.createdAt, locale)}</dd>
            </dl>
          </section>

          <section aria-labelledby="admin-title" className="review-block">
            <h2 id="admin-title" className="review-section-title">
              {t('review.firstAdmin')}
            </h2>
            {firstAdmin ? (
              <dl className="detail-grid">
                <dt>{t('platform.add.adminName')}</dt>
                <dd>{firstAdmin.fullName}</dd>
                <dt>{t('platform.add.adminEmail')}</dt>
                <dd>
                  <bdi dir="ltr">{firstAdmin.email}</bdi>
                </dd>
                <dt>{t('platform.col.firstAdmin')}</dt>
                <dd className="admin-status">
                  <FirstAdminTag status={firstAdmin.status} />
                  {firstAdmin.inviteExpiresAt && (
                    <span className="text-muted">
                      {' · '}
                      <T k="review.inviteUntil" vars={{ date: formatDate(firstAdmin.inviteExpiresAt, locale) }} />
                    </span>
                  )}
                </dd>
              </dl>
            ) : (
              <p className="text-muted">{t('platform.admin.NONE')}</p>
            )}
            {canResend && (
              <div className="review-resend">
                <button type="button" className="btn btn-secondary" disabled={busy} onClick={() => void resend()}>
                  {t('review.resend')}
                </button>
                <span className="field-hint">{t('review.resendNote')}</span>
              </div>
            )}
          </section>

          {clinic.status === 'PENDING' && (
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
                        checked={checks[i]}
                        onChange={(e) => setChecks((c) => c.map((v, j) => (j === i ? e.target.checked : v)))}
                      />
                      {t(key)}
                    </label>
                  </li>
                ))}
              </ul>
              <p className="field-hint">{t('review.checkHint')}</p>
              {incomplete && <p className="notice notice-warn">{t('review.incomplete')}</p>}
            </section>
          )}
        </div>

        <aside className="panel" aria-labelledby="history-title">
          <h2 id="history-title" className="panel-title">
            {t('review.history')}
          </h2>
          {history.length === 0 ? (
            <p className="text-muted">{t('review.historyEmpty')}</p>
          ) : (
            <ul className="history" aria-labelledby="history-title">
              {history.map((h, i) => (
                <li key={i}>
                  <strong>{historyLabel(h.action, t)}</strong>
                  {h.reason && <span> — {historyReason(h.reason, t, locale)}</span>}
                  <span className="history-when">{formatDate(h.at, locale)}</span>
                </li>
              ))}
            </ul>
          )}
        </aside>
      </div>

      <Dialog open={decision === 'reject'} onClose={() => setDecision(null)} busy={busy} title={t('review.rejectTitle')}>
        <p className="dialog-body">{t('review.rejectBody')}</p>
        <fieldset className="reasons">
          <legend>{t('review.reasons')}</legend>
          {REASONS.map((key) => (
            <label key={key} className="check">
              <input type="radio" name="reject-reason" checked={preset === key} onChange={() => setPreset(key)} />
              {t(key)}
            </label>
          ))}
          <label className="check">
            <input type="radio" name="reject-reason" checked={preset === 'other'} onChange={() => setPreset('other')} />
            {t('review.reason.other')}
          </label>
        </fieldset>
        {preset === 'other' && (
          <label className="field">
            <span className="field-label">{t('review.reasonLabel')}</span>
            <textarea className="input" value={reason} maxLength={REASON_MAX} onChange={(e) => setReason(e.target.value)} />
          </label>
        )}
        <div className="dialog-actions">
          <button type="button" className="btn btn-secondary" disabled={busy} onClick={() => setDecision(null)}>
            {t('admin.cancel')}
          </button>
          <button
            type="button"
            className="btn btn-danger"
            disabled={busy || !rejectReason}
            aria-busy={busy || undefined}
            onClick={() => void act(() => platformApi.reject(id, rejectReason))}
          >
            {t('review.reject')}
          </button>
        </div>
      </Dialog>

      <Dialog open={decision === 'suspend'} onClose={() => setDecision(null)} busy={busy} title={t('review.suspendTitle')}>
        <p className="dialog-body">{t('review.suspendBody')}</p>
        <label className="field">
          <span className="field-label">{t('review.suspendReason')}</span>
          <textarea className="input" value={reason} maxLength={REASON_MAX} onChange={(e) => setReason(e.target.value)} />
        </label>
        <div className="dialog-actions">
          <button type="button" className="btn btn-secondary" disabled={busy} onClick={() => setDecision(null)}>
            {t('admin.cancel')}
          </button>
          <button
            type="button"
            className="btn btn-danger"
            disabled={busy}
            aria-busy={busy || undefined}
            onClick={() => void act(() => platformApi.suspend(id, reason))}
          >
            {t('review.suspend')}
          </button>
        </div>
      </Dialog>

      <Dialog open={decision === 'reinstate'} onClose={() => setDecision(null)} busy={busy} title={t('review.reinstateTitle')}>
        <p className="dialog-body">{t('review.reinstateBody')}</p>
        <div className="dialog-actions">
          <button type="button" className="btn btn-secondary" disabled={busy} onClick={() => setDecision(null)}>
            {t('admin.cancel')}
          </button>
          <button
            type="button"
            className="btn btn-primary"
            disabled={busy}
            aria-busy={busy || undefined}
            onClick={() => void act(() => platformApi.verify(id))}
          >
            {t('review.reinstate')}
          </button>
        </div>
      </Dialog>

      <Dialog
        open={link !== null}
        onClose={() => {
          setLink(null);
          load();
        }}
        title={t('admin.invite.title')}
        variant="sheet"
      >
        {link && (
          <>
            {clinic.status !== 'VERIFIED' && (
              <div className="notice notice-warn">
                <p>{t('platform.add.afterVerify')}</p>
              </div>
            )}
            <InviteLinkPanel
              link={link}
              clinicName={clinic.name}
              showTitle={false}
              onClose={() => {
                setLink(null);
                load();
              }}
            />
          </>
        )}
      </Dialog>
    </>
  );
}

/** A decision's reason; the checks recorded with a verification read as the checklist's own labels. */
function historyReason(reason: string, t: (k: MessageKey) => string, locale: string): string {
  if (!reason.startsWith(CHECKS_PREFIX)) return reason;
  return reason
    .slice(CHECKS_PREFIX.length)
    .split(',')
    .map((code) => (code in CHECK_LABEL ? t(CHECK_LABEL[code as VerificationCheck]) : code))
    .join(locale === 'ar' ? '، ' : ', ');
}

function historyLabel(action: string, t: (k: MessageKey) => string): string {
  switch (action) {
    case 'ONBOARD':
    case 'VERIFY':
    case 'REJECT':
    case 'SUSPEND':
    case 'REINVITE':
      return t(`review.action.${action}`);
    default:
      return action;
  }
}

function BackLink() {
  const { t } = useI18n();
  return (
    <Link to="/platform" className="back-link">
      <IconArrowBack />
      {t('review.back')}
    </Link>
  );
}
