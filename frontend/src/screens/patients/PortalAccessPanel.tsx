import { useCallback, useEffect, useState } from 'react';
import { portalAccessApi, type PortalAccessStatus } from '../../api/portalAccess';
import { ErrorRetry, Skeleton } from '../../components/admin/StateViews';
import { useI18n } from '../../i18n/I18n';
import { formatDate, formatDateTime } from '../../lib/dates';
import { useStaffSession } from '../../state/staffSession';
import { CheckCardDialog } from './CheckCardDialog';
import { GiveLinkDialog } from './GiveLinkDialog';
import { RemoveAccessDialog } from './RemoveAccessDialog';
import { useAuthLost } from './shared';

type Load = { state: 'loading' } | { state: 'failed' } | { state: 'ready'; status: PortalAccessStatus };

/** The panel of a file without an ID: there is no card to check and nobody to give a link to yet. */
export function PortalAwaitsId() {
  const { t } = useI18n();
  return (
    <section className="panel" aria-labelledby="patient-portal-title">
      <h2 id="patient-portal-title" className="panel-title">
        {t('patients.portal.title')}
      </h2>
      <p className="portal-state">{t('patients.noId.portal')}</p>
    </section>
  );
}

/**
 * Whether the patient's ID was checked, and whether they can sign in to see this clinic's visits.
 * Everyone who opens the file sees it. Reception and administrators check the ID card; while that
 * check is good, a doctor with a verified licence gives the link; administrators remove access. A passport patient has no card
 * to check, so no link. It says nothing about the patient's access at other clinics.
 */
export function PortalAccessPanel({ patientId, hasIdCard }: { patientId: number; hasIdCard: boolean }) {
  const { t, locale } = useI18n();
  const { staffTypes, doctorBlocked } = useStaffSession();
  const onAuthLost = useAuthLost();
  const [load, setLoad] = useState<Load>({ state: 'loading' });
  const [open, setOpen] = useState<'check' | 'give' | 'remove' | null>(null);
  const isAdmin = staffTypes.includes('ADMIN');
  const givesLinks = staffTypes.includes('DOCTOR') && !doctorBlocked;
  const canCheck = hasIdCard && (isAdmin || staffTypes.includes('RECEPTIONIST'));

  const fetchStatus = useCallback(async () => {
    setLoad({ state: 'loading' });
    try {
      setLoad({ state: 'ready', status: await portalAccessApi.status(patientId) });
    } catch (err) {
      if (onAuthLost(err)) return;
      setLoad({ state: 'failed' });
    }
  }, [patientId, onAuthLost]);

  useEffect(() => {
    void fetchStatus();
  }, [fetchStatus]);

  /** Any attempt may have changed the panel: a wrong card ends the last check, a new link the last link. */
  const closed = (changed: boolean) => {
    setOpen(null);
    if (changed) void fetchStatus();
  };

  let body;
  if (load.state === 'loading') body = <Skeleton rows={1} />;
  else if (load.state === 'failed') body = <ErrorRetry onRetry={() => void fetchStatus()} />;
  else {
    const s = load.status;
    const expiry = s.setupLinkExpiresAt;
    const checkedUntil = s.cardCheckedUntil !== null && new Date(s.cardCheckedUntil).getTime() > Date.now() ? s.cardCheckedUntil : null;
    const canGive = hasIdCard && givesLinks && checkedUntil !== null;
    const canRemove = isAdmin && s.access !== 'NONE';
    const line =
      s.access === 'LINKED' ? (
        t('patients.portal.active')
      ) : s.access === 'SETUP_LINK_GIVEN' && expiry ? (
        t(new Date(expiry).getTime() > Date.now() ? 'patients.portal.linkGiven' : 'patients.portal.linkExpired', {
          date: formatDate(expiry, locale),
        })
      ) : (
        t('patients.portal.none')
      );
    body = (
      <>
        <p className="portal-badge">
          {s.identityVerified ? (
            <span className="tag-status tag-status-ok">
              {t('patients.portal.verified')}
              {s.identityVerifiedClinic && (
                <>
                  {' · '}
                  <bdi>{s.identityVerifiedClinic}</bdi>
                </>
              )}
              {s.identityVerifiedAt && (
                <>
                  {' · '}
                  <bdi>{formatDate(s.identityVerifiedAt, locale)}</bdi>
                </>
              )}
            </span>
          ) : (
            <span className="tag-status tag-status-muted">{t('patients.portal.notVerified')}</span>
          )}
        </p>
        <p className="portal-state">{line}</p>
        {hasIdCard && checkedUntil !== null && (
          <p className="portal-card text-muted">{t('patients.portal.cardGood', { date: formatDateTime(checkedUntil, locale) })}</p>
        )}
        {hasIdCard && checkedUntil === null && givesLinks && <p className="portal-card text-muted">{t('patients.portal.cardNeeded')}</p>}
        {!hasIdCard && <p className="portal-card text-muted">{t('patients.portal.error.PORTAL_NEEDS_NATIONAL_ID')}</p>}
        {(canCheck || canGive || canRemove) && (
          <div className="portal-actions">
            {canCheck && (
              <button type="button" className="btn btn-secondary btn-sm" onClick={() => setOpen('check')}>
                {t('patients.portal.checkCard')}
              </button>
            )}
            {canGive && (
              <button type="button" className="btn btn-secondary btn-sm" onClick={() => setOpen('give')}>
                {t('patients.portal.give')}
              </button>
            )}
            {canRemove && (
              <button type="button" className="btn-text-danger" onClick={() => setOpen('remove')}>
                {t('patients.portal.remove')}
              </button>
            )}
          </div>
        )}
      </>
    );
  }

  return (
    <section className="panel" aria-labelledby="patient-portal-title">
      <h2 id="patient-portal-title" className="panel-title">
        {t('patients.portal.title')}
      </h2>
      {body}

      {open === 'check' && <CheckCardDialog patientId={patientId} onClose={closed} />}
      {open === 'give' && <GiveLinkDialog patientId={patientId} onClose={closed} />}
      {open === 'remove' && (
        <RemoveAccessDialog
          patientId={patientId}
          onClose={() => setOpen(null)}
          onRemoved={(status) => {
            setOpen(null);
            setLoad({ state: 'ready', status });
          }}
        />
      )}
    </section>
  );
}
