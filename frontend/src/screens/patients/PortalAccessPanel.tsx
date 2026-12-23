import { useCallback, useEffect, useState } from 'react';
import { portalAccessApi, type PortalAccessStatus } from '../../api/portalAccess';
import { ErrorRetry, Skeleton } from '../../components/admin/StateViews';
import { useI18n } from '../../i18n/I18n';
import { formatDate } from '../../lib/dates';
import { useStaffSession } from '../../state/staffSession';
import { GiveAccessDialog } from './GiveAccessDialog';
import { RemoveAccessDialog } from './RemoveAccessDialog';
import { useAuthLost } from './shared';

type Load = { state: 'loading' } | { state: 'failed' } | { state: 'ready'; status: PortalAccessStatus };

/**
 * Whether the patient's ID was checked, and whether they can sign in to see this clinic's visits.
 * Everyone who opens the file sees it; reception and administrators give access, administrators
 * remove it. It says nothing about the patient's access at other clinics.
 */
export function PortalAccessPanel({ patientId }: { patientId: number }) {
  const { t, locale } = useI18n();
  const { staffTypes } = useStaffSession();
  const onAuthLost = useAuthLost();
  const [load, setLoad] = useState<Load>({ state: 'loading' });
  const [giving, setGiving] = useState(false);
  const [removing, setRemoving] = useState(false);
  const isAdmin = staffTypes.includes('ADMIN');
  const canGive = isAdmin || staffTypes.includes('RECEPTIONIST');

  const giveLabel = (s: PortalAccessStatus) => t(s.access === 'NONE' ? 'patients.portal.give' : 'patients.portal.newLink');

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

  let body;
  if (load.state === 'loading') body = <Skeleton rows={1} />;
  else if (load.state === 'failed') body = <ErrorRetry onRetry={() => void fetchStatus()} />;
  else {
    const s = load.status;
    const expiry = s.setupLinkExpiresAt;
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
        {(canGive || (isAdmin && s.access !== 'NONE')) && (
          <div className="portal-actions">
            {canGive && (
              <button type="button" className="btn btn-secondary btn-sm" onClick={() => setGiving(true)}>
                {giveLabel(s)}
              </button>
            )}
            {isAdmin && s.access !== 'NONE' && (
              <button type="button" className="btn-text-danger" onClick={() => setRemoving(true)}>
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

      {giving && load.state === 'ready' && (
        <GiveAccessDialog
          patientId={patientId}
          title={giveLabel(load.status)}
          linkedHere={load.status.access === 'LINKED'}
          onClose={(changed) => {
            setGiving(false);
            // Any attempt may have changed the badge: a good card verifies the patient, a wrong one does not.
            if (changed) void fetchStatus();
          }}
        />
      )}
      {removing && (
        <RemoveAccessDialog
          patientId={patientId}
          onClose={() => setRemoving(false)}
          onRemoved={(status) => {
            setRemoving(false);
            setLoad({ state: 'ready', status });
          }}
        />
      )}
    </section>
  );
}
